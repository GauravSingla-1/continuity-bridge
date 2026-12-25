import Foundation

/// Target device platform for platform-appropriate copy ("your Mac" vs "your phone").
public enum ReadinessPlatform: String, CaseIterable, Equatable, Hashable, Sendable {
    case macOS
    case android
}

/// Canonical hotspot lifecycle states shared symmetrically with Android `ConnectionReadinessValidator.kt`.
public enum ReadinessHotspotState: String, CaseIterable, Equatable, Hashable, Sendable {
    case idle
    case debouncing
    case requesting
    case joining
    case connected
    case stopping
    case failed

    public init(from state: HotspotStateMachine.State) {
        switch state {
        case .idle, .connectedToWifi:
            self = .idle
        case .debouncing, .checkingKnownNetworks:
            self = .debouncing
        case .requestingHotspot:
            self = .requesting
        case .joiningHotspot:
            self = .joining
        case .connectedToHotspot:
            self = .connected
        case .failed:
            self = .failed
        }
    }
}

/// Actionable system intent or in-app trigger paired with a readiness status or warning banner.
public enum ReadinessAction: String, CaseIterable, Equatable, Hashable, Sendable {
    case none
    case openAppSettings
    case openConnectivitySettings
    case enableBluetooth
    case enableWifi
    case openNotificationAccess
    case rescan
}

/// Visual semantic tint synchronized with the Continuity design tokens.
public enum ReadinessTint: String, CaseIterable, Equatable, Hashable, Sendable {
    case amber
    case waiting
    case rose
    case mint
}

/// High-level readiness classification for gating UI states and banners.
public enum ReadinessSeverity: String, CaseIterable, Equatable, Hashable, Sendable {
    case blocked
    case readyToLink
    case connectedDegraded
    case connected
}

/// Secondary non-blocking warning surfaced alongside an active link or Notifications tab.
public enum ReadinessWarningKind: String, CaseIterable, Equatable, Hashable, Sendable {
    case wifiOff
    case bluetoothOff
    case bluetoothPermissionMissing
    case notificationAccessMissing
}

public struct ReadinessWarning: Equatable, Hashable, Sendable {
    public let kind: ReadinessWarningKind
    public let title: String
    public let subtitle: String
    public let action: ReadinessAction
    public let ctaLabel: String

    public init(
        kind: ReadinessWarningKind,
        title: String,
        subtitle: String,
        action: ReadinessAction,
        ctaLabel: String
    ) {
        self.kind = kind
        self.title = title
        self.subtitle = subtitle
        self.action = action
        self.ctaLabel = ctaLabel
    }
}

/// Exhaustive input snapshot evaluated deterministically by `ConnectionReadinessValidator`.
public struct ConnectionReadinessInput: Equatable, Hashable, Sendable {
    public let platform: ReadinessPlatform
    public let bluetoothOn: Bool
    public let wifiOn: Bool
    public let bluetoothPermissionGranted: Bool
    public let locationPermissionGranted: Bool
    public let notificationAccessGranted: Bool
    public let isConnected: Bool
    public let bleConnected: Bool
    public let wifiConnected: Bool
    public let hotspotState: ReadinessHotspotState
    public let peerName: String?
    public let hotspotSsid: String?
    public let hotspotFailureReason: String?

    public init(
        platform: ReadinessPlatform = .macOS,
        bluetoothOn: Bool,
        wifiOn: Bool,
        bluetoothPermissionGranted: Bool,
        locationPermissionGranted: Bool = true,
        notificationAccessGranted: Bool = true,
        isConnected: Bool,
        bleConnected: Bool,
        wifiConnected: Bool,
        hotspotState: ReadinessHotspotState = .idle,
        peerName: String? = nil,
        hotspotSsid: String? = nil,
        hotspotFailureReason: String? = nil
    ) {
        self.platform = platform
        self.bluetoothOn = bluetoothOn
        self.wifiOn = wifiOn
        self.bluetoothPermissionGranted = bluetoothPermissionGranted
        self.locationPermissionGranted = locationPermissionGranted
        self.notificationAccessGranted = notificationAccessGranted
        self.isConnected = isConnected
        self.bleConnected = bleConnected
        self.wifiConnected = wifiConnected
        self.hotspotState = hotspotState
        self.peerName = peerName
        self.hotspotSsid = hotspotSsid
        self.hotspotFailureReason = hotspotFailureReason
    }
}

/// Deterministic, UI-ready output describing badge, hero headline, subtitle, CTA, tint, and warnings.
/// Invariant: `title.count <= 25`, `subtitle.count <= 36`, zero emojis, and NEVER returns "Waiting"
/// when Bluetooth is off, Wi-Fi is off, both are off, or Bluetooth permission is denied.
public struct ConnectionReadiness: Equatable, Hashable, Sendable {
    public let badge: String
    public let title: String
    public let subtitle: String
    public let action: ReadinessAction
    public let ctaLabel: String
    public let tint: ReadinessTint
    public let severity: ReadinessSeverity
    public let warning: ReadinessWarning?
    public let notificationWarning: ReadinessWarning?

