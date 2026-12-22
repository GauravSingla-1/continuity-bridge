package dev.continuitybridge.shizuku

import android.content.ClipData
import android.content.Context
import android.net.ConnectivityManager
import android.net.wifi.ScanResult
import android.net.wifi.SoftApConfiguration
import android.net.wifi.WifiManager
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.os.IInterface
import android.os.Parcel
import android.os.Process
import android.util.Log
import dev.continuitybridge.core.ProtocolConstants
import org.lsposed.hiddenapibypass.HiddenApiBypass
import java.lang.reflect.Constructor
import java.lang.reflect.InvocationHandler
import java.lang.reflect.Method
import java.lang.reflect.Proxy
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.system.exitProcess

/**
 * Shizuku UserService running as `shell` (UID 2000) with HiddenApiBypass.
 * Provides no-root `@SystemApi` access to:
 * - SoftApConfiguration + Apple 802.11 Vendor Specific IE (0xDD, OUI 00:17:F2)
 * - TetheringManager / ConnectivityManager hotspot start & stop
 * - IClipboard background clip change listener & write under `com.android.shell`
 */
class PrivilegedBridgeService() : IPrivilegedBridge.Stub() {

    private var systemContext: Context? = null
    private var clipboardCallback: IClipboardCallback? = null
    private var registeredClipListenerBinder: IInterface? = null
    private var clipboardServiceObj: Any? = null

    private val directExecutor = Executor { runnable -> runnable.run() }

    constructor(context: Context) : this() {
        systemContext = context
    }

