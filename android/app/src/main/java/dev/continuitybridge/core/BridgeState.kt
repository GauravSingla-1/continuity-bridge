package dev.continuitybridge.core

import java.util.UUID

enum class BleLinkState {
    IDLE,
    ADVERTISING,
    CONNECTING,
    CONNECTED,
    ERROR
}

enum class LinkTransport {
    NONE,
    WIFI,
    BLE,
    WIFI_AND_BLE
}

enum class ShizukuHealth {
    NOT_INSTALLED,
    UNAVAILABLE,
    PERMISSION_NEEDED,
    READY
}

enum class HotspotStatus {
    OFF,
    STARTING,
    ACTIVE,
    STOPPING,
    ERROR
}

enum class ActivityKind {
    HOTSPOT,
    CLIPBOARD,
    OTP,
    FILE_TRANSFER,
    SYSTEM
}

data class ActivityEntry(
    val id: String = UUID.randomUUID().toString(),
    val kind: ActivityKind,
    val title: String,
    val subtitle: String,
    val timestampMs: Long = System.currentTimeMillis(),
    val copyableText: String? = null,
    val progress: Float? = null,
    val isOutgoing: Boolean = false
)

data class BridgeUiState(
    val linkState: BleLinkState = BleLinkState.IDLE,
    val transport: LinkTransport = LinkTransport.NONE,
    val peerName: String? = null,
    val peerAddress: String? = null,
    val negotiatedMtu: Int = ProtocolConstants.FALLBACK_MTU,
    val rssiDbm: Int = -58,
    val batteryPct: Int = 100,
    val isCharging: Boolean = false,
    val peerBatteryPct: Int? = null,
    val peerIsCharging: Boolean = false,
    val backgroundBridgeReady: Boolean = false,
    val shizukuHealth: ShizukuHealth = ShizukuHealth.NOT_INSTALLED,
    val hotspotStatus: HotspotStatus = HotspotStatus.OFF,
    val hotspotSsid: String? = null,
    val appleVendorIeActive: Boolean = false,
    val companionAssociated: Boolean = false,
    val notificationListenerEnabled: Boolean = false,
    val batteryOptimizationIgnored: Boolean = false,
    val bluetoothOn: Boolean = true,
    val wifiOn: Boolean = true,
    val bluetoothPermissionGranted: Boolean = true,
    val locationPermissionGranted: Boolean = true,
    val postNotificationsPermissionGranted: Boolean = true,
    val clipboardSyncEnabled: Boolean = true,
    val otpSyncEnabled: Boolean = true,
    val notificationSyncEnabled: Boolean = true,
    val mirroredNotificationCount: Int = 0,
    val soundEffectsEnabled: Boolean = true,
    val localDeviceId: String = "",
    val localDeviceName: String = "Android",
    val localWifiIp: String? = null,
    val pairingUri: String = "",
    val lastError: String? = null,
    val toastMessage: String? = null,
    val toastIsError: Boolean = false,
    val activeTransferProgress: Float? = null,
    val activeTransferLabel: String? = null,
    val activityFeed: List<ActivityEntry> = emptyList()
) {
    val isConnected: Boolean
        get() = transport != LinkTransport.NONE || linkState == BleLinkState.CONNECTED

    val bleConnected: Boolean
        get() = transport == LinkTransport.BLE || transport == LinkTransport.WIFI_AND_BLE

    val wifiConnected: Boolean
        get() = transport == LinkTransport.WIFI || transport == LinkTransport.WIFI_AND_BLE

    /** Truthful cross-platform radio & permission readiness evaluated deterministically. */
    val readiness: ConnectionReadiness
        get() = ConnectionReadinessValidator.evaluate(
            ConnectionReadinessInput(
                platform = ReadinessPlatform.ANDROID,
                bluetoothOn = bluetoothOn,
                wifiOn = wifiOn,
                bluetoothPermissionGranted = bluetoothPermissionGranted,
                locationPermissionGranted = locationPermissionGranted,
                notificationAccessGranted = notificationListenerEnabled,
                isConnected = isConnected,
                bleConnected = bleConnected,
                wifiConnected = wifiConnected,
                hotspotState = ReadinessHotspotState.fromHotspotStatus(hotspotStatus),
                peerName = peerName,
                hotspotSsid = hotspotSsid,
                hotspotFailureReason = if (hotspotStatus == HotspotStatus.ERROR) lastError else null
            )
        )

    /** Human-readable MacBook battery / truthful radio readiness summary shown on Android MacBook card. */
    val macBatteryLabel: String
        get() = when {
            !isConnected -> readiness.subtitle
            peerBatteryPct == null -> "Connected to Mac"
            peerIsCharging -> "$peerBatteryPct% · Charging"
            else -> "$peerBatteryPct% battery"
        }
}
