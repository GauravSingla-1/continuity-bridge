package dev.continuitybridge.core

import java.util.UUID

enum class BleLinkState {
    IDLE,
    ADVERTISING,
    CONNECTING,
    CONNECTED,
    ERROR
}

enum class ShizukuHealth {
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
    val peerName: String? = null,
    val peerAddress: String? = null,
    val negotiatedMtu: Int = ProtocolConstants.FALLBACK_MTU,
    val rssiDbm: Int = -58,
    val batteryPct: Int = 100,
    val isCharging: Boolean = false,
    val shizukuHealth: ShizukuHealth = ShizukuHealth.UNAVAILABLE,
    val hotspotStatus: HotspotStatus = HotspotStatus.OFF,
    val hotspotSsid: String? = null,
    val appleVendorIeActive: Boolean = false,
    val companionAssociated: Boolean = false,
    val notificationListenerEnabled: Boolean = false,
    val batteryOptimizationIgnored: Boolean = false,
    val clipboardSyncEnabled: Boolean = true,
    val otpSyncEnabled: Boolean = true,
    val localDeviceId: String = "",
    val localDeviceName: String = "Android",
    val pairingUri: String = "",
    val lastError: String? = null,
    val activeTransferProgress: Float? = null,
    val activeTransferLabel: String? = null,
    val activityFeed: List<ActivityEntry> = emptyList()
)