    public init(
        badge: String,
        title: String,
        subtitle: String,
        action: ReadinessAction,
        ctaLabel: String,
        tint: ReadinessTint,
        severity: ReadinessSeverity,
        warning: ReadinessWarning?,
        notificationWarning: ReadinessWarning?
    ) {
        self.badge = badge
        self.title = title
        self.subtitle = subtitle
        self.action = action
        self.ctaLabel = ctaLabel
        self.tint = tint
        self.severity = severity
        self.warning = warning
        self.notificationWarning = notificationWarning
    }

    public var isBlocked: Bool { severity == .blocked }
    public var hasRadioWarning: Bool { warning != nil }

    public var allWarnings: [ReadinessWarning] {
        var list: [ReadinessWarning] = []
        if let warning { list.append(warning) }
        if let notificationWarning { list.append(notificationWarning) }
        return list
    }
}

/// Pure, deterministic cross-platform Radio & Permission Validation Engine.
public enum ConnectionReadinessValidator {
    public static let maxTitleLength = 25
    public static let maxSubtitleLength = 36

    public static func evaluate(_ input: ConnectionReadinessInput) -> ConnectionReadiness {
        let notifWarning: ReadinessWarning? = input.notificationAccessGranted
            ? nil
            : ReadinessWarning(
                kind: .notificationAccessMissing,
                title: "Notifications Paused",
                subtitle: "Enable Notification Access on phone",
                action: .openNotificationAccess,
                ctaLabel: "Enable"
            )

        let effectivelyConnected = input.isConnected || input.bleConnected || input.wifiConnected

        if !effectivelyConnected {
            // Strict Priority Order when disconnected (highest wins):
            // 1. Missing Bluetooth permission
            if !input.bluetoothPermissionGranted {
                let subtitle = input.platform == .android
                    ? "Grant Nearby Devices to link"
                    : "Allow Bluetooth in Settings"
                return ConnectionReadiness(
                    badge: "BLUETOOTH ACCESS",
                    title: "Allow Bluetooth",
                    subtitle: subtitle,
                    action: .openAppSettings,
                    ctaLabel: "Allow",
                    tint: .amber,
                    severity: .blocked,
                    warning: nil,
                    notificationWarning: notifWarning
                )
            }

            // 2. Both Bluetooth and Wi-Fi OFF
            if !input.bluetoothOn && !input.wifiOn {
                let subtitle = input.platform == .android
                    ? "Enable both to link your Mac"
                    : "Enable both to link your phone"
                return ConnectionReadiness(
                    badge: "RADIOS OFF",
                    title: "Turn on Bluetooth & Wi-Fi",
                    subtitle: subtitle,
                    action: .openConnectivitySettings,
                    ctaLabel: "Turn On",
                    tint: .amber,
                    severity: .blocked,
                    warning: nil,
                    notificationWarning: notifWarning
                )
            }

            // 3. Bluetooth OFF (Wi-Fi ON)
            if !input.bluetoothOn {
                return ConnectionReadiness(
                    badge: "BLUETOOTH OFF",
                    title: "Turn on Bluetooth",
                    subtitle: "Needed to discover nearby",
                    action: .enableBluetooth,
                    ctaLabel: "Turn On",
                    tint: .amber,
                    severity: .blocked,
                    warning: nil,
                    notificationWarning: notifWarning
                )
            }

            // 4. Wi-Fi OFF (Bluetooth ON)
            if !input.wifiOn {
                return ConnectionReadiness(
                    badge: "WI-FI OFF",
                    title: "Turn on Wi-Fi",
                    subtitle: "Needed for fast beam & sync",
                    action: .enableWifi,
                    ctaLabel: "Turn On",
                    tint: .amber,
                    severity: .blocked,
                    warning: nil,
                    notificationWarning: notifWarning
                )
            }

            // 5. All radios ON and Bluetooth permission granted -> ready & waiting
            let isAndroid = input.platform == .android
            return ConnectionReadiness(
                badge: isAndroid ? "WAITING FOR MAC" : "WAITING FOR PHONE",
                title: "Waiting",
                subtitle: isAndroid ? "Keep your Mac nearby" : "Keep your phone nearby",
                action: .rescan,
                ctaLabel: isAndroid ? "Ping" : "Reconnect",
                tint: .waiting,
                severity: .readyToLink,
                warning: nil,
                notificationWarning: notifWarning
            )
        }

        // Connected: determine transport badge + any partial-degradation radio warning
        let transportBadge: String
        switch (input.wifiConnected, input.bleConnected) {
        case (true, true):
            transportBadge = "LINKED · WI-FI + BT"
        case (true, false):
            transportBadge = "LINKED · WI-FI"
        case (false, true):
            transportBadge = "LINKED · BLUETOOTH"
        case (false, false):
            transportBadge = "LINKED"
        }

        let hotspotUsingRadio = input.hotspotState == .connected
            || input.hotspotState == .requesting
            || input.hotspotState == .joining

        let radioWarning: ReadinessWarning?
        if !input.wifiOn && !input.wifiConnected && !hotspotUsingRadio {
            radioWarning = ReadinessWarning(
                kind: .wifiOff,
                title: "Wi-Fi is off",
                subtitle: "Turn on Wi-Fi for fast file beam",
                action: .enableWifi,
                ctaLabel: "Turn On"
            )
        } else if !input.bluetoothPermissionGranted {
            radioWarning = ReadinessWarning(
                kind: .bluetoothPermissionMissing,
                title: "Bluetooth access needed",
                subtitle: "Allow Bluetooth for Instant Hotspot",
                action: .openAppSettings,
                ctaLabel: "Allow"
            )
        } else if !input.bluetoothOn {
            radioWarning = ReadinessWarning(
                kind: .bluetoothOff,
                title: "Bluetooth is off",
                subtitle: "Enable Bluetooth for Instant Hotspot",
                action: .enableBluetooth,
                ctaLabel: "Turn On"
            )
        } else {
            radioWarning = nil
        }

        let severity: ReadinessSeverity = radioWarning != nil ? .connectedDegraded : .connected

        switch input.hotspotState {
        case .connected:
            let ssid = sanitizeSubtitle(input.hotspotSsid)
            return ConnectionReadiness(
                badge: "BEAMING HOTSPOT",
                title: "Beaming",
                subtitle: ssid.isEmpty ? "Instant Hotspot active" : ssid,
                action: .none,
                ctaLabel: "",
                tint: .mint,
                severity: severity,
                warning: radioWarning,
                notificationWarning: notifWarning
            )

        case .joining:
            let ssid = sanitizeSubtitle(input.hotspotSsid)
            let sub = ssid.isEmpty ? "Joining hotspot…" : clampSubtitle("Joining \(ssid)…")
            return ConnectionReadiness(
                badge: "CONNECTING",
                title: "Joining",
                subtitle: sub,
                action: .none,
                ctaLabel: "",
                tint: .mint,
                severity: severity,
                warning: radioWarning,
                notificationWarning: notifWarning
            )

        case .requesting:
            let sub = input.wifiOn ? "Starting phone hotspot…" : "Waking Wi-Fi for hotspot…"
            return ConnectionReadiness(
                badge: "CONNECTING",
                title: "Connecting",
                subtitle: sub,
                action: .none,
                ctaLabel: "",
                tint: .mint,
                severity: severity,
                warning: radioWarning,
                notificationWarning: notifWarning
            )

        case .debouncing:
            return ConnectionReadiness(
                badge: "CONNECTING",
                title: "Connecting",
                subtitle: "Preparing Instant Hotspot…",
                action: .none,
                ctaLabel: "",
                tint: .mint,
                severity: severity,
                warning: radioWarning,
                notificationWarning: notifWarning
            )

        case .stopping:
            return ConnectionReadiness(
                badge: "STOPPING HOTSPOT",
                title: "Stopping",
                subtitle: "Turning off hotspot…",
                action: .none,
                ctaLabel: "",
                tint: .rose,
                severity: severity,
                warning: radioWarning,
                notificationWarning: notifWarning
            )

        case .failed:
            let reason = sanitizeSubtitle(input.hotspotFailureReason)
            return ConnectionReadiness(
                badge: transportBadge,
                title: "Linked",
                subtitle: reason.isEmpty ? "Hotspot couldn't start" : reason,
                action: .none,
                ctaLabel: "",
                tint: .rose,
                severity: severity,
                warning: radioWarning,
                notificationWarning: notifWarning
            )

        case .idle:
            let subtitle: String
            if !input.wifiOn && !input.wifiConnected {
                subtitle = input.platform == .macOS
                    ? "Wi-Fi off · slide to wake"
                    : "Wi-Fi off · fast beam paused"
            } else if !input.bluetoothOn {
                subtitle = "Bluetooth off · hotspot paused"
            } else {
                subtitle = input.platform == .macOS ? "Hotspot ready" : "Connected to Mac"
            }
            return ConnectionReadiness(
                badge: transportBadge,
                title: "Linked",
                subtitle: subtitle,
                action: .none,
                ctaLabel: "",
                tint: .rose,
                severity: severity,
                warning: radioWarning,
                notificationWarning: notifWarning
            )
        }
    }

    private static func sanitizeSubtitle(_ raw: String?) -> String {
        guard let raw else { return "" }
        let collapsed = raw
            .components(separatedBy: .whitespacesAndNewlines)
            .filter { !$0.isEmpty }
            .joined(separator: " ")
            .trimmingCharacters(in: .whitespacesAndNewlines)
        return clampSubtitle(collapsed)
    }

    private static func clampSubtitle(_ text: String) -> String {
        guard text.count > maxSubtitleLength else { return text }
        let idx = text.index(text.startIndex, offsetBy: maxSubtitleLength - 1)
        return String(text[..<idx]).trimmingCharacters(in: .whitespaces) + "…"
    }
}
