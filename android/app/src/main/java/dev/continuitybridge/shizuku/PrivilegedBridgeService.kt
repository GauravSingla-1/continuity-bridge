package dev.continuitybridge.shizuku

import android.content.AttributionSource
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.ContextWrapper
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
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.lang.reflect.Proxy
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.system.exitProcess

/**
 * Privileged UID 2000 (`shell`) service with HiddenApiBypass.
 * Used both by ContinuityBridge's built-in zero-extra-app `ShellBridgeMain` daemon
 * and optionally by Shizuku UserService.
 *
 * Provides silent, zero-UI `@SystemApi` access to:
 * - SoftApConfiguration + Apple 802.11 Vendor Specific IE (0xDD, OUI 00:17:F2)
 * - 4-tier hotspot activation (`TetheringManager` -> `WifiManager.startTetheredHotspot` -> Samsung `SemWifiManager` -> `ConnectivityManager`)
 * - `IClipboard` background listener & writer under `com.android.shell`
 */
class PrivilegedBridgeService() : IPrivilegedBridge.Stub() {

    private var systemContext: Context? = null
    private var clipboardCallback: IClipboardCallback? = null
    private var registeredClipListenerBinder: IInterface? = null
    private var registeredNativeClipListener: ClipboardManager.OnPrimaryClipChangedListener? = null
    private var clipboardServiceObj: Any? = null

    @Volatile
    var lastHotspotTier: String = "none"
        private set

    private val directExecutor = Executor { runnable -> runnable.run() }

    constructor(context: Context) : this() {
        systemContext = context
    }

