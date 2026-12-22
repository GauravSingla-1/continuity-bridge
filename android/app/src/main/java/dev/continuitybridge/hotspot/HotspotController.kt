package dev.continuitybridge.hotspot

import android.content.Context
import android.net.wifi.WifiManager
import android.util.Log
import dev.continuitybridge.core.HotspotStatus
import dev.continuitybridge.core.ProtocolConstants
import dev.continuitybridge.core.ShizukuHealth
import dev.continuitybridge.daemon.LocalShellBridgeClient
import dev.continuitybridge.shizuku.HotspotCredentials
import dev.continuitybridge.shizuku.ShizukuBridgeClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

/**
 * 100% silent, zero-UI Instant Hotspot controller.
 * - Primary: ContinuityBridge's own built-in UID 2000 daemon (`LocalShellBridgeClient`, zero extra apps).
 * - Secondary: Optional Shizuku bridge if user happens to run it.
 * - Never hijacks the screen with Android Settings popups.
 */
class HotspotController(
    private val shizukuClient: ShizukuBridgeClient,
    private val shellBridge: LocalShellBridgeClient? = null,
    private val context: Context? = null
) {
    data class EnableResult(
        val success: Boolean,
        val credentials: HotspotCredentials? = null,
        val appleIeInjected: Boolean = false,
        val tier: String = "none",
        val errorCode: Byte = 0,
        val errorMessage: String? = null
    )

    private val _status = MutableStateFlow(HotspotStatus.OFF)
    val status: StateFlow<HotspotStatus> = _status.asStateFlow()

    private val _credentials = MutableStateFlow<HotspotCredentials?>(null)
    val credentials: StateFlow<HotspotCredentials?> = _credentials.asStateFlow()

    private val _appleIeActive = MutableStateFlow(false)
    val appleIeActive: StateFlow<Boolean> = _appleIeActive.asStateFlow()

    fun onSystemHotspotStateChanged(wifiApState: Int): HotspotStatus {
        val mapped = when (wifiApState) {
            WIFI_AP_STATE_ENABLING -> HotspotStatus.STARTING
            WIFI_AP_STATE_ENABLED -> HotspotStatus.ACTIVE
            WIFI_AP_STATE_DISABLING -> HotspotStatus.STOPPING
            WIFI_AP_STATE_DISABLED -> HotspotStatus.OFF
            else -> HotspotStatus.ERROR
        }
        _status.value = mapped
        Log.i(TAG, "System WIFI_AP_STATE_CHANGED=$wifiApState -> $mapped")
        return mapped
    }

    suspend fun enableHotspot(
        shutdownTimeoutMs: Long = ProtocolConstants.DEFAULT_HOTSPOT_TIMEOUT_MS
    ): EnableResult = withContext(Dispatchers.IO) {
        _status.value = HotspotStatus.STARTING

        // Tier 0 (Primary, zero extra apps): Built-in UID 2000 daemon
        val local = shellBridge
        if (local != null && local.connected.value) {
            val resp = local.enableHotspot(shutdownTimeoutMs)
            if (resp != null && resp.ok) {
                _credentials.value = resp.credentials
                _appleIeActive.value = resp.appleIe
                _status.value = HotspotStatus.ACTIVE
                Log.i(
                    TAG,
                    "Silent Instant Hotspot ACTIVE via built-in daemon " +
                        "(tier=${resp.tier}, ssid=${resp.credentials?.ssid}, appleIE=${resp.appleIe})"
                )
                return@withContext EnableResult(
                    success = true,
                    credentials = resp.credentials,
                    appleIeInjected = resp.appleIe,
                    tier = resp.tier
                )
            }
            Log.w(TAG, "Built-in daemon enableHotspot failed: ${resp?.error ?: "no response"} (tier=${resp?.tier})")
        }

        // Tier 1 (Optional fallback if user happens to run Shizuku)
        val shizukuBridge = if (shizukuClient.refreshHealth() == ShizukuHealth.READY) {
            shizukuClient.awaitBridge(timeoutMs = 3_000L)
        } else {
            null
        }
        if (shizukuBridge != null) {
            val ieInjected = runCatching {
                shizukuBridge.setAppleHotspotVendorElement(true, shutdownTimeoutMs)
            }.getOrDefault(false)
            _appleIeActive.value = ieInjected
            val started = runCatching { shizukuBridge.startHotspot() }.getOrDefault(false)
            if (started) {
                val creds = runCatching { shizukuBridge.hotspotCredentials }.getOrNull()
                _credentials.value = creds
                _status.value = HotspotStatus.ACTIVE
                Log.i(TAG, "Silent Instant Hotspot ACTIVE via Shizuku (ssid=${creds?.ssid}, appleIE=$ieInjected)")
                return@withContext EnableResult(
                    success = true,
                    credentials = creds,
                    appleIeInjected = ieInjected,
                    tier = "Shizuku"
                )
            }
        }

        _status.value = HotspotStatus.ERROR
        EnableResult(
            success = false,
            errorCode = ProtocolConstants.ErrorCode.SHIZUKU_DOWN,
            errorMessage = "Run ./scripts/start-phone-bridge.sh from Mac to activate silent background control"
        )
    }

    suspend fun disableHotspot(): Boolean = withContext(Dispatchers.IO) {
        _status.value = HotspotStatus.STOPPING

        val local = shellBridge
        if (local != null && local.connected.value) {
            val resp = local.disableHotspot()
            if (resp != null && (resp.ok || !resp.active)) {
                _appleIeActive.value = false
                _status.value = HotspotStatus.OFF
                Log.i(TAG, "Silent Instant Hotspot STOPPED via built-in daemon (tier=${resp.tier})")
                return@withContext true
            }
        }

        val shizukuBridge = if (shizukuClient.refreshHealth() == ShizukuHealth.READY) {
            shizukuClient.awaitBridge(timeoutMs = 3_000L)
        } else {
            null
        }
        if (shizukuBridge != null) {
            val stopped = runCatching { shizukuBridge.stopHotspot() }.getOrDefault(false)
            runCatching { shizukuBridge.setAppleHotspotVendorElement(false, ProtocolConstants.DEFAULT_HOTSPOT_TIMEOUT_MS) }
            _appleIeActive.value = false
            _status.value = if (stopped) HotspotStatus.OFF else HotspotStatus.ERROR
            return@withContext stopped
        }

        _status.value = HotspotStatus.OFF
        false
    }

    suspend fun refreshState(): HotspotCredentials? = withContext(Dispatchers.IO) {
        val local = shellBridge
        if (local != null && local.connected.value) {
            val resp = local.getHotspotStatus()
            if (resp != null && resp.ok) {
                _credentials.value = resp.credentials
                _appleIeActive.value = resp.appleIe
                _status.value = if (resp.active) HotspotStatus.ACTIVE else HotspotStatus.OFF
                return@withContext resp.credentials
            }
        }

        val shizukuBridge = shizukuClient.getBridgeOrNull()
        if (shizukuBridge != null) {
            val active = runCatching { shizukuBridge.isHotspotActive }.getOrDefault(false)
            val creds = runCatching { shizukuBridge.hotspotCredentials }.getOrNull()
            _credentials.value = creds
            _appleIeActive.value = creds?.appleVendorIeEnabled == true
            _status.value = if (active) HotspotStatus.ACTIVE else HotspotStatus.OFF
            return@withContext creds
        }

        val active = runCatching {
            val wm = context?.applicationContext?.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            wm?.javaClass?.getMethod("isWifiApEnabled")?.invoke(wm) as? Boolean
        }.getOrNull() ?: false
        _status.value = if (active) HotspotStatus.ACTIVE else HotspotStatus.OFF
        _credentials.value
    }

    companion object {
        private const val TAG = "HotspotController"
        const val ACTION_WIFI_AP_STATE_CHANGED = "android.net.wifi.WIFI_AP_STATE_CHANGED"
        const val EXTRA_WIFI_AP_STATE = "wifi_state"
        const val WIFI_AP_STATE_DISABLING = 10
        const val WIFI_AP_STATE_DISABLED = 11
        const val WIFI_AP_STATE_ENABLING = 12
        const val WIFI_AP_STATE_ENABLED = 13

        /** Pure helper used by unit tests to verify the canonical Apple Hotspot Vendor IE payload. */
        fun buildCanonicalAppleVendorIeBytes(): ByteArray =
            ProtocolConstants.APPLE_HOTSPOT_VENDOR_IE_BYTES.clone()
    }
}
