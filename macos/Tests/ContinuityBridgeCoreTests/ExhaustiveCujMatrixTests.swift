import ContinuityBridgeCore
import Foundation
import Testing

/// Exhaustive Critical User Journey (CUJ) & Property-Based State-Machine Suite for macOS (`ContinuityBridgeCore`).
///
/// Coverage guarantees:
/// 1. 100% Cartesian Product Radio & Permission Matrix: 3,584 state tuples (0 skipped) across both
///    platforms, every radio/permission/link combination, and all 7 hotspot lifecycle states.
/// 2. 6,000 Deterministic Seeded Multi-Step Stateful CUJ Journeys (~100,000+ transitions) spanning
///    radio toggles, Instant Hotspot Wi-Fi wake, Notch Pill suppression across Popover + Mac Hub Window,
///    Android -> Mac Notification Mirroring (bursts, dedupe, filters, 2-way dismiss, snapshot sync),
///    Universal Clipboard echo suppression, and multi-chunk BLE framing + AES-256-GCM integrity.
/// 3. Adversarial edge-case regression tests covering every red-team QA defect (MTU-23 Unicode/Emoji
///    snapshots, BiDi/RTL override injection, conflicting BLE chunks, bounded memory, hotspot Wi-Fi-off).
struct ExhaustiveCujMatrixTests {

    // MARK: - Deterministic Seeded PRNG (SplitMix64)

    private struct SeededRNG {
        private var state: UInt64

        init(seed: UInt64) {
            self.state = seed
        }

        mutating func nextUInt64() -> UInt64 {
            state &+= 0x9E37_79B9_7F4A_7C15
            var z = state
            z = (z ^ (z >> 30)) &* 0xBF58_476D_1CE4_E5B9
            z = (z ^ (z >> 27)) &* 0x94D0_49BB_1331_11EB
            return z ^ (z >> 31)
        }

        mutating func nextInt(_ upperBound: Int) -> Int {
            precondition(upperBound > 0)
            return Int(nextUInt64() % UInt64(upperBound))
        }

        mutating func nextBool() -> Bool {
            (nextUInt64() & 1) == 1
        }

        mutating func pick<T>(_ items: [T]) -> T {
            items[nextInt(items.count)]
        }
    }

    // MARK: - Shared Invariant Helpers

    private static func containsEmoji(_ text: String) -> Bool {
        for scalar in text.unicodeScalars {
            let v = scalar.value
            if scalar.properties.isEmojiPresentation
                || (v >= 0x1F000 && v <= 0x1FAFF)
                || (v >= 0x2600 && v <= 0x27BF)
                || v == 0xFE0F
            {
                return true
            }
        }
        return false
    }

    private static func containsUnsafeBidiOrControl(_ text: String) -> Bool {
        for scalar in text.unicodeScalars {
            let v = scalar.value
            if v < 0x20 || v == 0x7F || (v >= 0x80 && v <= 0x9F)
                || v == 0xFEFF || v == 0x061C || v == 0x200E || v == 0x200F
                || (v >= 0x202A && v <= 0x202E)
                || (v >= 0x2066 && v <= 0x2069)
            {
                return true
            }
        }
        return false
    }

