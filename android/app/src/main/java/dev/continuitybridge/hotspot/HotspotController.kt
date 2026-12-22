package dev.continuitybridge.hotspot

import android.util.Log
import dev.continuitybridge.core.HotspotStatus
import dev.continuitybridge.core.ProtocolConstants
import dev.continuitybridge.core.ShizukuHealth
import dev.continuitybridge.shizuku.HotspotCredentials
import dev.continuitybridge.shizuku.IPrivilegedBridge
import dev.continuitybridge.shizuku.ShizukuBridgeClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

/**
 * Coordinates Apple 802.11 Vendor Specific IE injection and SoftAP tethering via Shizuku.
 */
class HotspotController(
    private val shizukuClient: ShizukuBridgeClient
) {
    data class EnableResult(
        val success: Boolean,
        val credentials: HotspotCredentials? = null,
        val appleIeInjected: Boolean = false,
        val errorCode: Byte = 0,
        val errorMessage: String? = null
    )

    private val _status = MutableStateFlow(HotspotStatus.OFF)
    val status: StateFlow<HotspotStatus> = _status.asStateFlow()

    private val _credentials = MutableStateFlow<HotspotCredentials?>(null)
    val credentials: StateFlow<HotspotCredentials?> = _credentials.asStateFlow()

    private val _appleIeActive = MutableStateFlow(false)
    val appleIeActive: StateFlow<Boolean> = _appleIeActive.asStateFlow()

    suspend fun enableHotspot(
        shutdownTimeoutMs: Long = ProtocolConstants.DEFAULT_HOTSPOT_TIMEOUT_MS
    ): EnableResult = withContext(Dispatchers.IO) {
        val bridge = requireBridge() ?: return@withContext EnableResult(
            success = false,
            errorCode = ProtocolConstants.ErrorCode.SHIZUKU_DOWN,
            errorMessage = "Shizuku is not running. Start it via Wireless Debugging."
        ).also { _status.value = HotspotStatus.ERROR }

        _status.value = HotspotStatus.STARTING

        val ieInjected = runCatching {
            bridge.setAppleHotspotVendorElement(true, shutdownTimeoutMs)
        }.onFailure { err ->
            Log.w(TAG, "Apple Vendor IE injection failed: ${err.message}")
        }.getOrDefault(false)
        _appleIeActive.value = ieInjected

        val started = runCatching {
            bridge.startHotspot()
        }.onFailure { err ->
            Log.e(TAG, "startHotspot threw: ${err.message}")
        }.getOrDefault(false)

        if (!started) {
            _status.value = HotspotStatus.ERROR
            return@withContext EnableResult(
                success = false,
                appleIeInjected = ieInjected,
                errorCode = ProtocolConstants.ErrorCode.TETHER_FAILED,
                errorMessage = "Android tethering failed to start"
            )
        }

        val creds = runCatching { bridge.hotspotCredentials }.getOrNull()
        _credentials.value = creds
        _status.value = HotspotStatus.ACTIVE
        Log.i(TAG, "Instant Hotspot ACTIVE (ssid=${creds?.ssid}, appleIE=$ieInjected)")

        EnableResult(
            success = true,
            credentials = creds,
            appleIeInjected = ieInjected
        )
    }

    suspend fun disableHotspot(): Boolean = withContext(Dispatchers.IO) {
        val bridge = requireBridge() ?: return@withContext false
        _status.value = HotspotStatus.STOPPING
        val stopped = runCatching { bridge.stopHotspot() }.getOrDefault(false)
        // Restore clean SoftAP config by clearing Apple Vendor IE when stopped if desired
        runCatching { bridge.setAppleHotspotVendorElement(false, ProtocolConstants.DEFAULT_HOTSPOT_TIMEOUT_MS) }
        _appleIeActive.value = false
        _status.value = if (stopped) HotspotStatus.OFF else HotspotStatus.ERROR
        stopped
    }

    suspend fun refreshState(): HotspotCredentials? = withContext(Dispatchers.IO) {
        val bridge = shizukuClient.getBridgeOrNull() ?: return@withContext null
        val active = runCatching { bridge.isHotspotActive }.getOrDefault(false)
        val creds = runCatching { bridge.hotspotCredentials }.getOrNull()
        _credentials.value = creds
        _appleIeActive.value = creds?.appleVendorIeEnabled == true
        _status.value = if (active) HotspotStatus.ACTIVE else HotspotStatus.OFF
        creds
    }

    private fun requireBridge(): IPrivilegedBridge? {
        if (shizukuClient.refreshHealth() != ShizukuHealth.READY) return null
        return shizukuClient.getBridgeOrNull()
    }

    companion object {
        private const val TAG = "HotspotController"

        /** Pure helper used by unit tests to verify the canonical Apple Hotspot Vendor IE payload. */
        fun buildCanonicalAppleVendorIeBytes(): ByteArray =
            ProtocolConstants.APPLE_HOTSPOT_VENDOR_IE_BYTES.clone()
    }
}
