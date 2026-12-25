package dev.continuitybridge.core

/**
 * Target platform for platform-appropriate copy ("your Mac" vs "your phone").
 */
enum class ReadinessPlatform {
    ANDROID,
    MACOS
}

/**
 * Canonical hotspot lifecycle states shared symmetrically with Swift `ConnectionReadinessValidator.swift`.
 */
enum class ReadinessHotspotState {
    IDLE,
    DEBOUNCING,
    REQUESTING,
    JOINING,
    CONNECTED,
    STOPPING,
    FAILED;

    companion object {
        fun fromHotspotStatus(status: HotspotStatus): ReadinessHotspotState = when (status) {
            HotspotStatus.OFF -> IDLE
            HotspotStatus.STARTING -> REQUESTING
            HotspotStatus.ACTIVE -> CONNECTED
            HotspotStatus.STOPPING -> STOPPING
            HotspotStatus.ERROR -> FAILED
        }
    }
}

/**
 * Actionable system panel / intent / in-app trigger paired with a readiness status or warning banner.
 */
enum class ReadinessAction {
    NONE,
    OPEN_APP_SETTINGS,
    OPEN_CONNECTIVITY_SETTINGS,
    ENABLE_BLUETOOTH,
    ENABLE_WIFI,
    OPEN_NOTIFICATION_ACCESS,
    RESCAN
}

/**
 * Semantic visual tint synchronized with Continuity design tokens.
 */
enum class ReadinessTint {
    AMBER,
    WAITING,
    ROSE,
    MINT
}

/**
 * High-level readiness classification for gating UI states and banners.
 */
enum class ReadinessSeverity {
    BLOCKED,
    READY_TO_LINK,
    CONNECTED_DEGRADED,
    CONNECTED
}

/**
 * Secondary non-blocking warning surfaced alongside an active link or Notifications setup.
 */
enum class ReadinessWarningKind {
    WIFI_OFF,
    BLUETOOTH_OFF,
    BLUETOOTH_PERMISSION_MISSING,
    NOTIFICATION_ACCESS_MISSING
}

data class ReadinessWarning(
    val kind: ReadinessWarningKind,
    val title: String,
    val subtitle: String,
    val action: ReadinessAction,
    val ctaLabel: String
)

/**
 * Exhaustive input snapshot evaluated deterministically by [ConnectionReadinessValidator].
 */
data class ConnectionReadinessInput(
    val platform: ReadinessPlatform = ReadinessPlatform.ANDROID,
    val bluetoothOn: Boolean,
    val wifiOn: Boolean,
    val bluetoothPermissionGranted: Boolean,
    val locationPermissionGranted: Boolean = true,
    val notificationAccessGranted: Boolean = true,
    val isConnected: Boolean,
    val bleConnected: Boolean,
    val wifiConnected: Boolean,
    val hotspotState: ReadinessHotspotState = ReadinessHotspotState.IDLE,
    val peerName: String? = null,
    val hotspotSsid: String? = null,
    val hotspotFailureReason: String? = null
)

/**
 * Deterministic, UI-ready output describing badge, hero headline, subtitle, CTA, tint, and warnings.
 * Invariant: `title.length <= 25`, `subtitle.length <= 36`, zero emojis, and NEVER returns "Waiting"
 * when Bluetooth is off, Wi-Fi is off, both are off, or Bluetooth permission is denied.
 */
data class ConnectionReadiness(
    val badge: String,
    val title: String,
    val subtitle: String,
    val action: ReadinessAction,
    val ctaLabel: String,
    val tint: ReadinessTint,
    val severity: ReadinessSeverity,
    val warning: ReadinessWarning?,
    val notificationWarning: ReadinessWarning?
) {
    val isBlocked: Boolean get() = severity == ReadinessSeverity.BLOCKED
    val hasRadioWarning: Boolean get() = warning != null
    val allWarnings: List<ReadinessWarning>
        get() = listOfNotNull(warning, notificationWarning)
}

/**
 * Pure, deterministic cross-platform Radio & Permission Validation Engine
 * synchronized 1:1 with macOS `ConnectionReadinessValidator.swift`.
 */
object ConnectionReadinessValidator {
    const val MAX_TITLE_LENGTH = 25
    const val MAX_SUBTITLE_LENGTH = 36