    init {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            runCatching { HiddenApiBypass.addHiddenApiExemptions("") }
                .onFailure { Log.w(TAG, "HiddenApiBypass init warning: ${it.message}") }
        }
        Log.i(TAG, "PrivilegedBridgeService initialized (uid=${Process.myUid()})")
    }

    override fun destroy() {
        unregisterClipboardListener()
        exitProcess(0)
    }

    override fun ping(): Boolean = true

    override fun setAppleHotspotVendorElement(enabled: Boolean, shutdownTimeoutMs: Long): Boolean {
        return runCatching {
            val wifiManager = getWifiManager() ?: error("WifiManager unavailable")
            val current = getSoftApConfig(wifiManager) ?: error("SoftApConfiguration unavailable")
            val builderCtor = SoftApConfiguration.Builder::class.java.getConstructor(SoftApConfiguration::class.java)
            val builder = builderCtor.newInstance(current)

            // Invoke @SystemApi builder methods via reflection for API 33–36 compatibility
            val effectiveTimeout = if (shutdownTimeoutMs > 0) shutdownTimeoutMs else ProtocolConstants.DEFAULT_HOTSPOT_TIMEOUT_MS
            builder.javaClass.getMethod("setAutoShutdownEnabled", Boolean::class.javaPrimitiveType)
                .invoke(builder, true)
            builder.javaClass.getMethod("setShutdownTimeoutMillis", Long::class.javaPrimitiveType)
                .invoke(builder, effectiveTimeout)

            val existingElements = extractVendorElements(current).toMutableList()
            // Remove any prior Apple Hotspot IE (0xDD, OUI 00:17:F2) before re-applying
            existingElements.removeAll { ie ->
                ie.id == ProtocolConstants.APPLE_VENDOR_IE_ID && isAppleHotspotOUI(ie)
            }

            if (enabled) {
                existingElements.add(createAppleHotspotInformationElement())
            }

            val setVendorMethod = builder.javaClass.getMethod("setVendorElements", List::class.java)
            setVendorMethod.invoke(builder, existingElements)

            val updated = builder.build()
            val setConfigMethod = wifiManager.javaClass.getMethod("setSoftApConfiguration", SoftApConfiguration::class.java)
            val success = setConfigMethod.invoke(wifiManager, updated) as? Boolean ?: false
            Log.i(TAG, "setAppleHotspotVendorElement(enabled=$enabled, timeout=${effectiveTimeout}ms) -> $success")
            success
        }.onFailure { err ->
            Log.e(TAG, "Failed to update SoftApConfiguration vendor IE", err)
        }.getOrDefault(false)
    }

    override fun startHotspot(): Boolean {
        val ctx = resolveContext() ?: return false
        // Tier 1: TetheringManager#startTethering (AOSP / Pixel / Android 13+)
        if (startViaTetheringManager(ctx)) return true
        // Tier 2: WifiManager#startTetheredHotspot (Android 13-16 @SystemApi, reliable on OneUI)
        if (startViaWifiManagerTetheredHotspot()) return true
        // Tier 3: Samsung OneUI SemWifiManager#setWifiApEnabled
        if (startViaSamsungSemWifi(ctx, enable = true)) return true
        // Tier 4: Legacy ConnectivityManager#startTethering
        return startViaConnectivityManager(ctx)
    }

    override fun stopHotspot(): Boolean {
        val ctx = resolveContext() ?: return false
        if (stopViaTetheringManager(ctx)) return true
        if (stopViaWifiManagerSoftAp()) return true
        if (startViaSamsungSemWifi(ctx, enable = false)) return true
        return stopViaConnectivityManager(ctx)
    }

    override fun isHotspotActive(): Boolean {
        return runCatching {
            val wifiManager = getWifiManager() ?: return false
            val method = wifiManager.javaClass.getMethod("isWifiApEnabled")
            method.invoke(wifiManager) as? Boolean ?: false
        }.getOrDefault(false)
    }

    override fun getHotspotCredentials(): HotspotCredentials? {
        return runCatching {
            val wifiManager = getWifiManager() ?: return null
            val config = getSoftApConfig(wifiManager) ?: return null
            val ssid = runCatching {
                val wifiSsid = config.javaClass.getMethod("getWifiSsid").invoke(config)
                wifiSsid?.javaClass?.getMethod("getBytes")?.invoke(wifiSsid)
                    ?.let { String(it as ByteArray, Charsets.UTF_8) }
            }.getOrNull() ?: runCatching {
                @Suppress("DEPRECATION")
                config.ssid
            }.getOrNull() ?: ""

            val passphrase = config.passphrase ?: ""
            val securityType = config.securityType
            val hasAppleIe = extractVendorElements(config).any { ie ->
                ie.id == ProtocolConstants.APPLE_VENDOR_IE_ID && isAppleHotspotOUI(ie)
            }
            HotspotCredentials(
                ssid = ssid,
                passphrase = passphrase,
                securityType = securityType,
                appleVendorIeEnabled = hasAppleIe
            )
        }.onFailure { err ->
            Log.e(TAG, "Failed to read SoftApConfiguration credentials", err)
        }.getOrNull()
    }

    override fun registerClipboardListener(callback: IClipboardCallback?) {
        unregisterClipboardListener()
        if (callback == null) return
        runCatching {
            val iClipboard = getIClipboardService() ?: error("IClipboard binder unavailable")
            clipboardServiceObj = iClipboard
            clipboardCallback = callback

            val listenerClass = Class.forName(CLIP_LISTENER_DESCRIPTOR)
            val stubClass = Class.forName("${CLIP_LISTENER_DESCRIPTOR}\$Stub")
            val txCode = runCatching {
                val f = stubClass.getDeclaredField("TRANSACTION_dispatchPrimaryClipChanged")
                f.isAccessible = true
                f.getInt(null)
            }.getOrDefault(IBinder.FIRST_CALL_TRANSACTION)

            val rawBinder = object : Binder() {
                override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
                    if (code == txCode) {
                        data.enforceInterface(CLIP_LISTENER_DESCRIPTOR)
                        dispatchClipboardTextToCallback()
                        return true
                    }
                    return super.onTransact(code, data, reply, flags)
                }
            }
            rawBinder.attachInterface(null, CLIP_LISTENER_DESCRIPTOR)

            val asInterface = stubClass.getMethod("asInterface", IBinder::class.java)
            val typedListener = asInterface.invoke(null, rawBinder) as IInterface
            registeredClipListenerBinder = typedListener

            val addMethod = iClipboard.javaClass.methods.firstOrNull {
                it.name == "addPrimaryClipChangedListener" && it.parameterTypes.isNotEmpty()
            } ?: error("addPrimaryClipChangedListener not found")

            val args = buildClipboardArgs(addMethod, typedListener, SHELL_PACKAGE)
            addMethod.invoke(iClipboard, *args)
            Log.i(TAG, "Registered IClipboard listener under UID ${Process.myUid()}")
        }.onFailure { err ->
            Log.e(TAG, "Failed to register IClipboard listener", err)
        }
    }

    override fun unregisterClipboardListener() {
        val listener = registeredClipListenerBinder ?: return
        val service = clipboardServiceObj ?: return
        runCatching {
            val removeMethod = service.javaClass.methods.firstOrNull {
                it.name == "removePrimaryClipChangedListener" && it.parameterTypes.isNotEmpty()
            } ?: return@runCatching
            val args = buildClipboardArgs(removeMethod, listener, SHELL_PACKAGE)
            removeMethod.invoke(service, *args)
        }.onFailure { err ->
            Log.w(TAG, "Failed to unregister IClipboard listener: ${err.message}")
        }
        registeredClipListenerBinder = null
        clipboardCallback = null
    }

    override fun setPrimaryClip(text: String?) {
        if (text == null) return
        runCatching {
            val iClipboard = getIClipboardService() ?: error("IClipboard binder unavailable")
            val clipData = ClipData.newPlainText("ContinuityBridge", text)
            val setMethod = iClipboard.javaClass.methods.firstOrNull {
                it.name == "setPrimaryClip" && it.parameterTypes.isNotEmpty()
            } ?: error("setPrimaryClip not found")

            val args = arrayOfNulls<Any>(setMethod.parameterTypes.size)
            setMethod.parameterTypes.forEachIndexed { idx, param ->
                args[idx] = when {
                    param == ClipData::class.java -> clipData
                    param == String::class.java && idx == 1 -> SHELL_PACKAGE
                    param == String::class.java -> null
                    param == Int::class.javaPrimitiveType -> USER_ID_SYSTEM
                    else -> null
                }
            }
            setMethod.invoke(iClipboard, *args)
            Log.d(TAG, "Wrote ${text.length} chars to IClipboard as $SHELL_PACKAGE")
        }.onFailure { err ->
            Log.e(TAG, "Failed to write IClipboard", err)
        }
    }

    private fun dispatchClipboardTextToCallback() {
        val cb = clipboardCallback ?: return
        runCatching {
            val iClipboard = clipboardServiceObj ?: getIClipboardService() ?: return
            val getMethod = iClipboard.javaClass.methods.firstOrNull {
                it.name == "getPrimaryClip" && it.parameterTypes.isNotEmpty()
            } ?: return

            val args = arrayOfNulls<Any>(getMethod.parameterTypes.size)
            getMethod.parameterTypes.forEachIndexed { idx, param ->
                args[idx] = when {
                    param == String::class.java && idx == 0 -> SHELL_PACKAGE
                    param == String::class.java -> null
                    param == Int::class.javaPrimitiveType -> USER_ID_SYSTEM
                    else -> null
                }
            }
            val clip = getMethod.invoke(iClipboard, *args) as? ClipData ?: return
            if (clip.itemCount == 0) return
            val text = clip.getItemAt(0)?.text?.toString()?.takeIf { it.isNotEmpty() } ?: return
            cb.onPrimaryClipChanged(text)
        }.onFailure { err ->
            Log.w(TAG, "Error reading primary clip inside UID 2000: ${err.message}")
        }
    }

    private fun startViaTetheringManager(ctx: Context): Boolean = runCatching {
        val tm = ctx.getSystemService("tethering") ?: return false
        val requestBuilderCls = Class.forName("android.net.TetheringManager\$TetheringRequest\$Builder")
        val builderCtor: Constructor<*> = requestBuilderCls.getConstructor(Int::class.javaPrimitiveType)
        val builder = builderCtor.newInstance(TETHERING_WIFI)
        // Skip entitlement check where available
        runCatching {
            requestBuilderCls.getMethod("setShouldShowEntitlementUi", Boolean::class.javaPrimitiveType)
                .invoke(builder, false)
        }
        val request = requestBuilderCls.getMethod("build").invoke(builder)

        val callbackCls = Class.forName("android.net.TetheringManager\$StartTetheringCallback")
        val latch = CountDownLatch(1)
        val succeeded = AtomicBoolean(false)

        val callbackProxy = Proxy.newProxyInstance(
            callbackCls.classLoader,
            arrayOf(callbackCls),
            InvocationHandler { _, method, args ->
                when (method.name) {
                    "onTetheringStarted" -> {
                        succeeded.set(true)
                        latch.countDown()
                    }
                    "onTetheringFailed" -> {
                        Log.w(TAG, "TetheringManager onTetheringFailed code=${args?.firstOrNull()}")
                        succeeded.set(false)
                        latch.countDown()
                    }
                }
                null
            }
        )

        val requestCls = Class.forName("android.net.TetheringManager\$TetheringRequest")
        tm.javaClass.getMethod("startTethering", requestCls, Executor::class.java, callbackCls)
            .invoke(tm, request, directExecutor, callbackProxy)

        latch.await(8, TimeUnit.SECONDS)
        succeeded.get()
    }.onFailure { err ->
        Log.w(TAG, "TetheringManager startTethering failed: ${err.message}")
    }.getOrDefault(false)

    private fun stopViaTetheringManager(ctx: Context): Boolean = runCatching {
        val tm = ctx.getSystemService("tethering") ?: return false
        tm.javaClass.getMethod("stopTethering", Int::class.javaPrimitiveType)
            .invoke(tm, TETHERING_WIFI)
        true
    }.onFailure { err ->
        Log.w(TAG, "TetheringManager stopTethering failed: ${err.message}")
    }.getOrDefault(false)

    private fun startViaConnectivityManager(ctx: Context): Boolean = runCatching {
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        val cbCls = Class.forName("android.net.ConnectivityManager\$OnStartTetheringCallback")
        val method: Method = cm.javaClass.getMethod(
            "startTethering",
            Int::class.javaPrimitiveType,
            Boolean::class.javaPrimitiveType,
            cbCls
        )
        method.invoke(cm, TETHERING_WIFI, false, null)
        true
    }.onFailure { err ->
        Log.e(TAG, "ConnectivityManager startTethering fallback failed: ${err.message}")
    }.getOrDefault(false)

    private fun stopViaConnectivityManager(ctx: Context): Boolean = runCatching {
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        cm.javaClass.getMethod("stopTethering", Int::class.javaPrimitiveType)
            .invoke(cm, TETHERING_WIFI)
        true
    }.onFailure { err ->
        Log.e(TAG, "ConnectivityManager stopTethering fallback failed: ${err.message}")
    }.getOrDefault(false)

    private fun startViaWifiManagerTetheredHotspot(): Boolean = runCatching {
        val wifiManager = getWifiManager() ?: return false
        val config = getSoftApConfig(wifiManager)
        val method = wifiManager.javaClass.getMethod("startTetheredHotspot", SoftApConfiguration::class.java)
        val ok = method.invoke(wifiManager, config) as? Boolean ?: false
        Log.i(TAG, "WifiManager#startTetheredHotspot -> $ok")
        ok
    }.onFailure { err ->
        Log.w(TAG, "WifiManager#startTetheredHotspot failed: ${err.message}")
    }.getOrDefault(false)

    private fun stopViaWifiManagerSoftAp(): Boolean = runCatching {
        val wifiManager = getWifiManager() ?: return false
        val method = wifiManager.javaClass.getMethod("stopSoftAp")
        val ok = method.invoke(wifiManager) as? Boolean ?: false
        Log.i(TAG, "WifiManager#stopSoftAp -> $ok")
        ok
    }.onFailure { err ->
        Log.w(TAG, "WifiManager#stopSoftAp failed: ${err.message}")
    }.getOrDefault(false)

    private fun startViaSamsungSemWifi(ctx: Context, enable: Boolean): Boolean = runCatching {
        val semWifi = ctx.getSystemService("sem_wifi") ?: return false
        val config = if (enable) getWifiManager()?.let { getSoftApConfig(it) } else null
        val method = semWifi.javaClass.methods.firstOrNull {
            it.name == "setWifiApEnabled" &&
                it.parameterTypes.size == 2 &&
                it.parameterTypes[1] == Boolean::class.javaPrimitiveType
        } ?: return false
        val ok = method.invoke(semWifi, config, enable) as? Boolean ?: false
        Log.i(TAG, "Samsung SemWifiManager#setWifiApEnabled($enable) -> $ok")
        ok
    }.onFailure { err ->
        Log.w(TAG, "Samsung SemWifiManager fallback failed: ${err.message}")
    }.getOrDefault(false)

    private fun createAppleHotspotInformationElement(): ScanResult.InformationElement {
        val ctor = ScanResult.InformationElement::class.java.getDeclaredConstructor(
            Int::class.javaPrimitiveType,
            Int::class.javaPrimitiveType,
            ByteArray::class.java
        )
        ctor.isAccessible = true
        return ctor.newInstance(
            ProtocolConstants.APPLE_VENDOR_IE_ID,
            ProtocolConstants.APPLE_VENDOR_IE_ID_EXT,
            ProtocolConstants.APPLE_HOTSPOT_VENDOR_IE_BYTES.clone()
        )
    }

    @Suppress("UNCHECKED_CAST")
    private fun extractVendorElements(config: SoftApConfiguration): List<ScanResult.InformationElement> =
        runCatching {
            val method = config.javaClass.getMethod("getVendorElements")
            method.invoke(config) as? List<ScanResult.InformationElement> ?: emptyList()
        }.getOrDefault(emptyList())

    private fun isAppleHotspotOUI(ie: ScanResult.InformationElement): Boolean {
        val buf = ie.bytes ?: return false
        if (buf.remaining() < 3) return false
        val copy = ByteArray(3)
        buf.duplicate().get(copy)
        return copy[0] == 0x00.toByte() && copy[1] == 0x17.toByte() && copy[2] == 0xF2.toByte()
    }

    private fun getWifiManager(): WifiManager? =
        resolveContext()?.getSystemService(Context.WIFI_SERVICE) as? WifiManager

    private fun getSoftApConfig(wifiManager: WifiManager): SoftApConfiguration? =
        wifiManager.javaClass.getMethod("getSoftApConfiguration")
            .invoke(wifiManager) as? SoftApConfiguration

    private fun getIClipboardService(): Any? {
        val smClass = Class.forName("android.os.ServiceManager")
        val binder = smClass.getMethod("getService", String::class.java)
            .invoke(null, Context.CLIPBOARD_SERVICE) as? IBinder ?: return null
        val stubClass = Class.forName("android.content.IClipboard\$Stub")
        return stubClass.getMethod("asInterface", IBinder::class.java).invoke(null, binder)
    }

    private fun buildClipboardArgs(method: Method, listener: IInterface, pkg: String): Array<Any?> {
        val args = arrayOfNulls<Any>(method.parameterTypes.size)
        method.parameterTypes.forEachIndexed { idx, param ->
            args[idx] = when {
                param.name == CLIP_LISTENER_DESCRIPTOR -> listener
                param == String::class.java && idx == 1 -> pkg
                param == String::class.java -> null
                param == Int::class.javaPrimitiveType -> USER_ID_SYSTEM
                else -> null
            }
        }
        return args
    }

    private fun resolveContext(): Context? {
        systemContext?.let { return it }
        return runCatching {
            val atClass = Class.forName("android.app.ActivityThread")
            val currentAt = atClass.getMethod("currentActivityThread").invoke(null)
                ?: atClass.getMethod("systemMain").invoke(null)
            val ctx = atClass.getMethod("getSystemContext").invoke(currentAt) as Context
            systemContext = ctx
            ctx
        }.onFailure { err ->
            Log.e(TAG, "Unable to resolve system context: ${err.message}")
        }.getOrNull()
    }

    companion object {
        private const val TAG = "PrivilegedBridge"
        private const val TETHERING_WIFI = 0
        private const val SHELL_PACKAGE = "com.android.shell"
        private const val USER_ID_SYSTEM = 0
        private const val CLIP_LISTENER_DESCRIPTOR = "android.content.IOnPrimaryClipChangedListener"
    }
}