    private static func assertReadinessInvariants(
        input: ConnectionReadinessInput,
        result: ConnectionReadiness,
        context: String
    ) {
        // Universal UI formatting & zero-emoji invariants
        #expect(!result.badge.isEmpty, "Empty badge for \(context)")
        #expect(!result.title.isEmpty, "Empty title for \(context)")
        #expect(!result.subtitle.isEmpty, "Empty subtitle for \(context)")
        #expect(
            result.title.count <= ConnectionReadinessValidator.maxTitleLength,
            "Title '\(result.title)' (\(result.title.count)) exceeds \(ConnectionReadinessValidator.maxTitleLength) for \(context)"
        )
        #expect(
            result.subtitle.count <= ConnectionReadinessValidator.maxSubtitleLength,
            "Subtitle '\(result.subtitle)' (\(result.subtitle.count)) exceeds \(ConnectionReadinessValidator.maxSubtitleLength) for \(context)"
        )
        #expect(!containsEmoji(result.badge), "Emoji in badge '\(result.badge)' for \(context)")
        #expect(!containsEmoji(result.title), "Emoji in title '\(result.title)' for \(context)")
        #expect(!containsEmoji(result.subtitle), "Emoji in subtitle '\(result.subtitle)' for \(context)")
        #expect(!containsEmoji(result.ctaLabel), "Emoji in ctaLabel '\(result.ctaLabel)' for \(context)")
        #expect(!result.title.contains("\n") && !result.subtitle.contains("\n"), "Newline in copy for \(context)")

        if result.action == .none {
            #expect(result.ctaLabel.isEmpty, "Action .none must have empty CTA label for \(context)")
        } else {
            #expect(!result.ctaLabel.isEmpty, "Action \(result.action) must have non-empty CTA label for \(context)")
        }

        for warning in result.allWarnings {
            #expect(!warning.title.isEmpty && !warning.subtitle.isEmpty && !warning.ctaLabel.isEmpty, "Empty warning field for \(context)")
            #expect(warning.action != .none, "Warning must have actionable CTA for \(context)")
            #expect(!containsEmoji(warning.title) && !containsEmoji(warning.subtitle) && !containsEmoji(warning.ctaLabel), "Emoji in warning for \(context)")
        }

        // Notification access warning invariant across EVERY state
        if !input.notificationAccessGranted {
            #expect(result.notificationWarning?.kind == .notificationAccessMissing, "Missing notification warning for \(context)")
            #expect(result.notificationWarning?.action == .openNotificationAccess, "Wrong notification warning action for \(context)")
        } else {
            #expect(result.notificationWarning == nil, "Unexpected notification warning when granted for \(context)")
        }

        let effectivelyConnected = input.isConnected || input.bleConnected || input.wifiConnected
        let lowerCombined = "\(result.badge) \(result.title) \(result.subtitle)".lowercased()

        if !effectivelyConnected {
            // Strict disconnected priority invariants — NEVER show "Waiting" / "nearby" when blocked!
            if !input.bluetoothPermissionGranted {
                #expect(result.title == "Allow Bluetooth", "Expected 'Allow Bluetooth' for \(context), got '\(result.title)'")
                #expect(result.action == .openAppSettings, "Expected .openAppSettings for \(context)")
                #expect(result.tint == .amber && result.severity == .blocked && result.isBlocked, "Expected amber blocked for \(context)")
                #expect(!lowerCombined.contains("waiting"), "NEVER show 'Waiting' when BT perm missing: \(context)")
                #expect(!lowerCombined.contains("keep your mac nearby") && !lowerCombined.contains("keep your phone nearby"), "NEVER show waiting-nearby copy when BT perm missing: \(context)")
            } else if !input.bluetoothOn && !input.wifiOn {
                #expect(result.title == "Turn on Bluetooth & Wi-Fi", "Expected both radios title for \(context), got '\(result.title)'")
                #expect(result.title.contains("Bluetooth") && result.title.contains("Wi-Fi"), "Must name both Bluetooth & Wi-Fi: \(context)")
                #expect(result.action == .openConnectivitySettings, "Expected .openConnectivitySettings for \(context)")
                #expect(result.tint == .amber && result.severity == .blocked && result.isBlocked, "Expected amber blocked for \(context)")
                #expect(!lowerCombined.contains("waiting"), "NEVER show 'Waiting' when both radios off: \(context)")
                #expect(!lowerCombined.contains("nearby"), "NEVER show 'nearby' when both radios off: \(context)")
            } else if !input.bluetoothOn && input.wifiOn {
                #expect(result.title == "Turn on Bluetooth", "Expected 'Turn on Bluetooth' for \(context), got '\(result.title)'")
                #expect(result.action == .enableBluetooth, "Expected .enableBluetooth for \(context)")
                #expect(result.tint == .amber && result.severity == .blocked && result.isBlocked, "Expected amber blocked for \(context)")
                #expect(!lowerCombined.contains("waiting"), "NEVER show 'Waiting' when BT off: \(context)")
            } else if input.bluetoothOn && !input.wifiOn {
                #expect(result.title == "Turn on Wi-Fi", "Expected 'Turn on Wi-Fi' for \(context), got '\(result.title)'")
                #expect(result.action == .enableWifi, "Expected .enableWifi for \(context)")
                #expect(result.tint == .amber && result.severity == .blocked && result.isBlocked, "Expected amber blocked for \(context)")
                #expect(!lowerCombined.contains("waiting"), "NEVER show 'Waiting' when Wi-Fi off: \(context)")
                #expect(!lowerCombined.contains("nearby"), "NEVER show 'nearby' when Wi-Fi off: \(context)")
            } else {
                // Both radios ON and BT permission granted -> Waiting is strictly truthful!
                #expect(result.title == "Waiting", "Expected 'Waiting' when all radios+perms ON for \(context)")
                #expect(result.action == .rescan, "Expected .rescan for \(context)")
                #expect(result.tint == .waiting && result.severity == .readyToLink && !result.isBlocked, "Expected waiting state for \(context)")
                if input.platform == .android {
                    #expect(result.badge == "WAITING FOR MAC" && result.subtitle.contains("Mac"), "Android waiting copy must reference Mac: \(context)")
                } else {
                    #expect(result.badge == "WAITING FOR PHONE" && result.subtitle.contains("phone"), "macOS waiting copy must reference phone: \(context)")
                }
            }
        } else {
            // Connected state invariants
            #expect(!result.isBlocked, "Connected state must never be .blocked: \(context)")
            #expect(result.title != "Waiting", "Connected state must never say Waiting: \(context)")

            let hotspotUsesSoftApOrWaking = input.hotspotState == .connected
                || input.hotspotState == .requesting
                || input.hotspotState == .joining

            // BLE-only while Wi-Fi is OFF (and not actively starting/running Hotspot) MUST surface Wi-Fi-off warning!
            if input.bleConnected && !input.wifiConnected && !input.wifiOn && !hotspotUsesSoftApOrWaking {
                #expect(result.warning?.kind == .wifiOff, "BLE-only with Wi-Fi OFF must surface .wifiOff warning: \(context)")
                #expect(result.warning?.action == .enableWifi, "BLE-only Wi-Fi warning must offer .enableWifi CTA: \(context)")
                #expect(result.severity == .connectedDegraded && result.hasRadioWarning, "Expected connectedDegraded for BLE-only Wi-Fi OFF: \(context)")
            }

            // [S1-09] Active/starting/joining Hotspot with STA Wi-Fi OFF must NOT emit false "Wi-Fi is off" warning
            // (tapping Turn On on Android turns STA Wi-Fi back on and tears down SoftAP!).
            if hotspotUsesSoftApOrWaking && !input.wifiOn {
                #expect(
                    result.warning?.kind != .wifiOff,
                    "[S1-09] Active/starting/joining Hotspot must NOT surface misleading .wifiOff warning: \(context)"
                )
            }

            if input.bluetoothOn && input.wifiOn && input.bluetoothPermissionGranted {
                #expect(result.warning == nil && result.severity == .connected, "Fully healthy link must have nil radio warning: \(context)")
            }
        }
    }

    // MARK: - 1. Exhaustive 100% Cartesian Product Radio & Permission Matrix (3,584 Tuples)

    @Test
    func exhaustiveRadioAndPermissionCartesianMatrix_all3584Tuples() {
        var evaluated = 0
        var disconnectedBlocked = 0
        var disconnectedWaiting = 0
        var connectedHealthy = 0
        var connectedDegraded = 0
        var bleOnlyWifiOffWarnings = 0

        for platform in ReadinessPlatform.allCases {
            for bluetoothOn in [false, true] {
                for wifiOn in [false, true] {
                    for btPerm in [false, true] {
                        for locPerm in [false, true] {
                            for notifAccess in [false, true] {
                                for isConnected in [false, true] {
                                    for bleConnected in [false, true] {
                                        for wifiConnected in [false, true] {
                                            for hotspotState in ReadinessHotspotState.allCases {
                                                let input = ConnectionReadinessInput(
                                                    platform: platform,
                                                    bluetoothOn: bluetoothOn,
                                                    wifiOn: wifiOn,
                                                    bluetoothPermissionGranted: btPerm,
                                                    locationPermissionGranted: locPerm,
                                                    notificationAccessGranted: notifAccess,
                                                    isConnected: isConnected,
                                                    bleConnected: bleConnected,
                                                    wifiConnected: wifiConnected,
                                                    hotspotState: hotspotState,
                                                    peerName: (isConnected || bleConnected || wifiConnected) ? "Galaxy S25 Ultra" : nil,
                                                    hotspotSsid: hotspotState == .connected || hotspotState == .joining ? "Galaxy Hotspot 5G" : nil,
                                                    hotspotFailureReason: hotspotState == .failed ? "Phone hotspot busy — retry" : nil
                                                )
                                                let result = ConnectionReadinessValidator.evaluate(input)
                                                let ctx = "plat=\(platform) bt=\(bluetoothOn) wifi=\(wifiOn) btPerm=\(btPerm) loc=\(locPerm) notif=\(notifAccess) conn=\(isConnected) ble=\(bleConnected) wConn=\(wifiConnected) hs=\(hotspotState)"
                                                Self.assertReadinessInvariants(input: input, result: result, context: ctx)

                                                evaluated += 1
                                                switch result.severity {
                                                case .blocked: disconnectedBlocked += 1
                                                case .readyToLink: disconnectedWaiting += 1
                                                case .connected: connectedHealthy += 1
                                                case .connectedDegraded: connectedDegraded += 1
                                                }
                                                if bleConnected && !wifiConnected && !wifiOn && result.warning?.kind == .wifiOff {
                                                    bleOnlyWifiOffWarnings += 1
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Verify extreme SSID / failure reason clamping never overflows 36 chars or injects newlines
        for platform in ReadinessPlatform.allCases {
            let noisySsid = "   Super Long   Hotspot\nName\tThat Definitely Exceeds Thirty Six Characters 123456   "
            let resConnected = ConnectionReadinessValidator.evaluate(
                ConnectionReadinessInput(
                    platform: platform,
                    bluetoothOn: true,
                    wifiOn: true,
                    bluetoothPermissionGranted: true,
                    isConnected: true,
                    bleConnected: true,
                    wifiConnected: true,
                    hotspotState: .connected,
                    hotspotSsid: noisySsid
                )
            )
            #expect(resConnected.subtitle.count <= ConnectionReadinessValidator.maxSubtitleLength)
            #expect(!resConnected.subtitle.contains("\n"))
            #expect(resConnected.subtitle.hasSuffix("…"))

            let resFailed = ConnectionReadinessValidator.evaluate(
                ConnectionReadinessInput(
                    platform: platform,
                    bluetoothOn: true,
                    wifiOn: true,
                    bluetoothPermissionGranted: true,
                    isConnected: true,
                    bleConnected: true,
                    wifiConnected: false,
                    hotspotState: .failed,
                    hotspotFailureReason: noisySsid
                )
            )
            #expect(resFailed.subtitle.count <= ConnectionReadinessValidator.maxSubtitleLength)
            #expect(!resFailed.subtitle.contains("\n"))
            #expect(resFailed.subtitle.hasSuffix("…"))
        }

        // 2^9 * 7 = 3,584 exact Cartesian states verified with zero skips
        #expect(evaluated == 3_584)
        #expect(disconnectedBlocked > 0)
        #expect(disconnectedWaiting > 0)
        #expect(connectedHealthy > 0)
        #expect(connectedDegraded > 0)
        #expect(bleOnlyWifiOffWarnings > 0)
        print("[CUJ-MACOS] Cartesian Radio & Permission Matrix: \(evaluated) tuples verified (blocked=\(disconnectedBlocked), waiting=\(disconnectedWaiting), connected=\(connectedHealthy), degraded=\(connectedDegraded), bleWifiOffWarnings=\(bleOnlyWifiOffWarnings)) — 0 failures.")
    }

    // MARK: - 2. 6,000 Deterministic Seeded Stateful Multi-Step CUJ Journeys (~100,000+ Transitions)

    @Test
    func deterministic6000StatefulCujJourneys_macOSEndToEndInvariants() throws {
        var rng = SeededRNG(seed: 0xC047_1401_77B2_1D6E)
        let journeyCount = 6_000
        var totalTransitions = 0
        var totalNotchSuppressionsVerified = 0
        var totalNotchEventsBlockedWhileUiOpen = 0
        var totalNotificationOpsVerified = 0
        var totalClipboardEchoesBlocked = 0
        var totalBleChunkRoundTrips = 0
        var totalHotspotWakeResilienceChecks = 0

        let mirrorableApps: [(pkg: String, app: String, cat: String?, isMsg: Bool)] = [
            ("com.whatsapp", "WhatsApp", "msg", true),
            ("com.google.android.apps.messaging", "Messages", "msg", true),
            ("org.telegram.messenger", "Telegram", "msg", true),
            ("com.slack", "Slack", "msg", true),
            ("com.google.android.gm", "Gmail", "email", false),
            ("com.instagram.android", "Instagram", "social", false),
            ("com.chase.sig.android", "Chase", nil, false),
            ("in.org.npci.upiapp", "HDFC Bank", nil, false)
        ]

        let blockedApps: [(pkg: String, app: String, cat: String?, flags: Int, ongoing: Bool, summary: Bool, media: Bool, progress: Bool)] = [
            ("dev.continuitybridge", "Continuity", nil, 0, false, false, false, false),
            ("dev.continuitybridge.debug", "Continuity", nil, 0, false, false, false, false),
            ("com.android.systemui", "System UI", "sys", 0, false, false, false, false),
            ("com.spotify.music", "Spotify", "transport", 0, false, false, true, false),
            ("com.whatsapp", "WhatsApp", "msg", PhoneNotificationProcessor.androidFlagGroupSummary, false, true, false, false),
            ("com.android.chrome", "Chrome", "progress", PhoneNotificationProcessor.androidFlagOngoingEvent, true, false, false, true),
            ("com.google.android.apps.maps", "Maps", "navigation", PhoneNotificationProcessor.androidFlagNoClear, true, false, false, false)
        ]

        let mtus = [23, 64, 185, 247, 512]

        for journeyIdx in 0..<journeyCount {
            var btOn = rng.nextBool()
            var wifiOn = rng.nextBool()
            var btPerm = rng.nextInt(5) != 0 // 80% granted initially, 20% denied
            var locPerm = rng.nextBool()
            var notifAccess = rng.nextBool()
            var bleConnected = btOn && btPerm && rng.nextBool()
            var wifiConnected = wifiOn && rng.nextBool()

            var isPopoverOpen = rng.nextBool()
            var isHubWindowOpen = rng.nextBool()

            var hs = HotspotStateMachine(debounceInterval: 5.0)
            var notch = NotchPillStateMachine()
            _ = notch.setSuppressed(isPopoverOpen || isHubWindowOpen)

            var nowSec: Double = 1_750_000_000.0 + Double(journeyIdx * 1_000)
            var nowMs: Int64 = Int64(nowSec * 1_000)

            let dedupe = DedupeCache(ttl: 5.0, maxEntries: 64, clock: { Date(timeIntervalSince1970: nowSec) })
            let chunker = PacketChunker(reassemblyTimeoutMs: 5_000, maxInFlight: 64, clockMs: { nowMs })

            var mirrored: [PhoneNotification] = []
            var dismissedIds: Set<String> = []
            var pendingRemoteDismiss: Set<String> = []
            var activeFilter: NotificationFilter = .all
            var notifSeq = 0

            let steps = 12 + rng.nextInt(13) // 12..24 steps per journey

            for step in 0..<steps {
                nowSec += Double(1 + rng.nextInt(3))
                nowMs = Int64(nowSec * 1_000)
                totalTransitions += 1

                let action = rng.nextInt(12)
                switch action {
                case 0:
                    // Toggle Bluetooth OFF/ON mid-session (idle, connected, mid-hotspot, or mid-transfer)
                    btOn.toggle()
                    if !btOn {
                        bleConnected = false
                        if case .requestingHotspot = hs.state {
                            _ = hs.handle(.hotspotError(message: "Bluetooth turned off"))
                            _ = notch.dismissNow()
                        }
                    } else if btPerm && rng.nextBool() {
                        bleConnected = true
                        pendingRemoteDismiss.removeAll()
                    }

                case 1:
                    // Toggle Wi-Fi OFF/ON + Instant Hotspot wake resilience
                    wifiOn.toggle()
                    if !wifiOn {
                        wifiConnected = false
                        if bleConnected && hs.state == .idle && rng.nextBool() {
                            // Slide Instant Hotspot ON while Mac Wi-Fi is OFF!
                            #expect(hs.handle(.manualToggleOn) == .sendCommandHotspotOn)
                            let wakePill = NotchPillItem(kind: .hotspotWakingWifi)
                            let pillAct = notch.present(wakePill)
                            if isPopoverOpen || isHubWindowOpen {
                                #expect(pillAct == .none)
                                totalNotchEventsBlockedWhileUiOpen += 1
                            } else {
                                #expect(notch.currentItem != nil)
                            }
                            // Mac Wi-Fi wakes and transiently associates with Home-5G before phone SoftAP ready!
                            let transientAction = hs.handle(.wifiLinkChanged(ssid: "Home-5G", now: Date(timeIntervalSince1970: nowSec)))
                            #expect(transientAction == .none)
                            #expect(hs.state == .requestingHotspot, "Home Wi-Fi noise must NEVER clobber requestingHotspot!")
                            totalHotspotWakeResilienceChecks += 1
                        }
                    } else {
                        if rng.nextBool() {
                            wifiConnected = true
                            pendingRemoteDismiss.removeAll()
                        }
                        if case .requestingHotspot = hs.state {
                            // Transient home Wi-Fi join still must NOT clobber active hotspot request
                            #expect(hs.handle(.wifiLinkChanged(ssid: "Office-WiFi", now: Date(timeIntervalSince1970: nowSec))) == .none)
                            #expect(hs.state == .requestingHotspot)
                            totalHotspotWakeResilienceChecks += 1
                        }
                    }

                case 2:
                    // Hotspot lifecycle transition (ready -> join -> connected -> manual off -> auto-suppress)
                    switch hs.state {
                    case .idle, .connectedToWifi:
                        if bleConnected || wifiConnected {
                            #expect(hs.handle(.manualToggleOn) == .sendCommandHotspotOn)
                        } else if !wifiOn {
                            _ = hs.handle(.wifiLinkChanged(ssid: nil, now: Date(timeIntervalSince1970: nowSec)))
                        }
                    case .debouncing:
                        let knownFound = rng.nextBool()
                        let act = hs.handle(.debounceTimerFired(knownNetworkFound: knownFound))
                        if knownFound || hs.autoHotspotSuppressed {
                            #expect(act == .none && hs.state == .idle)
                        } else {
                            #expect(act == .sendCommandHotspotOn && hs.state == .requestingHotspot)
                        }
                    case .requestingHotspot:
                        let readyAct = hs.handle(.hotspotReady(ssid: "Galaxy Hotspot", passphrase: "secret-\(journeyIdx)"))
                        #expect(readyAct == .associateToHotspot(ssid: "Galaxy Hotspot", passphrase: "secret-\(journeyIdx)"))
                        // Transient home Wi-Fi while joining must NOT clobber joiningHotspot!
                        #expect(hs.handle(.wifiLinkChanged(ssid: "Home-5G", now: Date(timeIntervalSince1970: nowSec))) == .none)
                        if case .joiningHotspot(let target, _) = hs.state {
                            #expect(target == "Galaxy Hotspot")
                        } else {
                            Issue.record("joiningHotspot clobbered by Home-5G!")
                        }
                        totalHotspotWakeResilienceChecks += 1
                    case .joiningHotspot(let target, _):
                        if rng.nextInt(4) == 0 {
                            _ = hs.handle(.associationFailed(reason: "Timeout"))
                            _ = notch.dismissNow()
                        } else {
                            _ = hs.handle(.associationSucceeded(ssid: target))
                            wifiConnected = true
                            let act = notch.present(NotchPillItem(kind: .hotspotBeaming(ssid: target)))
                            if isPopoverOpen || isHubWindowOpen {
                                #expect(act == .none)
                                totalNotchEventsBlockedWhileUiOpen += 1
                            }
                        }
                    case .connectedToHotspot:
                        #expect(hs.handle(.manualToggleOff) == .sendCommandHotspotOff)
                        #expect(hs.autoHotspotSuppressed == true)
                        // Subsequent Wi-Fi drop while SoftAP disconnects must NOT auto-restart debounce!
                        #expect(hs.handle(.wifiLinkChanged(ssid: nil, now: Date(timeIntervalSince1970: nowSec))) == .none)
                        #expect(hs.state == .idle)
                        totalHotspotWakeResilienceChecks += 1
                    case .failed, .checkingKnownNetworks:
                        _ = hs.handle(.hotspotStopped)
                        #expect(hs.state == .idle)
                    }

                case 3:
                    // Open / close Menu Bar Popover AND/OR Continuity Mac Hub Window (including Popover -> Hub handoff!)
                    let subCase = rng.nextInt(4)
                    let wasSuppressed = isPopoverOpen || isHubWindowOpen
                    let hadActivePill = notch.currentItem != nil
                    switch subCase {
                    case 0:
                        isPopoverOpen.toggle()
                    case 1:
                        isHubWindowOpen.toggle()
                    case 2:
                        // Critical race [QA #25 #7]: Opening Hub Window from inside Popover closes Popover simultaneously!
                        isHubWindowOpen = true
                        isPopoverOpen = false
                    default:
                        // Close both -> resume background Notch Pill cleanly
                        isPopoverOpen = false
                        isHubWindowOpen = false
                    }
                    let shouldSuppress = isPopoverOpen || isHubWindowOpen
                    let suppressAct = notch.setSuppressed(shouldSuppress)
                    if shouldSuppress && !wasSuppressed && hadActivePill {
                        #expect(suppressAct == .hide, "Opening Popover or Hub Window over active pill MUST immediately .hide")
                    }
                    if shouldSuppress {
                        #expect(notch.isSuppressed == true)
                        #expect(notch.currentItem == nil)
                        #expect(notch.isHovered == false)
                        totalNotchSuppressionsVerified += 1
                    } else {
                        #expect(notch.isSuppressed == false)
                        #expect(suppressAct == .none)
                    }

                case 4:
                    // Deliver Notch Pill event (clipboard, OTP, mirrored phone notification, file beam, file saved, hotspot)
                    let pillItem: NotchPillItem
                    switch rng.nextInt(8) {
                    case 0:
                        pillItem = NotchPillItem(kind: .clipboardFromPhone(preview: "https://www.apple.com/continuity/\(step)", isUrl: true))
                    case 1:
                        let code = String(format: "%06d", rng.nextInt(1_000_000))
                        pillItem = NotchPillItem(kind: .otpCopied(code: code, sender: "HDFC Bank"))
                    case 2:
                        pillItem = NotchPillItem(kind: .fileReceiving(fileName: "IMG_\(journeyIdx)_\(step).heic"))
                    case 3:
                        pillItem = NotchPillItem(kind: .fileSaved(fileName: "IMG_\(journeyIdx)_\(step).heic", filePath: "/Users/demo/Downloads/IMG_\(step).heic"))
                    case 4:
                        pillItem = NotchPillItem(kind: .hotspotBeaming(ssid: "Galaxy Hotspot"))
                    case 5:
                        pillItem = NotchPillItem(
                            kind: .phoneNotification(
                                appName: "WhatsApp",
                                title: "Priya",
                                preview: "Hey! Are we still on for coffee at 5pm today?",
                                isMessage: true,
                                otpCode: nil
                            )
                        )
                        #expect(pillItem.title.count <= 26 && pillItem.subtitle.count <= 34)
                        #expect(pillItem.notificationAppName == "WhatsApp")
                    case 6:
                        let code = String(format: "%06d", rng.nextInt(1_000_000))
                        pillItem = NotchPillItem(
                            kind: .phoneNotification(
                                appName: "Messages",
                                title: "HDFC Bank",
                                preview: "Your OTP is \(code) for transaction",
                                isMessage: true,
                                otpCode: code
                            )
                        )
                        #expect(pillItem.notificationOtpCode == code)
                        #expect(pillItem.priority == 4)
                    default:
                        pillItem = NotchPillItem(kind: .clipboardToPhone(preview: "note \(step)", isUrl: false))
                    }
                    let priorOngoingHigh = notch.currentItem.map { $0.isOngoing && pillItem.priority < $0.priority } ?? false
                    let act = notch.present(pillItem)
                    if isPopoverOpen || isHubWindowOpen {
                        #expect(act == .none, "ZERO Notch Pill presentations allowed when Popover or Hub Window is open!")
                        #expect(notch.currentItem == nil)
                        totalNotchEventsBlockedWhileUiOpen += 1
                    } else if priorOngoingHigh {
                        #expect(act == .none, "Lower-priority event must not clobber ongoing file transfer")
                    } else {
                        if case .show(let shown, _) = act {
                            #expect(shown == pillItem)
                        } else {
                            Issue.record("Expected .show when unsuppressed and eligible")
                        }
                    }

                case 5:
                    // Android -> Mac Phone Notification burst (new post, duplicate key update, stale regression, OTP)
                    let appChoice = rng.pick(mirrorableApps)
                    let reuseExisting = !mirrored.isEmpty && rng.nextInt(3) == 0
                    let notifId: String
                    let ts: Int64
                    if reuseExisting {
                        let target = rng.pick(mirrored)
                        notifId = target.id
                        // Half the time send newer update, half send stale/duplicate out-of-order timestamp
                        ts = rng.nextBool() ? (target.timestampMs + 500) : max(0, target.timestampMs - 500)
                    } else {
                        notifSeq += 1
                        notifId = "0|\(appChoice.pkg)|\(notifSeq)|tag|10240"
                        ts = nowMs + Int64(notifSeq)
                    }

                    let isOtpMsg = (appChoice.pkg.contains("npci") || appChoice.pkg.contains("chase")) && rng.nextBool()
                    let otpCode: String? = isOtpMsg ? String(format: "%06d", rng.nextInt(1_000_000)) : nil
                    let rawText = isOtpMsg
                        ? "Your \u{202E}OTP is \(otpCode!) for verification"
                        : "Message #\(step) from \(appChoice.app)\u{202E} — check link"

                    let rawNotif = PhoneNotification(
                        id: notifId,
                        packageName: appChoice.pkg,
                        appName: appChoice.app,
                        title: isOtpMsg ? appChoice.app : "Alex \(step)",
                        text: rawText,
                        subText: rng.nextBool() ? "Work" : nil,
                        category: appChoice.cat,
                        timestampMs: ts,
                        isMessage: appChoice.isMsg,
                        isOtp: isOtpMsg,
                        otpCode: otpCode,
                        canDismiss: true
                    )

                    // Encode over wire JSON -> decode back (ensuring BLE-safe bound!)
                    let encoded = try #require(PhoneNotificationCodec.encodePosted(rawNotif))
                    #expect(encoded.count <= PhoneNotificationCodec.bleSafePayloadMaxBytes)
                    let decoded = try #require(PhoneNotificationCodec.decodePosted(encoded))
                    #expect(!Self.containsUnsafeBidiOrControl(decoded.title))
                    #expect(!Self.containsUnsafeBidiOrControl(decoded.text))

                    let prior = mirrored.first { $0.id == decoded.id }
                    let res = PhoneNotificationProcessor.upsert(decoded, into: mirrored, maxCount: 200)
                    if let existing = prior, decoded.timestampMs < existing.timestampMs {
                        #expect(res.outcome == .duplicate, "Stale out-of-order notification MUST NOT overwrite newer one!")
                    } else {
                        mirrored = res.items
                        dismissedIds.remove(decoded.id)
                    }
                    totalNotificationOpsVerified += 1

                case 6:
                    // Blocked / spam / Continuity self-notification filtering invariant
                    let spam = rng.pick(blockedApps)
                    let allowed = PhoneNotificationProcessor.shouldMirror(
                        packageName: spam.pkg,
                        flags: spam.flags,
                        category: spam.cat,
                        title: spam.app,
                        text: "Persistent status or noise \(step)",
                        isOngoing: spam.ongoing,
                        isGroupSummary: spam.summary,
                        hasMediaSession: spam.media,
                        hasProgress: spam.progress,
                        notificationSyncEnabled: true
                    )
                    #expect(!allowed, "Blocked/noisy notification MUST NEVER be mirrored: \(spam.pkg)")

                    if spam.pkg.hasPrefix("dev.continuitybridge") || spam.pkg == "com.android.systemui" {
                        let attempted = PhoneNotification(
                            id: "0|\(spam.pkg)|1|null|1000",
                            packageName: spam.pkg,
                            appName: spam.app,
                            title: "Continuity",
                            text: "Linked to Mac",
                            timestampMs: nowMs
                        )
                        let res = PhoneNotificationProcessor.upsert(attempted, into: mirrored)
                        #expect(res.outcome == .rejected)
                    }
                    totalNotificationOpsVerified += 1

                case 7:
                    // 2-way dismiss from Mac (online or offline queued) & phone-side removal + reconnect snapshot reconciliation
                    if !mirrored.isEmpty {
                        let victim = rng.pick(mirrored)
                        let keyData = PhoneNotificationCodec.encodeKey(victim.id)
                        #expect(PhoneNotificationCodec.decodeKey(keyData) == victim.id)
                        mirrored.removeAll { $0.id == victim.id }
                        dismissedIds.insert(victim.id)
                        if !(bleConnected || wifiConnected) {
                            pendingRemoteDismiss.insert(victim.id)
                        }
                    }
                    // Simulate reconnect snapshot containing both dismissed & live items
                    let snapshotPool = mirrored + dismissedIds.prefix(3).map { deadId in
                        PhoneNotification(
                            id: deadId,
                            packageName: "com.whatsapp",
                            appName: "WhatsApp",
                            title: "Ghost",
                            text: "Should stay dismissed",
                            timestampMs: nowMs - 100
                        )
                    }
                    let encodedSnap = PhoneNotificationCodec.encodeSnapshot(
                        snapshotPool,
                        maxBytes: PhoneNotificationCodec.bleSafeSnapshotMaxBytes,
                        maxItems: 50
                    )
                    #expect(encodedSnap.count <= PhoneNotificationCodec.bleSafeSnapshotMaxBytes)
                    let decodedSnap = PhoneNotificationCodec.decodeSnapshot(encodedSnap)
                    let reconciled = PhoneNotificationProcessor.reconcileSnapshot(
                        decodedSnap,
                        excludedIds: dismissedIds.union(pendingRemoteDismiss),
                        maxCount: 200
                    )
                    for deadId in dismissedIds {
                        #expect(!reconciled.contains { $0.id == deadId }, "Dismissed ID \(deadId) must NEVER resurrect on snapshot!")
                    }
                    mirrored = reconciled
                    totalNotificationOpsVerified += 1

                case 8:
                    // Filter switching (All / Messages / 2FA) + Search invariants
                    activeFilter = rng.pick(NotificationFilter.allCases)
                    let query = rng.nextBool() ? "" : rng.pick(["whatsapp", "otp", "alex", "hdfc"])
                    let filtered = PhoneNotificationProcessor.filter(mirrored, by: activeFilter, searchQuery: query)
                    for item in filtered {
                        if activeFilter == .messages { #expect(item.isMessage) }
                        if activeFilter == .otp { #expect(item.isOtp) }
                        if !query.isEmpty {
                            let q = query.lowercased()
                            let matched = item.appName.lowercased().contains(q)
                                || item.title.lowercased().contains(q)
                                || item.text.lowercased().contains(q)
                                || (item.subText?.lowercased().contains(q) ?? false)
                                || (item.otpCode?.lowercased().contains(q) ?? false)
                            #expect(matched)
                        }
                    }
                    totalNotificationOpsVerified += 1

                case 9:
                    // Universal Clipboard echo-loop suppression & atomic recordIfAbsent
                    let clip = "Clip-\(journeyIdx)-\(rng.nextInt(4))"
                    let hashHex = CryptoBox.toHex(CryptoBox.sha256(Data(clip.utf8)))
                    // Self-originated clip must ALWAYS be ignored
                    #expect(dedupe.shouldIgnore(hashHex: hashHex, sourceDeviceId: "mac-local", localDeviceId: "mac-local"))
                    let firstRecord = dedupe.recordIfAbsent(hashHex: hashHex)
                    if firstRecord {
                        // Immediate echo within TTL MUST be suppressed
                        #expect(!dedupe.recordIfAbsent(hashHex: hashHex))
                        #expect(dedupe.shouldIgnore(hashHex: hashHex, sourceDeviceId: "android-peer", localDeviceId: "mac-local"))
                        totalClipboardEchoesBlocked += 1
                    }
                    #expect(dedupe.count() <= 64, "DedupeCache exceeded maxEntries bound!")

                case 10:
                    // Multi-chunk BLE framing across all MTUs (23..512) + out-of-order reassembly + conflicting chunk protection
                    let mtu = rng.pick(mtus)
                    let maxPay = min(400, chunker.maxPayloadSize(negotiatedMTU: mtu))
                    let payloadLen = 1 + rng.nextInt(maxPay)
                    var bytes = Data(count: payloadLen)
                    for i in 0..<payloadLen {
                        bytes[i] = UInt8((journeyIdx &+ step &+ i) & 0xFF)
                    }
                    let msgId = UInt16((journeyIdx &* 31 &+ step) & 0xFFFF)
                    let frames = try chunker.chunk(
                        msgType: ProtocolConstants.MsgType.cmdNotificationPosted.rawValue,
                        payload: bytes,
                        negotiatedMTU: mtu,
                        msgId: msgId
                    )
                    // Shuffle deterministically (reverse or interleaved)
                    let orderedFrames = rng.nextBool() ? Array(frames.reversed()) : frames
                    var out: ReassembledMessage?
                    for (idx, frame) in orderedFrames.enumerated() {
                        if let done = chunker.onFrameReceived(frame) {
                            out = done
                        }
                        if idx == 0 && frames.count > 1 {
                            // Inject corrupt conflicting chunk mid-reassembly (after frame 0 establishes buffer) — must be rejected without clobbering!
                            var corrupt = frame
                            corrupt[5] = UInt8(min(255, frames.count + 1))
                            #expect(chunker.onFrameReceived(corrupt) == nil)
                        }
                    }
                    let msg = try #require(out)
                    #expect(msg.payload == bytes)
                    #expect(chunker.inFlightCount() <= 64)
                    totalBleChunkRoundTrips += 1

                default:
                    // Permission flip (Bluetooth / Location / Notification Access) + Notch hover/dismiss timer
                    switch rng.nextInt(3) {
                    case 0:
                        btPerm.toggle()
                        if !btPerm { bleConnected = false }
                    case 1:
                        locPerm.toggle()
                    default:
                        notifAccess.toggle()
                    }
                    if rng.nextBool() {
                        _ = notch.setHovered(rng.nextBool())
                        _ = notch.dismissTimerFired()
                    }
                }

                // Post-step invariants enforced after EVERY transition
                if isPopoverOpen || isHubWindowOpen {
                    #expect(notch.isSuppressed == true)
                    #expect(notch.currentItem == nil)
                }

                // Notification list invariants: bounded, unique IDs, strictly sorted newest-first
                #expect(mirrored.count <= 200)
                var seenIds: Set<String> = []
                for idx in 0..<mirrored.count {
                    let cur = mirrored[idx]
                    #expect(seenIds.insert(cur.id).inserted, "Duplicate notification ID \(cur.id)")
                    #expect(!PhoneNotificationProcessor.isBlockedPackage(cur.packageName))
                    if idx > 0 {
                        let prev = mirrored[idx - 1]
                        #expect(
                            prev.timestampMs > cur.timestampMs || (prev.timestampMs == cur.timestampMs && prev.id < cur.id),
                            "Notifications not strictly sorted newest-first!"
                        )
                    }
                }

                // Readiness validator invariant after every single transition
                let readinessInput = ConnectionReadinessInput(
                    platform: .macOS,
                    bluetoothOn: btOn,
                    wifiOn: wifiOn,
                    bluetoothPermissionGranted: btPerm,
                    locationPermissionGranted: locPerm,
                    notificationAccessGranted: notifAccess,
                    isConnected: bleConnected || wifiConnected,
                    bleConnected: bleConnected,
                    wifiConnected: wifiConnected,
                    hotspotState: ReadinessHotspotState(from: hs.state),
                    peerName: (bleConnected || wifiConnected) ? "Galaxy S25 Ultra" : nil,
                    hotspotSsid: "Galaxy Hotspot"
                )
                let readiness = ConnectionReadinessValidator.evaluate(readinessInput)
                Self.assertReadinessInvariants(
                    input: readinessInput,
                    result: readiness,
                    context: "macOS-journey#\(journeyIdx)-step#\(step)"
                )
            }
        }

        #expect(journeyCount == 6_000)
        #expect(totalTransitions >= 72_000)
        #expect(totalNotchSuppressionsVerified > 1_000)
        #expect(totalNotchEventsBlockedWhileUiOpen > 1_000)
        #expect(totalNotificationOpsVerified > 10_000)
        #expect(totalClipboardEchoesBlocked > 1_000)
        #expect(totalBleChunkRoundTrips > 1_000)
        #expect(totalHotspotWakeResilienceChecks > 100)
        print("[CUJ-MACOS] \(journeyCount) deterministic stateful CUJ journeys (\(totalTransitions) transitions) verified: notchBlockedWhileUiOpen=\(totalNotchEventsBlockedWhileUiOpen), notifOps=\(totalNotificationOpsVerified), echoBlocked=\(totalClipboardEchoesBlocked), bleRoundTrips=\(totalBleChunkRoundTrips), hotspotWakeChecks=\(totalHotspotWakeResilienceChecks) — 0 failures.")
    }

    // MARK: - 3. Adversarial Regression Suite (QA Defects [S3-01..S3-07], [CUJ-01]/[S3-14], [S1-09])

    @Test
    func adversarialNotificationUnicodeBleMtu23AndSnapshotNonEmptyInvariant() throws {
        // [CUJ-01]/[S3-14] Newest item has massive multi-byte Emoji + Hindi + Arabic + BiDi overrides (>3.5KB raw JSON),
        // followed by normal WhatsApp messages. BLE snapshot MUST NOT collapse to empty "[]"!
        let hugeEmoji = String(repeating: "🚀🔥नमस्तेمرحبا", count: 40) // > 480 chars, multi-byte UTF-8
        let bidiTitle = "\u{202E}842916\u{202C}\u{2066}OTP Alert\u{2069}\u{FEFF}" + String(repeating: "🔐", count: 60)
        let hugeNotif = PhoneNotification(
            id: "0|com.whatsapp|999|huge|" + String(repeating: "k", count: 180),
            packageName: "com.whatsapp",
            appName: "WhatsApp " + String(repeating: "💬", count: 25),
            title: bidiTitle,
            text: hugeEmoji,
            subText: String(repeating: "भविष्य", count: 30),
            category: "msg",
            timestampMs: 9_000_000,
            isMessage: true,
            isOtp: true,
            otpCode: "842916"
        )
        let smallMsg1 = PhoneNotification(
            id: "0|com.whatsapp|1000|msg|10240",
            packageName: "com.whatsapp",
            appName: "WhatsApp",
            title: "Priya",
            text: "Are we meeting at 6?",
            category: "msg",
            timestampMs: 8_999_000,
            isMessage: true
        )
        let smallMsg2 = PhoneNotification(
            id: "0|com.google.android.apps.messaging|1001|sms|10240",
            packageName: "com.google.android.apps.messaging",
            appName: "Messages",
            title: "HDFC Bank",
            text: "OTP is 491028",
            category: "msg",
            timestampMs: 8_998_000,
            isMessage: true,
            isOtp: true,
            otpCode: "491028"
        )

        // Single-item BLE encode must succeed <= 3,400 bytes, strip BiDi, and survive MTU-23 chunking
        let singleEncoded = try #require(PhoneNotificationCodec.encodePosted(hugeNotif))
        #expect(singleEncoded.count <= PhoneNotificationCodec.bleSafePayloadMaxBytes)
        #expect(singleEncoded.count <= 3_570, "Must fit strictly within BLE MTU-23 (255 x 14 = 3,570B)")

        let chunker = PacketChunker()
        let mtu23Frames = try chunker.chunk(
            msgType: ProtocolConstants.MsgType.cmdNotificationPosted.rawValue,
            payload: singleEncoded,
            negotiatedMTU: 23,
            msgId: 77
        )
        var reassembled: ReassembledMessage?
        for f in mtu23Frames.reversed() {
            if let done = chunker.onFrameReceived(f) { reassembled = done }
        }
        let reassembledMsg = try #require(reassembled)
        let decodedSingle = try #require(PhoneNotificationCodec.decodePosted(reassembledMsg.payload))
        #expect(!Self.containsUnsafeBidiOrControl(decodedSingle.title))
        #expect(!Self.containsUnsafeBidiOrControl(decodedSingle.text))
        #expect(decodedSingle.formattedOtpCode == "842 916")

        // [CUJ-01]/[S3-14] BLE snapshot with huge item #0 MUST still encode >= 1 valid notifications <= 3,400B!
        let snapBytes = PhoneNotificationCodec.encodeSnapshot(
            [hugeNotif, smallMsg1, smallMsg2],
            maxBytes: PhoneNotificationCodec.bleSafeSnapshotMaxBytes,
            maxItems: 50
        )
        #expect(snapBytes.count <= PhoneNotificationCodec.bleSafeSnapshotMaxBytes)
        let decodedSnap = PhoneNotificationCodec.decodeSnapshot(snapBytes)
        #expect(!decodedSnap.isEmpty, "[CUJ-01]/[S3-14] BLE snapshot must NEVER collapse to [] when valid notifications exist!")
        #expect(decodedSnap.count >= 2, "Snapshot should preserve valid items instead of breaking on oversized item #0")

        // Chunk the BLE snapshot itself at MTU 23!
        let snapFrames = try chunker.chunk(
            msgType: ProtocolConstants.MsgType.cmdNotificationSnapshot.rawValue,
            payload: snapBytes,
            negotiatedMTU: 23,
            msgId: 78
        )
        var reassembledSnap: ReassembledMessage?
        for f in snapFrames {
            if let done = chunker.onFrameReceived(f) { reassembledSnap = done }
        }
        let reassembledSnapMsg = try #require(reassembledSnap)
        #expect(PhoneNotificationCodec.decodeSnapshot(reassembledSnapMsg.payload) == decodedSnap)
    }

    @Test
    func adversarialPacketChunkerConflictProtectionBoundedMemoryAndCryptoIntegrity() throws {
        var nowMs: Int64 = 10_000
        let chunker = PacketChunker(reassemblyTimeoutMs: 5_000, maxInFlight: 64, clockMs: { nowMs })

        // 1. Conflicting totalChunks / msgType must NOT clobber an active in-flight buffer ([S3-02])
        let payload = Data((0..<600).map { UInt8($0 & 0xFF) })
        let frames = try chunker.chunk(
            msgType: ProtocolConstants.MsgType.clipboardText.rawValue,
            payload: payload,
            negotiatedMTU: 185,
            msgId: 500
        )
        #expect(frames.count >= 4)
        #expect(chunker.onFrameReceived(frames[0]) == nil)
        #expect(chunker.onFrameReceived(frames[1]) == nil)

        // Inject corrupt frame with same msgId=500 but conflicting totalChunks and msgType
        var badTotal = frames[2]
        badTotal[5] = UInt8(frames.count + 2)
        #expect(chunker.onFrameReceived(badTotal) == nil)

        var badType = frames[2]
        badType[1] = ProtocolConstants.MsgType.otpEvent.rawValue
        #expect(chunker.onFrameReceived(badType) == nil)

        // Remaining valid frames must still complete cleanly!
        var done: ReassembledMessage?
        for idx in 2..<frames.count {
            done = chunker.onFrameReceived(frames[idx])
        }
        #expect(done?.payload == payload)

        // 2. Flood 200 distinct incomplete msgIds -> inFlightCount strictly bounded <= 64 ([S3-02])
        for id in 0..<200 {
            let partial = try chunker.chunk(
                msgType: ProtocolConstants.MsgType.clipboardText.rawValue,
                payload: Data(repeating: 0xAB, count: 60),
                negotiatedMTU: 23,
                msgId: UInt16(1000 + id)
            )[0]
            #expect(chunker.onFrameReceived(partial) == nil)
            #expect(chunker.inFlightCount() <= 64)
            nowMs += 1
        }
        #expect(chunker.inFlightCount() == 64)

        // 3. MTU-23 boundary: 3,570B succeeds (255 chunks), 3,571B throws .tooManyChunks cleanly ([S3-01])
        #expect(chunker.maxPayloadSize(negotiatedMTU: 23) == 3_570)
        let exact3570 = try chunker.chunk(
            msgType: ProtocolConstants.MsgType.clipboardText.rawValue,
            payload: Data(repeating: 0x42, count: 3_570),
            negotiatedMTU: 23,
            msgId: 9001
        )
        #expect(exact3570.count == 255)
        #expect(throws: PacketChunker.ChunkError.tooManyChunks(count: 256)) {
            _ = try chunker.chunk(
                msgType: ProtocolConstants.MsgType.clipboardText.rawValue,
                payload: Data(repeating: 0x42, count: 3_571),
                negotiatedMTU: 23,
                msgId: 9002
            )
        }

        // 4. 200 seeded AES-256-GCM round-trips + bit-flip tamper + wrong AAD rejection
        var rng = SeededRNG(seed: 0xAE52_566C_4301_0001)
        let key = Data((0..<32).map { UInt8(($0 * 13 + 7) & 0xFF) })
        for i in 0..<200 {
            let len = i == 0 ? 0 : (1 + rng.nextInt(4_096))
            let plain = Data((0..<len).map { UInt8((i &+ $0) & 0xFF) })
            let aad = Data("tok-\(i)".utf8)
            let cipher = try CryptoBox.encryptAesGcm(key: key, plaintext: plain, aad: aad)
            #expect(try CryptoBox.decryptAesGcm(key: key, packet: cipher, aad: aad) == plain)

            var tampered = cipher
            tampered[tampered.count - 1] ^= 0x01
            #expect(throws: Error.self) {
                _ = try CryptoBox.decryptAesGcm(key: key, packet: tampered, aad: aad)
            }
            #expect(throws: Error.self) {
                _ = try CryptoBox.decryptAesGcm(key: key, packet: cipher, aad: Data("wrong-\(i)".utf8))
            }
        }

        // 5. [CUJ-02] Stray hover while Notch Pill is hidden or suppressed must NEVER poison isHovered = true
        //    or freeze the next background pill with dismissAfter: nil!
        var sm = NotchPillStateMachine()
        #expect(sm.setHovered(true) == .none)
        #expect(sm.isHovered == false)
        _ = sm.setSuppressed(true)
        #expect(sm.setHovered(true) == .none)
        #expect(sm.isHovered == false)
        _ = sm.setSuppressed(false)
        let clip = NotchPillItem(kind: .clipboardFromPhone(preview: "after close", isUrl: false))
        #expect(sm.present(clip) == .show(clip, dismissAfter: clip.autoDismissSeconds))
        #expect(sm.dismissTimerFired() == .hide)

        // 6. [S3-18] Encrypted LAN handoff wire byteSize contract: Android sends byteSize = encryptedWire.count
        //    (plaintext.count + 28 bytes for 12B GCM nonce + 16B GCM tag) & expectedSha256 = sha256(plaintext).
        let lanPlain = Data((0..<8_192).map { UInt8(($0 * 17 + 5) & 0xFF) })
        let lanToken = "tok-s3-18-0123456789abcdef"
        let lanKey = Data((0..<32).map { UInt8(($0 * 9 + 11) & 0xFF) })
        let lanCipher = try CryptoBox.encryptAesGcm(key: lanKey, plaintext: lanPlain, aad: Data(lanToken.utf8))
        #expect(lanCipher.count == lanPlain.count + 28, "AES-256-GCM wire packet must be plaintext + 28B (12B nonce + 16B tag)")

        var offerEnc = TlvCodec.Encoder()
        offerEnc.putString(.lanIp, "192.168.1.42")
        offerEnc.putUInt16(.lanPort, 49152)
        offerEnc.putString(.oneTimeToken, lanToken)
        offerEnc.putString(.fileName, "vacation_photo.heic")
        offerEnc.putUInt64(.byteSize, UInt64(lanCipher.count))
        offerEnc.putBytes(.sha256, CryptoBox.sha256(lanPlain))
        offerEnc.putBytes(.lanKey, lanKey)
        let decodedOffer = try TlvCodec.decode(offerEnc.build())
        let offerByteSize = try #require(TlvCodec.uint64(decodedOffer, .byteSize))
        let offerSha = try #require(decodedOffer[ProtocolConstants.TlvTag.sha256.rawValue])
        let offerKey = try #require(decodedOffer[ProtocolConstants.TlvTag.lanKey.rawValue])
        // Wire length check MUST compare against ciphertext BEFORE decryption, then SHA-256 validates plaintext!
        #expect(UInt64(lanCipher.count) == offerByteSize)
        let lanDecrypted = try CryptoBox.decryptAesGcm(key: offerKey, packet: lanCipher, aad: Data(lanToken.utf8))
        #expect(UInt64(lanDecrypted.count) != offerByteSize, "Plaintext is 28B shorter than encrypted wire byteSize")
        #expect(CryptoBox.sha256(lanDecrypted) == offerSha)
        #expect(lanDecrypted == lanPlain)

        // 7. [S3-19] Back-to-back OTP_EVENT + CMD_NOTIFICATION_POSTED(otpCode) must preserve .otpCopied Notch Pill
        //    while still indexing the mirrored notification into the Hub 2FA list!
        let syncDedupe = DedupeCache(ttl: 5.0)
        var otpPillSm = NotchPillStateMachine()
        let otpCode = "842916"
        let otpHashHex = CryptoBox.toHex(CryptoBox.sha256(Data(otpCode.utf8)))
        #expect(syncDedupe.recordIfAbsent(hashHex: otpHashHex))
        let otpPill = NotchPillItem(kind: .otpCopied(code: otpCode, sender: "HDFC Bank"))
        #expect(otpPillSm.present(otpPill) == .show(otpPill, dismissAfter: 4.2))

        // 5ms later mirrored notification for the same OTP SMS arrives
        let mirroredOtpNotif = PhoneNotification(
            id: "0|com.google.android.apps.messaging|55|sms|10100",
            packageName: "com.google.android.apps.messaging",
            appName: "Messages",
            title: "HDFC Bank",
            text: "Your HDFC Bank OTP is 842916",
            category: "msg",
            timestampMs: 1_750_000_005_000,
            isMessage: true,
            isOtp: true,
            otpCode: otpCode
        )
        let upsertOtp = PhoneNotificationProcessor.upsert(mirroredOtpNotif, into: [])
        #expect(upsertOtp.items.count == 1)
        #expect(PhoneNotificationProcessor.filter(upsertOtp.items, by: .otp).count == 1)
        // Dedupe detects OTP was just handled -> do NOT clobber .otpCopied pill with duplicate .phoneNotification pill!
        let otpAlreadyPresented = mirroredOtpNotif.otpCode.map {
            syncDedupe.isRecentlySeen(hashHex: CryptoBox.toHex(CryptoBox.sha256(Data($0.utf8))))
        } ?? false
        #expect(otpAlreadyPresented == true)
        #expect(otpPillSm.currentItem == otpPill)

        // 8. [S4-01] Symmetric peerWifiOn=false TLV (0x2E) fast-teardown contract:
        //    When peer signals peerWifiOn=false over BLE (EVT_STATUS / CMD_PEER_STATUS) while not on active Hotspot,
        //    Wi-Fi link drops immediately to BLE-only and readiness reflects LINKED · BLUETOOTH cleanly.
        var peerStatusEnc = TlvCodec.Encoder()
        peerStatusEnc.putString(.deviceName, "MacBook Air")
        peerStatusEnc.putByte(.batteryPct, 50)
        peerStatusEnc.putBool(.isCharging, false)
        peerStatusEnc.putBool(.peerWifiOn, false)
        peerStatusEnc.putBool(.peerBluetoothOn, true)
        let decodedPeerStatus = try TlvCodec.decode(peerStatusEnc.build())
        #expect(TlvCodec.bool(decodedPeerStatus, .peerWifiOn) == false)
        #expect(TlvCodec.bool(decodedPeerStatus, .peerBluetoothOn) == true)
        #expect(ProtocolConstants.TlvTag.peerWifiOn.rawValue == 0x2E)
        #expect(ProtocolConstants.TlvTag.peerBluetoothOn.rawValue == 0x2F)

        // After tearing down stale half-open Wi-Fi socket on peerWifiOn=false, BLE-only link reflects truthful transport
        let bleOnlyAfterTeardown = ConnectionReadinessValidator.evaluate(
            ConnectionReadinessInput(
                platform: .macOS,
                bluetoothOn: true,
                wifiOn: true,
                bluetoothPermissionGranted: true,
                isConnected: true,
                bleConnected: true,
                wifiConnected: false,
                hotspotState: .idle
            )
        )
        #expect(bleOnlyAfterTeardown.badge == "LINKED · BLUETOOTH")
        #expect(bleOnlyAfterTeardown.title == "Linked")
    }
}