    fun evaluate(input: ConnectionReadinessInput): ConnectionReadiness {
        val notifWarning = if (input.notificationAccessGranted) {
            null
        } else {
            ReadinessWarning(
                kind = ReadinessWarningKind.NOTIFICATION_ACCESS_MISSING,
                title = "Notifications Paused",
                subtitle = "Enable Notification Access on phone",
                action = ReadinessAction.OPEN_NOTIFICATION_ACCESS,
                ctaLabel = "Enable"
            )
        }

        val effectivelyConnected = input.isConnected || input.bleConnected || input.wifiConnected

        if (!effectivelyConnected) {
            // Strict Priority Order when disconnected (highest wins):
            // 1. Missing Bluetooth permission
            if (!input.bluetoothPermissionGranted) {
                val subtitle = if (input.platform == ReadinessPlatform.ANDROID) {
                    "Grant Nearby Devices to link"
                } else {
                    "Allow Bluetooth in Settings"
                }
                return ConnectionReadiness(
                    badge = "BLUETOOTH ACCESS",
                    title = "Allow Bluetooth",
                    subtitle = subtitle,
                    action = ReadinessAction.OPEN_APP_SETTINGS,
                    ctaLabel = "Allow",
                    tint = ReadinessTint.AMBER,
                    severity = ReadinessSeverity.BLOCKED,
                    warning = null,
                    notificationWarning = notifWarning
                )
            }

            // 2. Both Bluetooth and Wi-Fi OFF
            if (!input.bluetoothOn && !input.wifiOn) {
                val subtitle = if (input.platform == ReadinessPlatform.ANDROID) {
                    "Enable both to link your Mac"
                } else {
                    "Enable both to link your phone"
                }
                return ConnectionReadiness(
                    badge = "RADIOS OFF",
                    title = "Turn on Bluetooth & Wi-Fi",
                    subtitle = subtitle,
                    action = ReadinessAction.OPEN_CONNECTIVITY_SETTINGS,
                    ctaLabel = "Turn On",
                    tint = ReadinessTint.AMBER,
                    severity = ReadinessSeverity.BLOCKED,
                    warning = null,
                    notificationWarning = notifWarning
                )
            }

            // 3. Bluetooth OFF (Wi-Fi ON)
            if (!input.bluetoothOn) {
                return ConnectionReadiness(
                    badge = "BLUETOOTH OFF",
                    title = "Turn on Bluetooth",
                    subtitle = "Needed to discover nearby",
                    action = ReadinessAction.ENABLE_BLUETOOTH,
                    ctaLabel = "Turn On",
                    tint = ReadinessTint.AMBER,
                    severity = ReadinessSeverity.BLOCKED,
                    warning = null,
                    notificationWarning = notifWarning
                )
            }

            // 4. Wi-Fi OFF (Bluetooth ON)
            if (!input.wifiOn) {
                return ConnectionReadiness(
                    badge = "WI-FI OFF",
                    title = "Turn on Wi-Fi",
                    subtitle = "Needed for fast beam & sync",
                    action = ReadinessAction.ENABLE_WIFI,
                    ctaLabel = "Turn On",
                    tint = ReadinessTint.AMBER,
                    severity = ReadinessSeverity.BLOCKED,
                    warning = null,
                    notificationWarning = notifWarning
                )
            }

            // 5. All radios ON and Bluetooth permission granted -> ready & waiting
            val isAndroid = input.platform == ReadinessPlatform.ANDROID
            return ConnectionReadiness(
                badge = if (isAndroid) "WAITING FOR MAC" else "WAITING FOR PHONE",
                title = "Waiting",
                subtitle = if (isAndroid) "Keep your Mac nearby" else "Keep your phone nearby",
                action = ReadinessAction.RESCAN,
                ctaLabel = if (isAndroid) "Ping" else "Reconnect",
                tint = ReadinessTint.WAITING,
                severity = ReadinessSeverity.READY_TO_LINK,
                warning = null,
                notificationWarning = notifWarning
            )
        }

        // Connected: determine transport badge + any partial-degradation radio warning
        val transportBadge = when {
            input.wifiConnected && input.bleConnected -> "LINKED · WI-FI + BT"
            input.wifiConnected -> "LINKED · WI-FI"
            input.bleConnected -> "LINKED · BLUETOOTH"
            else -> "LINKED"
        }

        val hotspotUsingRadio = input.hotspotState == ReadinessHotspotState.CONNECTED ||
            input.hotspotState == ReadinessHotspotState.REQUESTING ||
            input.hotspotState == ReadinessHotspotState.JOINING

        val radioWarning = when {
            !input.wifiOn && !input.wifiConnected && !hotspotUsingRadio -> ReadinessWarning(
                kind = ReadinessWarningKind.WIFI_OFF,
                title = "Wi-Fi is off",
                subtitle = "Turn on Wi-Fi for fast file beam",
                action = ReadinessAction.ENABLE_WIFI,
                ctaLabel = "Turn On"
            )
            !input.bluetoothPermissionGranted -> ReadinessWarning(
                kind = ReadinessWarningKind.BLUETOOTH_PERMISSION_MISSING,
                title = "Bluetooth access needed",
                subtitle = "Allow Bluetooth for Instant Hotspot",
                action = ReadinessAction.OPEN_APP_SETTINGS,
                ctaLabel = "Allow"
            )
            !input.bluetoothOn -> ReadinessWarning(
                kind = ReadinessWarningKind.BLUETOOTH_OFF,
                title = "Bluetooth is off",
                subtitle = "Enable Bluetooth for Instant Hotspot",
                action = ReadinessAction.ENABLE_BLUETOOTH,
                ctaLabel = "Turn On"
            )
            else -> null
        }

        val severity = if (radioWarning != null) {
            ReadinessSeverity.CONNECTED_DEGRADED
        } else {
            ReadinessSeverity.CONNECTED
        }

        return when (input.hotspotState) {
            ReadinessHotspotState.CONNECTED -> {
                val ssid = sanitizeSubtitle(input.hotspotSsid)
                ConnectionReadiness(
                    badge = "BEAMING HOTSPOT",
                    title = "Beaming",
                    subtitle = ssid.ifEmpty { "Instant Hotspot active" },
                    action = ReadinessAction.NONE,
                    ctaLabel = "",
                    tint = ReadinessTint.MINT,
                    severity = severity,
                    warning = radioWarning,
                    notificationWarning = notifWarning
                )
            }
            ReadinessHotspotState.JOINING -> {
                val ssid = sanitizeSubtitle(input.hotspotSsid)
                val sub = if (ssid.isEmpty()) "Joining hotspot…" else clampSubtitle("Joining $ssid…")
                ConnectionReadiness(
                    badge = "CONNECTING",
                    title = "Joining",
                    subtitle = sub,
                    action = ReadinessAction.NONE,
                    ctaLabel = "",
                    tint = ReadinessTint.MINT,
                    severity = severity,
                    warning = radioWarning,
                    notificationWarning = notifWarning
                )
            }
            ReadinessHotspotState.REQUESTING -> {
                val sub = if (input.wifiOn) "Starting phone hotspot…" else "Waking Wi-Fi for hotspot…"
                ConnectionReadiness(
                    badge = "CONNECTING",
                    title = "Connecting",
                    subtitle = sub,
                    action = ReadinessAction.NONE,
                    ctaLabel = "",
                    tint = ReadinessTint.MINT,
                    severity = severity,
                    warning = radioWarning,
                    notificationWarning = notifWarning
                )
            }
            ReadinessHotspotState.DEBOUNCING -> ConnectionReadiness(
                badge = "CONNECTING",
                title = "Connecting",
                subtitle = "Preparing Instant Hotspot…",
                action = ReadinessAction.NONE,
                ctaLabel = "",
                tint = ReadinessTint.MINT,
                severity = severity,
                warning = radioWarning,
                notificationWarning = notifWarning
            )
            ReadinessHotspotState.STOPPING -> ConnectionReadiness(
                badge = "STOPPING HOTSPOT",
                title = "Stopping",
                subtitle = "Turning off hotspot…",
                action = ReadinessAction.NONE,
                ctaLabel = "",
                tint = ReadinessTint.ROSE,
                severity = severity,
                warning = radioWarning,
                notificationWarning = notifWarning
            )
            ReadinessHotspotState.FAILED -> {
                val reason = sanitizeSubtitle(input.hotspotFailureReason)
                ConnectionReadiness(
                    badge = transportBadge,
                    title = "Linked",
                    subtitle = reason.ifEmpty { "Hotspot couldn't start" },
                    action = ReadinessAction.NONE,
                    ctaLabel = "",
                    tint = ReadinessTint.ROSE,
                    severity = severity,
                    warning = radioWarning,
                    notificationWarning = notifWarning
                )
            }
            ReadinessHotspotState.IDLE -> {
                val subtitle = when {
                    !input.wifiOn && !input.wifiConnected -> if (input.platform == ReadinessPlatform.MACOS) {
                        "Wi-Fi off · slide to wake"
                    } else {
                        "Wi-Fi off · fast beam paused"
                    }
                    !input.bluetoothOn -> "Bluetooth off · hotspot paused"
                    else -> if (input.platform == ReadinessPlatform.MACOS) "Hotspot ready" else "Connected to Mac"
                }
                ConnectionReadiness(
                    badge = transportBadge,
                    title = "Linked",
                    subtitle = subtitle,
                    action = ReadinessAction.NONE,
                    ctaLabel = "",
                    tint = ReadinessTint.ROSE,
                    severity = severity,
                    warning = radioWarning,
                    notificationWarning = notifWarning
                )
            }
        }
    }

    private fun sanitizeSubtitle(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        val collapsed = raw.trim().replace(Regex("\\s+"), " ")
        return clampSubtitle(collapsed)
    }

    private fun clampSubtitle(text: String): String {
        if (text.length <= MAX_SUBTITLE_LENGTH) return text
        return text.substring(0, MAX_SUBTITLE_LENGTH - 1).trimEnd() + "…"
    }
}