    init {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            runCatching { HiddenApiBypass.addHiddenApiExemptions("") }
                .onFailure { Log.w(TAG, "HiddenApiBypass init warning: ${rootCauseMsg(it)}") }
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

            val effectiveTimeout = if (shutdownTimeoutMs > 0) shutdownTimeoutMs else ProtocolConstants.DEFAULT_HOTSPOT_TIMEOUT_MS
            runCatching {
                builder.javaClass.getMethod("setAutoShutdownEnabled", Boolean::class.javaPrimitiveType)
                    .invoke(builder, true)
                builder.javaClass.getMethod("setShutdownTimeoutMillis", Long::class.javaPrimitiveType)
                    .invoke(builder, effectiveTimeout)
            }

            val existingElements = extractVendorElements(current).toMutableList()
            existingElements.removeAll { ie ->
                ie.id == ProtocolConstants.APPLE_VENDOR_IE_ID && isAppleHotspotOUI(ie)
            }

            if (enabled) {
                existingElements.add(createAppleHotspotInformationElement())
            }

            val setVendorMethod = builder.javaClass.getMethod("setVendorElements", List::class.java)
            setVendorMethod.invoke(builder, existingElements)

            val updated = builder.build()
            val success = invokeSetSoftApConfiguration(wifiManager, updated)
            Log.i(TAG, "setAppleHotspotVendorElement(enabled=$enabled, timeout=${effectiveTimeout}ms) -> $success")
            success
        }.onFailure { err ->
            Log.w(TAG, "Apple Vendor IE update skipped/failed: ${rootCauseMsg(err)}")
        }.getOrDefault(false)
    }

    private fun invokeSetSoftApConfiguration(wifiManager: WifiManager, config: SoftApConfiguration): Boolean {
        // First try direct IWifiManager binder with explicit "com.android.shell" package name
        val direct = runCatching {
            val smClass = Class.forName("android.os.ServiceManager")
            val binder = smClass.getMethod("getService", String::class.java)
                .invoke(null, Context.WIFI_SERVICE) as? IBinder ?: return@runCatching null
            val stubClass = Class.forName("android.net.wifi.IWifiManager\$Stub")
            val svc = stubClass.getMethod("asInterface", IBinder::class.java).invoke(null, binder)
            val m = svc.javaClass.getMethod("setSoftApConfiguration", SoftApConfiguration::class.java, String::class.java)
            m.invoke(svc, config, SHELL_PACKAGE) as? Boolean
        }.getOrNull()
        if (direct != null) return direct

        val setConfigMethod = wifiManager.javaClass.getMethod("setSoftApConfiguration", SoftApConfiguration::class.java)
        return setConfigMethod.invoke(wifiManager, config) as? Boolean ?: false
    }

    override fun startHotspot(): Boolean {
        val ctx = resolveContext() ?: return false
        if (isHotspotActive()) {
            lastHotspotTier = "already_active"
            return true
        }
        // Tier 1: TetheringManager#startTethering (AOSP / Pixel / OneUI Android 13-17)
        if (startViaTetheringManager(ctx)) {
            lastHotspotTier = "TetheringManager"
            return true
        }
        // Tier 2: WifiManager#startTetheredHotspot (Android 13-17 @SystemApi)
        if (startViaWifiManagerTetheredHotspot()) {
            lastHotspotTier = "WifiManager.startTetheredHotspot"
            return true
        }
        // Tier 3: Samsung OneUI SemWifiManager#setWifiApEnabled
        if (startViaSamsungSemWifi(ctx, enable = true)) {
            lastHotspotTier = "SemWifiManager"
            return true
        }
        // Tier 4: Legacy ConnectivityManager#startTethering
        if (startViaConnectivityManager(ctx)) {
            lastHotspotTier = "ConnectivityManager"
            return true
        }
        lastHotspotTier = "failed"
        return false
    }

    override fun stopHotspot(): Boolean {
        val ctx = resolveContext() ?: return false
        if (stopViaTetheringManager(ctx)) {
            lastHotspotTier = "TetheringManager"
            return true
        }
        if (stopViaWifiManagerSoftAp()) {
            lastHotspotTier = "WifiManager.stopSoftAp"
            return true
        }
        if (startViaSamsungSemWifi(ctx, enable = false)) {
            lastHotspotTier = "SemWifiManager"
            return true
        }
        return stopViaConnectivityManager(ctx)
    }

    override fun isHotspotActive(): Boolean {
        return runCatching {
            val wifiManager = getWifiManager() ?: return false
            val method = wifiManager.javaClass.getMethod("isWifiApEnabled")
            method.invoke(wifiManager) as? Boolean ?: false
        }.onFailure { err ->
            Log.w(TAG, "isHotspotActive check failed: ${rootCauseMsg(err)}")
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
            Log.e(TAG, "Failed to read SoftApConfiguration credentials: ${rootCauseMsg(err)}")
        }.getOrNull()
    }

    override fun registerClipboardListener(callback: IClipboardCallback?) {
        unregisterClipboardListener()
        if (callback == null) return
        clipboardCallback = callback

        // Preferred path: genuine framework ClipboardManager listener under patched com.android.shell context
        val cmRegistered = runCatching {
            val cm = resolveContext()?.getSystemService(ClipboardManager::class.java) ?: return@runCatching false
            val listener = ClipboardManager.OnPrimaryClipChangedListener {
                dispatchClipboardTextToCallback()
            }
            cm.addPrimaryClipChangedListener(listener)
            registeredNativeClipListener = listener
            Log.i(TAG, "Registered background ClipboardManager listener under UID ${Process.myUid()}")
            true
        }.onFailure { err ->
            Log.w(TAG, "ClipboardManager listener fallback: ${rootCauseMsg(err)}")
        }.getOrDefault(false)
        if (cmRegistered) return

        // Fallback: direct IClipboard binder listener
        runCatching {
            val iClipboard = getIClipboardService() ?: error("IClipboard binder unavailable")
            clipboardServiceObj = iClipboard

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
            Log.i(TAG, "Registered background IClipboard binder listener under UID ${Process.myUid()}")
        }.onFailure { err ->
            Log.e(TAG, "Failed to register IClipboard listener: ${rootCauseMsg(err)}")
        }
    }

    override fun unregisterClipboardListener() {
        registeredNativeClipListener?.let { nativeListener ->
            runCatching {
                resolveContext()?.getSystemService(ClipboardManager::class.java)
                    ?.removePrimaryClipChangedListener(nativeListener)
            }
            registeredNativeClipListener = null
        }
        val listener = registeredClipListenerBinder
        val service = clipboardServiceObj
        if (listener != null && service != null) {
            runCatching {
                val removeMethod = service.javaClass.methods.firstOrNull {
                    it.name == "removePrimaryClipChangedListener" && it.parameterTypes.isNotEmpty()
                } ?: return@runCatching
                val args = buildClipboardArgs(removeMethod, listener, SHELL_PACKAGE)
                removeMethod.invoke(service, *args)
            }.onFailure { err ->
                Log.w(TAG, "Failed to unregister IClipboard listener: ${rootCauseMsg(err)}")
            }
        }
        registeredClipListenerBinder = null
        clipboardCallback = null
    }

    override fun setPrimaryClip(text: String?) {
        if (text == null) return
        runCatching {
            val iClipboard = getIClipboardService() ?: error("IClipboard binder unavailable")
            val clipData = ClipData.newPlainText("Continuity", text)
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
            Log.i(TAG, "Wrote ${text.length} chars to IClipboard as $SHELL_PACKAGE")
        }.onFailure { err ->
            Log.e(TAG, "Failed to write IClipboard: ${rootCauseMsg(err)}")
        }
    }

    fun readPrimaryClipText(): String? = runCatching {
        val iClipboard = clipboardServiceObj ?: getIClipboardService() ?: return null
        val getMethod = iClipboard.javaClass.methods.firstOrNull {
            it.name == "getPrimaryClip" && it.parameterTypes.isNotEmpty()
        } ?: return null

        val args = arrayOfNulls<Any>(getMethod.parameterTypes.size)
        getMethod.parameterTypes.forEachIndexed { idx, param ->
            args[idx] = when {
                param == String::class.java && idx == 0 -> SHELL_PACKAGE
                param == String::class.java -> null
                param == Int::class.javaPrimitiveType -> USER_ID_SYSTEM
                else -> null
            }
        }
        val clip = getMethod.invoke(iClipboard, *args) as? ClipData ?: return null
        if (clip.itemCount == 0) return null
        clip.getItemAt(0)?.text?.toString()?.takeIf { it.isNotEmpty() }
    }.onFailure { err ->
        Log.w(TAG, "Error reading primary clip inside UID 2000: ${rootCauseMsg(err)}")
    }.getOrNull()

    private fun dispatchClipboardTextToCallback() {
        val cb = clipboardCallback ?: return
        val text = readPrimaryClipText() ?: return
        runCatching { cb.onPrimaryClipChanged(text) }
            .onFailure { err -> Log.w(TAG, "Error dispatching clipboard callback: ${rootCauseMsg(err)}") }
    }

    private fun startViaTetheringManager(ctx: Context): Boolean = runCatching {
        val tm = ctx.getSystemService("tethering") ?: return false
        val requestBuilderCls = Class.forName("android.net.TetheringManager\$TetheringRequest\$Builder")
        val builderCtor: Constructor<*> = requestBuilderCls.getConstructor(Int::class.javaPrimitiveType)
        val builder = builderCtor.newInstance(TETHERING_WIFI)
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
        val ok = succeeded.get()
        Log.i(TAG, "Tier 1 TetheringManager#startTethering -> $ok")
        ok
    }.onFailure { err ->
        Log.w(TAG, "Tier 1 TetheringManager startTethering failed: ${rootCauseMsg(err)}")
    }.getOrDefault(false)

    private fun stopViaTetheringManager(ctx: Context): Boolean = runCatching {
        val tm = ctx.getSystemService("tethering") ?: return false
        tm.javaClass.getMethod("stopTethering", Int::class.javaPrimitiveType)
            .invoke(tm, TETHERING_WIFI)
        Log.i(TAG, "Tier 1 TetheringManager#stopTethering -> true")
        true
    }.onFailure { err ->
        Log.w(TAG, "Tier 1 TetheringManager stopTethering failed: ${rootCauseMsg(err)}")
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
        Log.i(TAG, "Tier 4 ConnectivityManager#startTethering -> true")
        true
    }.onFailure { err ->
        Log.w(TAG, "Tier 4 ConnectivityManager startTethering failed: ${rootCauseMsg(err)}")
    }.getOrDefault(false)

    private fun stopViaConnectivityManager(ctx: Context): Boolean = runCatching {
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        cm.javaClass.getMethod("stopTethering", Int::class.javaPrimitiveType)
            .invoke(cm, TETHERING_WIFI)
        true
    }.onFailure { err ->
        Log.w(TAG, "Tier 4 ConnectivityManager stopTethering failed: ${rootCauseMsg(err)}")
    }.getOrDefault(false)

    private fun startViaWifiManagerTetheredHotspot(): Boolean = runCatching {
        val wifiManager = getWifiManager() ?: return false
        val config = getSoftApConfig(wifiManager)
        val method = wifiManager.javaClass.getMethod("startTetheredHotspot", SoftApConfiguration::class.java)
        val ok = method.invoke(wifiManager, config) as? Boolean ?: false
        Log.i(TAG, "Tier 2 WifiManager#startTetheredHotspot -> $ok")
        ok
    }.onFailure { err ->
        Log.w(TAG, "Tier 2 WifiManager#startTetheredHotspot failed: ${rootCauseMsg(err)}")
    }.getOrDefault(false)

    private fun stopViaWifiManagerSoftAp(): Boolean = runCatching {
        val wifiManager = getWifiManager() ?: return false
        val method = wifiManager.javaClass.getMethod("stopSoftAp")
        val ok = method.invoke(wifiManager) as? Boolean ?: false
        Log.i(TAG, "Tier 2 WifiManager#stopSoftAp -> $ok")
        ok
    }.onFailure { err ->
        Log.w(TAG, "Tier 2 WifiManager#stopSoftAp failed: ${rootCauseMsg(err)}")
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
        Log.i(TAG, "Tier 3 Samsung SemWifiManager#setWifiApEnabled($enable) -> $ok")
        ok
    }.onFailure { err ->
        Log.w(TAG, "Tier 3 Samsung SemWifiManager failed: ${rootCauseMsg(err)}")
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

    fun resolveContext(): Context? {
        systemContext?.let { return it }
        return runCatching {
            val atClass = Class.forName("android.app.ActivityThread")
            val currentAt = atClass.getMethod("currentActivityThread").invoke(null)
                ?: atClass.getMethod("systemMain").invoke(null)
            val sysCtx = atClass.getMethod("getSystemContext").invoke(currentAt) as Context

            // Under UID 2000 (shell), system services verify AppOps(uid=2000, opPackageName="com.android.shell").
            // Try createPackageContext first; if unavailable in app_process, patch ContextImpl fields & wrap directly.
            val pkgCtx = runCatching {
                sysCtx.createPackageContext(SHELL_PACKAGE, Context.CONTEXT_IGNORE_SECURITY)
            }.onFailure { err ->
                Log.d(TAG, "createPackageContext fallback: ${rootCauseMsg(err)}")
            }.getOrNull()

            val effectiveCtx: Context = if (pkgCtx != null && pkgCtx.opPackageName == SHELL_PACKAGE) {
                pkgCtx
            } else {
                patchContextPackageFields(sysCtx, SHELL_PACKAGE)
                object : ContextWrapper(sysCtx) {
                    override fun getPackageName(): String = SHELL_PACKAGE
                    override fun getOpPackageName(): String = SHELL_PACKAGE
                    override fun getApplicationContext(): Context = this
                }
            }
            systemContext = effectiveCtx
            Log.i(TAG, "Resolved privileged context pkg=${effectiveCtx.opPackageName} uid=${Process.myUid()}")
            effectiveCtx
        }.onFailure { err ->
            Log.e(TAG, "Unable to resolve privileged context: ${rootCauseMsg(err)}")
        }.getOrNull()
    }

    private fun patchContextPackageFields(ctx: Context, targetPkg: String) {
        val attrSource = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching {
                AttributionSource.Builder(Process.myUid())
                    .setPackageName(targetPkg)
                    .build()
            }.getOrNull()
        } else {
            null
        }
        var clazz: Class<*>? = ctx.javaClass
        while (clazz != null && clazz != Any::class.java) {
            for (fieldName in listOf("mBasePackageName", "mOpPackageName")) {
                runCatching {
                    val f = clazz.getDeclaredField(fieldName)
                    f.isAccessible = true
                    f.set(ctx, targetPkg)
                }
            }
            if (attrSource != null) {
                runCatching {
                    val f = clazz.getDeclaredField("mAttributionSource")
                    f.isAccessible = true
                    f.set(ctx, attrSource)
                }
            }
            // Clear mServiceCache so TetheringManager & WifiManager recreate with patched opPackageName
            runCatching {
                val cacheField = clazz.getDeclaredField("mServiceCache")
                cacheField.isAccessible = true
                val cache = cacheField.get(ctx) as? Array<*>
                if (cache != null) {
                    @Suppress("UNCHECKED_CAST")
                    (cache as Array<Any?>).fill(null)
                }
            }
            clazz = clazz.superclass
        }
    }

    private fun rootCauseMsg(err: Throwable): String {
        val cause = (err as? InvocationTargetException)?.targetException ?: err.cause ?: err
        return "${cause.javaClass.simpleName}: ${cause.message}"
    }

    companion object {
        private const val TAG = "PrivilegedBridge"
        private const val TETHERING_WIFI = 0
        private const val SHELL_PACKAGE = "com.android.shell"
        private const val USER_ID_SYSTEM = 0
        private const val CLIP_LISTENER_DESCRIPTOR = "android.content.IOnPrimaryClipChangedListener"
    }
}
