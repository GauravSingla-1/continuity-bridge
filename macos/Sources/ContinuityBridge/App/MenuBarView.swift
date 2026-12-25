import AppKit
import ContinuityBridgeCore
@preconcurrency import CoreBluetooth
import SwiftUI

/// Apple Industrial Design Studio smoked-rose glass pocket transceiver for the macOS menu bar.
/// - Unified `Continuity` brand identity with canonical woven interlocking-rings mark (`ContinuityBrandMark`).
/// - Fixed, steady Control Center popover geometry (`308 × 258pt`) with horizontal in-place sliding pages
///   (`home`, `settings`, `activity`) using `smooth` spring physics (0.39 / 0.81) and reduced-motion crossfade fallback.
/// - Driven by `ConnectionReadinessValidator` so Bluetooth/Wi-Fi/Permission alerts are 100% truthful (never "Waiting" when radios are off).
/// - Clean 2-button top bar (Open Continuity Hub + in-place Settings) so `Galaxy S25 Ultra · 82%` never truncates.
/// - Zero stacked drawers, zero height jumps, zero squishing, and zero `@State` macros (strict CLT SwiftUI parity).
public struct MenuBarView: View {
    @ObservedObject var coordinator: BridgeCoordinator
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    private static let popoverWidth: CGFloat = 308
    private static let popoverHeight: CGFloat = 258

    public init(coordinator: BridgeCoordinator) {
        self.coordinator = coordinator
    }

    // MARK: - Unified Smoked Rose Palette Tokens (#6 & #21 Specs)

    private var roseAccent: Color { Color(red: 0.941, green: 0.471, blue: 0.553) }      // #F0788D
    private var mintAccent: Color { Color(red: 0.204, green: 0.863, blue: 0.541) }      // #34DC8A
    private var cyanAccent: Color { Color(red: 0.353, green: 0.784, blue: 0.980) }      // #5AC8FA
    private var amberAccent: Color { Color(red: 1.000, green: 0.624, blue: 0.263) }     // #FF9F43
    private var waitingAccent: Color { Color(red: 0.784, green: 0.718, blue: 0.737) }   // #C8B7BC
    private var plateColor: Color { Color(red: 0.129, green: 0.094, blue: 0.114) }      // #21181D
    private var rimTint: Color { Color(red: 1.000, green: 0.949, blue: 0.961) }         // #FFF2F5
    private var ceramicTop: Color { Color(red: 0.969, green: 0.949, blue: 0.933) }      // #F7F2EE
    private var ceramicBottom: Color { Color(red: 0.855, green: 0.820, blue: 0.792) }   // #DAD1CA
    private var inkPrimary: Color { Color(red: 0.980, green: 0.949, blue: 0.941) }      // #FAF2F0
    private var inkSecondary: Color { Color(red: 0.784, green: 0.718, blue: 0.737) }    // #C8B7BC
    private var inkTertiary: Color { Color(red: 0.588, green: 0.514, blue: 0.541) }     // #96838A

    // MARK: - Motion Tokens (motion-recipes.md)

    private var snappySpring: Animation {
        reduceMotion ? .easeInOut(duration: 0.16) : .spring(response: 0.28, dampingFraction: 0.72)
    }

    private var smoothSpring: Animation {
        reduceMotion ? .easeInOut(duration: 0.16) : .spring(response: 0.39, dampingFraction: 0.81)
    }

    private var playfulSpring: Animation {
        reduceMotion ? .easeInOut(duration: 0.16) : .spring(response: 0.31, dampingFraction: 0.45)
    }

    private var heavySpring: Animation {
        reduceMotion ? .easeInOut(duration: 0.16) : .spring(response: 0.70, dampingFraction: 0.82)
    }

    // MARK: - Derived Visual State

    private var readiness: ConnectionReadiness {
        coordinator.readiness
    }

    private var hotspotActive: Bool {
        coordinator.isHotspotActive
    }

    private var hotspotBusy: Bool {
        switch coordinator.hotspotState {
        case .requestingHotspot, .joiningHotspot, .debouncing: return true
        default: return false
        }
    }

    /// Live blend factor (`0` = warm smoked-rose glass, `1` = lush signal mint) reacting WHILE dragging.
    private var liveBeamFactor: Double {
        if coordinator.isDraggingHotspot {
            return Double(min(max(coordinator.hotspotDragProgress, 0), 1))
        }
        if hotspotActive { return 1.0 }
        if hotspotBusy { return 0.54 }
        return 0.0
    }

    private var accentColor: Color {
        if readiness.isBlocked && !coordinator.isConnected {
            return amberAccent
        }
        let t = liveBeamFactor
        if t > 0.01 {
            let baseR = coordinator.isConnected ? 0.941 : 0.784
            let baseG = coordinator.isConnected ? 0.471 : 0.718
            let baseB = coordinator.isConnected ? 0.553 : 0.737
            return Color(
                red: baseR + (0.204 - baseR) * t,
                green: baseG + (0.863 - baseG) * t,
                blue: baseB + (0.541 - baseB) * t
            )
        }
        return coordinator.isConnected ? roseAccent : waitingAccent
    }

    private var topCanvasColor: Color {
        if readiness.isBlocked && !coordinator.isConnected {
            return Color(red: 0.125, green: 0.090, blue: 0.068) // Subtle warm amber-obsidian tint
        }
        // Standby #140F13 | Linked #23151C | Beaming #102219
        let baseR = coordinator.isConnected ? 0.137 : 0.078
        let baseG = coordinator.isConnected ? 0.082 : 0.059
        let baseB = coordinator.isConnected ? 0.110 : 0.075
        let beamR = 0.063
        let beamG = 0.133
        let beamB = 0.098
        let t = liveBeamFactor
        return Color(
            red: baseR + (beamR - baseR) * t,
            green: baseG + (beamG - baseG) * t,
            blue: baseB + (beamB - baseB) * t
        )
    }

    private var bottomCanvasColor: Color {
        // Standby #0C090C | Linked #140F13 | Beaming #0C1410
        let baseR = coordinator.isConnected ? 0.078 : 0.047
        let baseG = coordinator.isConnected ? 0.059 : 0.035
        let baseB = coordinator.isConnected ? 0.075 : 0.047
        let beamR = 0.047
        let beamG = 0.078
        let beamB = 0.063
        let t = liveBeamFactor
        return Color(
            red: baseR + (beamR - baseR) * t,
            green: baseG + (beamG - baseG) * t,
            blue: baseB + (beamB - baseB) * t
        )
    }

    private var heroWord: String {
        if !coordinator.isConnected && coordinator.isBluetoothWarming && !readiness.isBlocked {
            return "Starting"
        }
        return readiness.title
    }

    private var heroSubtitle: String {
        if !coordinator.isConnected && coordinator.isBluetoothWarming && !readiness.isBlocked {
            return "Preparing Bluetooth…"
        }
        return readiness.subtitle
    }

    private var latestNonSystemActivity: BridgeActivity? {
        coordinator.activities.first { $0.kind != .system }
    }

    private var latestMirroredNotification: PhoneNotification? {
        coordinator.notificationStore.notifications.first
    }

    private func batterySymbolName(for pct: Int) -> String {
        if coordinator.isCharging { return "battery.100.bolt" }
        switch pct {
        case 88...100: return "battery.100"
        case 63..<88: return "battery.75"
        case 38..<63: return "battery.50"
        case 13..<38: return "battery.25"
        default: return "battery.0"
        }
    }

    private var hasBottomHomeAccessory: Bool {
        readiness.warning != nil
            || coordinator.activeTransferFileName != nil
            || latestNonSystemActivity != nil
            || latestMirroredNotification != nil
    }

    private var homeTransition: AnyTransition {
        if reduceMotion { return .opacity }
        return .asymmetric(
            insertion: .move(edge: .leading).combined(with: .opacity),
            removal: .move(edge: .leading).combined(with: .opacity)
        )
    }

    private var detailTransition: AnyTransition {
        if reduceMotion { return .opacity }
        return .asymmetric(
            insertion: .move(edge: .trailing).combined(with: .opacity),
            removal: .move(edge: .trailing).combined(with: .opacity)
        )
    }

    // MARK: - Body

    public var body: some View {
        ZStack(alignment: .top) {
            // Adaptive Smoked Rose-Obsidian glass canvas
            LinearGradient(
                colors: [topCanvasColor, bottomCanvasColor],
                startPoint: .top,
                endPoint: .bottom
            )
            .animation(
                coordinator.isDraggingHotspot ? nil : .easeInOut(duration: 0.65),
                value: topCanvasColor
            )

            // Consistent single top-center studio specular light
            RadialGradient(
                colors: [
                    accentColor.opacity(0.13 + liveBeamFactor * 0.14),
                    accentColor.opacity(0.03 + liveBeamFactor * 0.04),
                    Color.clear
                ],
                center: UnitPoint(x: 0.5, y: 0.12),
                startRadius: 6,
                endRadius: 185
            )
            .allowsHitTesting(false)

            // Signature warm smoked-rose glass inner bezel rim (#FFF2F5 @ 16%)
            RoundedRectangle(cornerRadius: 12, style: .continuous)
                .strokeBorder(
                    LinearGradient(
                        colors: [
                            rimTint.opacity(0.16),
                            accentColor.opacity(0.10 + liveBeamFactor * 0.14),
                            rimTint.opacity(0.04)
                        ],
                        startPoint: .top,
                        endPoint: .bottom
                    ),
                    lineWidth: 0.8
                )
                .allowsHitTesting(false)

            // Apple Control Center in-place horizontal page container
            ZStack {
                switch coordinator.activePage {
                case .home:
                    homePage
                        .transition(homeTransition)
                case .settings:
                    settingsPage
                        .transition(detailTransition)
                case .activity:
                    activityPage
                        .transition(detailTransition)
                }
            }
            .frame(width: Self.popoverWidth, height: Self.popoverHeight)
            .clipped()
            .animation(smoothSpring, value: coordinator.activePage)

            // Non-overlapping top-anchored transient toast (never covers bottom controls `[S2-05]`)
            if let toast = coordinator.toastMessage {
                toastPill(message: toast, isError: coordinator.toastIsError)
                    .padding(.top, 9)
                    .padding(.horizontal, 14)
                    .allowsHitTesting(false)
                    .transition(
                        reduceMotion
                            ? .opacity
                            : .move(edge: .top).combined(with: .scale(scale: 0.92)).combined(with: .opacity)
                    )
            }
        }
        .frame(width: Self.popoverWidth, height: Self.popoverHeight)
        .background(
            PopoverWindowVisibilityObserver { isOpen in
                coordinator.setPopoverOpen(isOpen)
            }
            .frame(width: 0, height: 0)
            .allowsHitTesting(false)
        )
        .animation(playfulSpring, value: coordinator.toastMessage)
        .onChange(of: coordinator.rewardPulseToken) { _, _ in
            triggerRewardWave()
        }
        .onAppear {
            coordinator.setPopoverOpen(true)
        }
        .onDisappear {
            coordinator.setPopoverOpen(false)
        }
    }

    // MARK: - Page 1: Home (Ultra-Minimal Transceiver)

    private var homePage: some View {
        VStack(spacing: 0) {
            whisperTopBar
                .padding(.horizontal, 16)
                .padding(.top, 13)

            Spacer(minLength: hasBottomHomeAccessory ? 6 : 14)

            if readiness.isBlocked && !coordinator.isConnected {
                blockedReadinessSection
                    .padding(.horizontal, 16)

                Spacer(minLength: 14)

                blockedReadinessCtaButton
                    .padding(.horizontal, 16)

                Spacer(minLength: 18)
            } else {
                heroSection
                    .padding(.horizontal, 16)

                Spacer(minLength: hasBottomHomeAccessory ? 10 : 14)

                if coordinator.isConnected {
                    ceramicSlideLatch
                        .padding(.horizontal, 16)
                } else {
                    standbyReconnectButton
                        .padding(.horizontal, 16)
                }

                if let warning = readiness.warning {
                    compactReadinessWarningPill(warning)
                        .padding(.horizontal, 16)
                        .padding(.top, 12)
                        .transition(reduceMotion ? .opacity : .move(edge: .bottom).combined(with: .opacity))
                } else if let fileName = coordinator.activeTransferFileName {
                    liveFileTransferPill(
                        fileName: fileName,
                        completed: coordinator.activeTransferCompleted,
                        savedURL: coordinator.activeTransferSavedURL
                    )
                    .padding(.horizontal, 16)
                    .padding(.top, 12)
                    .transition(reduceMotion ? .opacity : .move(edge: .bottom).combined(with: .opacity))
                } else if let latestNotif = latestMirroredNotification, coordinator.unreadNotificationCount > 0 {
                    whisperNotificationRow(latestNotif)
                        .padding(.horizontal, 16)
                        .padding(.top, 12)
                        .transition(.opacity)
                } else if let latest = latestNonSystemActivity {
                    whisperLatestActivityRow(latest)
                        .padding(.horizontal, 16)
                        .padding(.top, 12)
                        .transition(.opacity)
                } else {
                    Spacer(minLength: 18)
                }

                Spacer(minLength: 14)
            }
        }
    }

    // MARK: - Blocked Radio / Permission Hero (`#21`, `[S1-06]`)

    private var blockedReadinessSection: some View {
        ZStack {
            Ellipse()
                .fill(
                    RadialGradient(
                        colors: [amberAccent.opacity(0.16), Color.clear],
                        center: .center,
                        startRadius: 2,
                        endRadius: 86
                    )
                )
                .frame(width: 196, height: 68)
                .allowsHitTesting(false)

            VStack(spacing: 6) {
                Text(readiness.badge)
                    .font(.system(size: 9.5, weight: .bold, design: .monospaced))
                    .tracking(0.9)
                    .foregroundStyle(amberAccent)
                    .padding(.horizontal, 8)
                    .padding(.vertical, 3)
                    .background(
                        Capsule()
                            .fill(amberAccent.opacity(0.14))
                            .overlay(Capsule().stroke(amberAccent.opacity(0.32), lineWidth: 0.65))
                    )

                Text(readiness.title)
                    .font(.system(size: 20.5, weight: .bold, design: .rounded))
                    .tracking(-0.4)
                    .foregroundStyle(inkPrimary)
                    .lineLimit(1)
                    .minimumScaleFactor(0.88)

                Text(readiness.subtitle)
                    .font(.system(size: 11.5, weight: .medium))
                    .foregroundStyle(inkSecondary)
                    .lineLimit(1)
                    .truncationMode(.tail)
            }
            .padding(.vertical, 6)
        }
        .frame(maxWidth: .infinity)
    }

    private var blockedReadinessCtaButton: some View {
        Button {
            NSHapticFeedbackManager.defaultPerformer.perform(.levelChange, performanceTime: .now)
            coordinator.handleReadinessAction(readiness.action)
        } label: {
            HStack(spacing: 7) {
                Image(systemName: readinessActionSymbol(readiness.action))
                    .font(.system(size: 12, weight: .bold))
                Text(readiness.ctaLabel.isEmpty ? "Open Settings" : readiness.ctaLabel)
                    .font(.system(size: 13, weight: .bold, design: .rounded))
            }
            .foregroundStyle(Color.black.opacity(0.90))
            .frame(maxWidth: .infinity)
            .frame(height: 44)
            .background(
                RoundedRectangle(cornerRadius: 14, style: .continuous)
                    .fill(
                        LinearGradient(
                            colors: [
                                Color(red: 1.0, green: 0.68, blue: 0.34),
                                amberAccent
                            ],
                            startPoint: .top,
                            endPoint: .bottom
                        )
                    )
                    .overlay(
                        RoundedRectangle(cornerRadius: 14, style: .continuous)
                            .stroke(Color.white.opacity(0.32), lineWidth: 0.8)
                    )
            )
            .shadow(color: amberAccent.opacity(0.26), radius: 10, y: 4)
        }
        .buttonStyle(.plain)
        .accessibilityLabel("\(readiness.title). \(readiness.ctaLabel)")
    }

    private var standbyReconnectButton: some View {
        Button {
            NSHapticFeedbackManager.defaultPerformer.perform(.alignment, performanceTime: .now)
            coordinator.rescanNow()
        } label: {
            HStack(spacing: 7) {
                Image(systemName: "arrow.clockwise")
                    .font(.system(size: 11.5, weight: .semibold))
                Text("Reconnect")
                    .font(.system(size: 12.5, weight: .semibold, design: .rounded))
            }
            .foregroundStyle(coordinator.isHoveringRefresh ? inkPrimary : inkSecondary)
            .frame(maxWidth: .infinity)
            .frame(height: 44)
            .background(
                RoundedRectangle(cornerRadius: 14, style: .continuous)
                    .fill(plateColor.opacity(coordinator.isHoveringRefresh ? 0.96 : 0.74))
                    .overlay(
                        RoundedRectangle(cornerRadius: 14, style: .continuous)
                            .stroke(rimTint.opacity(coordinator.isHoveringRefresh ? 0.22 : 0.12), lineWidth: 0.75)
                    )
            )
        }
        .buttonStyle(.plain)
        .onHover { coordinator.isHoveringRefresh = $0 }
        .accessibilityLabel("Reconnect to phone")
    }

    // MARK: - Page 2: In-Place Settings (Apple Control Center Style)

    private var settingsPage: some View {
        let compactRows = !coordinator.locationAuthorized
        let rowPaddingV: CGFloat = compactRows ? 7.5 : 10.5

        return VStack(spacing: 0) {
            pageHeaderBar(title: "Settings") {
                if coordinator.isConnected {
                    Text(coordinator.transportLabel)
                        .font(.system(size: 10, weight: .semibold, design: .rounded))
                        .foregroundStyle(accentColor.opacity(0.95))
                        .padding(.horizontal, 7)
                        .padding(.vertical, 3)
                        .background(
                            Capsule()
                                .fill(accentColor.opacity(0.14))
                                .overlay(
                                    Capsule()
                                        .stroke(accentColor.opacity(0.28), lineWidth: 0.6)
                                )
                        )
                }
            }
            .padding(.horizontal, 14)
            .padding(.top, 12)
            .padding(.bottom, 10)

            // Crafted smoked-rose glass settings plate (#21181D)
            VStack(spacing: 0) {
                settingsToggleRow(
                    icon: "doc.on.clipboard",
                    title: "Universal Clipboard",
                    verticalPadding: rowPaddingV,
                    isOn: Binding(
                        get: { coordinator.clipboardSyncEnabled },
                        set: { coordinator.setClipboardSync($0) }
                    )
                )

                glassRowDivider

                settingsToggleRow(
                    icon: "personalhotspot",
                    title: "Auto-Join Hotspot",
                    verticalPadding: rowPaddingV,
                    isOn: Binding(
                        get: { coordinator.autoHotspotEnabled },
                        set: { coordinator.setAutoHotspotEnabled($0) }
                    )
                )

                glassRowDivider

                settingsToggleRow(
                    icon: "power.circle",
                    title: "Open at Login",
                    verticalPadding: rowPaddingV,
                    isOn: Binding(
                        get: { coordinator.launchAtLogin },
                        set: { coordinator.toggleLaunchAtLogin($0) }
                    )
                )

                if !coordinator.locationAuthorized {
                    glassRowDivider
                    HStack(spacing: 9) {
                        Image(systemName: "location.fill")
                            .font(.system(size: 11.5, weight: .semibold))
                            .foregroundStyle(amberAccent)
                            .frame(width: 18)
                        Text("Wi-Fi SSID Access")
                            .font(.system(size: 12, weight: .medium))
                            .foregroundStyle(inkPrimary.opacity(0.92))
                        Spacer()
                        Button("Allow") {
                            NSHapticFeedbackManager.defaultPerformer.perform(.alignment, performanceTime: .now)
                            coordinator.requestLocationOrOpenSettings()
                        }
                        .buttonStyle(.plain)
                        .font(.system(size: 10.5, weight: .bold))
                        .foregroundStyle(Color.black.opacity(0.88))
                        .padding(.horizontal, 10)
                        .padding(.vertical, 4)
                        .background(amberAccent, in: Capsule())
                        .accessibilityLabel("Allow Wi-Fi SSID location access")
                    }
                    .padding(.horizontal, 12)
                    .padding(.vertical, rowPaddingV - 0.5)
                }
            }
            .background(
                RoundedRectangle(cornerRadius: 14, style: .continuous)
                    .fill(plateColor.opacity(0.76))
                    .overlay(
                        RoundedRectangle(cornerRadius: 14, style: .continuous)
                            .stroke(
                                LinearGradient(
                                    colors: [rimTint.opacity(0.16), rimTint.opacity(0.05)],
                                    startPoint: .top,
                                    endPoint: .bottom
                                ),
                                lineWidth: 0.75
                            )
                    )
            )
            .padding(.horizontal, 14)

            Spacer(minLength: 10)

            // Bottom machined glass utility pills
            HStack(spacing: 8) {
                Button {
                    NSHapticFeedbackManager.defaultPerformer.perform(.alignment, performanceTime: .now)
                    coordinator.rescanNow()
                } label: {
                    HStack(spacing: 5) {
                        Image(systemName: "arrow.clockwise")
                            .font(.system(size: 10.5, weight: .semibold))
                        Text("Reconnect")
                            .font(.system(size: 11.5, weight: .semibold))
                    }
                    .foregroundStyle(coordinator.isHoveringReconnect ? inkPrimary : inkSecondary)
                    .frame(maxWidth: .infinity)
                    .frame(height: 33)
                    .background(
                        RoundedRectangle(cornerRadius: 10, style: .continuous)
                            .fill(plateColor.opacity(coordinator.isHoveringReconnect ? 0.95 : 0.72))
                            .overlay(
                                RoundedRectangle(cornerRadius: 10, style: .continuous)
                                    .stroke(rimTint.opacity(coordinator.isHoveringReconnect ? 0.22 : 0.11), lineWidth: 0.7)
                            )
                    )
                }
                .buttonStyle(.plain)
                .onHover { coordinator.isHoveringReconnect = $0 }
                .accessibilityLabel("Reconnect to phone")

                Button {
                    NSHapticFeedbackManager.defaultPerformer.perform(.alignment, performanceTime: .now)
                    NSApplication.shared.terminate(nil)
                } label: {
                    HStack(spacing: 5) {
                        Image(systemName: "power")
                            .font(.system(size: 10.5, weight: .semibold))
                        Text("Quit Continuity")
                            .font(.system(size: 11.5, weight: .semibold))
                            .lineLimit(1)
                    }
                    .foregroundStyle(
                        coordinator.isHoveringQuit
                            ? Color(red: 1.0, green: 0.62, blue: 0.68)
                            : inkSecondary.opacity(0.88)
                    )
                    .frame(maxWidth: .infinity)
                    .frame(height: 33)
                    .background(
                        RoundedRectangle(cornerRadius: 10, style: .continuous)
                            .fill(
                                coordinator.isHoveringQuit
                                    ? roseAccent.opacity(0.18)
                                    : plateColor.opacity(0.60)
                            )
                            .overlay(
                                RoundedRectangle(cornerRadius: 10, style: .continuous)
                                    .stroke(
                                        coordinator.isHoveringQuit
                                            ? roseAccent.opacity(0.38)
                                            : rimTint.opacity(0.10),
                                        lineWidth: 0.7
                                    )
                            )
                    )
                }
                .buttonStyle(.plain)
                .onHover { coordinator.isHoveringQuit = $0 }
                .accessibilityLabel("Quit Continuity")
            }
            .padding(.horizontal, 14)
            .padding(.bottom, 14)
        }
    }

    // MARK: - Page 3: In-Place Activity Feed (Apple Control Center Style)

    private var activityPage: some View {
        VStack(spacing: 0) {
            pageHeaderBar(title: "Activity") {
                if !coordinator.activities.isEmpty {
                    Button("Clear") {
                        NSHapticFeedbackManager.defaultPerformer.perform(.alignment, performanceTime: .now)
                        withAnimation(snappySpring) {
                            coordinator.clearActivities()
                        }
                    }
                    .buttonStyle(.plain)
                    .font(.system(size: 11, weight: .semibold))
                    .foregroundStyle(coordinator.isHoveringClear ? inkPrimary : inkSecondary)
                    .padding(.horizontal, 8)
                    .padding(.vertical, 4)
                    .background(
                        Capsule()
                            .fill(plateColor.opacity(coordinator.isHoveringClear ? 0.95 : 0.70))
                            .overlay(Capsule().stroke(rimTint.opacity(0.12), lineWidth: 0.6))
                    )
                    .onHover { coordinator.isHoveringClear = $0 }
                    .accessibilityLabel("Clear recent activity")
                }
            }
            .padding(.horizontal, 14)
            .padding(.top, 12)
            .padding(.bottom, 8)

            if coordinator.activities.isEmpty {
                VStack(spacing: 10) {
                    ZStack {
                        Circle()
                            .fill(plateColor.opacity(0.85))
                            .frame(width: 44, height: 44)
                            .overlay(
                                Circle()
                                    .stroke(accentColor.opacity(0.28), lineWidth: 0.85)
                            )
                        ContinuityBrandMark(
                            leftColor: ceramicTop,
                            rightColor: accentColor,
                            connected: coordinator.isConnected,
                            pulsing: false
                        )
                        .frame(width: 24, height: 15)
                    }

                    Text("All quiet for now")
                        .font(.system(size: 13, weight: .semibold, design: .rounded))
                        .foregroundStyle(inkPrimary)

                    Text("Copy text or beam a file from your phone — it lands here.")
                        .font(.system(size: 11, weight: .regular))
                        .foregroundStyle(inkSecondary)
                        .multilineTextAlignment(.center)
                        .lineLimit(2)
                        .padding(.horizontal, 28)
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .padding(.bottom, 16)
            } else {
                ScrollView(.vertical, showsIndicators: false) {
                    VStack(spacing: 6) {
                        ForEach(coordinator.activities) { item in
                            activityFeedRow(item)
                        }
                    }
                    .padding(.horizontal, 14)
                    .padding(.top, 2)
                    .padding(.bottom, 14)
                }
            }
        }
    }

    private func activityFeedRow(_ item: BridgeActivity) -> some View {
        let rowAccent = activityTint(item.kind)
        let isHovered = coordinator.hoveredActivityId == item.id

        return HStack(spacing: 9) {
            ZStack {
                Circle()
                    .fill(rowAccent.opacity(0.16))
                    .frame(width: 26, height: 26)
                Image(systemName: activitySymbol(item.kind))
                    .font(.system(size: 11, weight: .semibold))
                    .foregroundStyle(rowAccent)
            }

            VStack(alignment: .leading, spacing: 1.5) {
                Text(item.title)
                    .font(.system(size: 11.5, weight: .semibold))
                    .foregroundStyle(inkPrimary)
                    .lineLimit(1)
                Text(item.subtitle)
                    .font(.system(size: 10.5, weight: .regular))
                    .foregroundStyle(inkSecondary)
                    .lineLimit(1)
                    .truncationMode(.tail)
            }

            Spacer(minLength: 4)

            if let fileURL = item.fileURL {
                Button("Show") {
                    NSHapticFeedbackManager.defaultPerformer.perform(.alignment, performanceTime: .now)
                    coordinator.revealFile(fileURL)
                }
                .buttonStyle(.plain)
                .font(.system(size: 10, weight: .bold))
                .foregroundStyle(Color.black.opacity(0.88))
                .padding(.horizontal, 8)
                .padding(.vertical, 3.5)
                .background(rowAccent, in: Capsule())
            } else if let copyText = item.copyableText {
                Button("Copy") {
                    NSHapticFeedbackManager.defaultPerformer.perform(.alignment, performanceTime: .now)
                    coordinator.copyToPasteboard(copyText)
                }
                .buttonStyle(.plain)
                .font(.system(size: 10, weight: .bold))
                .foregroundStyle(rowAccent)
                .padding(.horizontal, 8)
                .padding(.vertical, 3.5)
                .background(
                    Capsule()
                        .fill(rowAccent.opacity(0.15))
                        .overlay(Capsule().stroke(rowAccent.opacity(0.32), lineWidth: 0.6))
                )
            } else {
                Text(relativeTimeString(item.timestamp))
                    .font(.system(size: 9.5, weight: .medium, design: .rounded).monospacedDigit())
                    .foregroundStyle(inkTertiary)
            }
        }
        .padding(.horizontal, 10)
        .padding(.vertical, 7.5)
        .background(
            RoundedRectangle(cornerRadius: 11, style: .continuous)
                .fill(plateColor.opacity(isHovered ? 0.92 : 0.68))
                .overlay(
                    RoundedRectangle(cornerRadius: 11, style: .continuous)
                        .stroke(rimTint.opacity(isHovered ? 0.18 : 0.10), lineWidth: 0.65)
                )
        )
        .onHover { hovering in
            coordinator.hoveredActivityId = hovering ? item.id : (coordinator.hoveredActivityId == item.id ? nil : coordinator.hoveredActivityId)
        }
    }

    // MARK: - Shared In-Place Page Navigation Bar

    private func pageHeaderBar<Trailing: View>(
        title: String,
        @ViewBuilder trailing: () -> Trailing
    ) -> some View {
        ZStack {
            Text(title)
                .font(.system(size: 12.5, weight: .semibold, design: .rounded))
                .foregroundStyle(inkPrimary)

            HStack(spacing: 0) {
                Button {
                    NSHapticFeedbackManager.defaultPerformer.perform(.alignment, performanceTime: .now)
                    withAnimation(smoothSpring) {
                        coordinator.navigateBack()
                    }
                } label: {
                    HStack(spacing: 3.5) {
                        Image(systemName: "chevron.left")
                            .font(.system(size: 10.5, weight: .bold))
                        Text("Back")
                            .font(.system(size: 11.5, weight: .semibold))
                    }
                    .foregroundStyle(coordinator.isHoveringBack ? inkPrimary : accentColor)
                    .padding(.horizontal, 8)
                    .padding(.vertical, 5)
                    .background(
                        Capsule()
                            .fill(
                                coordinator.isHoveringBack
                                    ? plateColor.opacity(0.95)
                                    : accentColor.opacity(0.14)
                            )
                            .overlay(
                                Capsule()
                                    .stroke(accentColor.opacity(0.22), lineWidth: 0.6)
                            )
                    )
                }
                .buttonStyle(.plain)
                .keyboardShortcut(.cancelAction)
                .onHover { coordinator.isHoveringBack = $0 }
                .accessibilityLabel("Back to home")

                Spacer(minLength: 8)

                trailing()
            }
        }
        .frame(height: 26)
    }

    private var glassRowDivider: some View {
        Rectangle()
            .fill(rimTint.opacity(0.08))
            .frame(height: 0.6)
            .padding(.leading, 38)
    }

    // MARK: - 1. Quiet Top Bar (Home — Strictly 2 Right Buttons per #21 Spec)

    private var whisperTopBar: some View {
        HStack(spacing: 5.5) {
            ContinuityBrandMark(
                leftColor: ceramicTop,
                rightColor: accentColor,
                connected: coordinator.isConnected,
                pulsing: !reduceMotion && (hotspotActive || hotspotBusy || (!coordinator.isConnected && !readiness.isBlocked))
            )
            .frame(width: 22, height: 14)

            Text(coordinator.isConnected ? coordinator.peerName : "Continuity")
                .font(.system(size: 11.5, weight: .semibold))
                .foregroundStyle(inkPrimary)
                .lineLimit(1)
                .layoutPriority(1)

            if coordinator.isConnected, let pct = coordinator.batteryPct {
                Text("·")
                    .font(.system(size: 10.5, weight: .bold))
                    .foregroundStyle(inkTertiary)

                HStack(spacing: 2.5) {
                    Image(systemName: batterySymbolName(for: pct))
                        .font(.system(size: 10, weight: .medium))
                        .foregroundStyle(
                            pct > 20
                                ? inkSecondary
                                : Color(red: 1.0, green: 0.42, blue: 0.44)
                        )
                    Text("\(pct)%")
                        .font(.system(size: 10.5, weight: .semibold, design: .rounded).monospacedDigit())
                        .foregroundStyle(inkSecondary)
                        .contentTransition(.numericText(value: Double(pct)))
                }
                .fixedSize()
            }

            Spacer(minLength: 4)

            // Button 1: Open Continuity Mac Hub Window (Notifications / Clipboard / Transfers)
            whisperIconButton(
                symbol: coordinator.unreadNotificationCount > 0 ? "bell.badge" : "bell",
                badgeDot: coordinator.unreadNotificationCount > 0,
                badgeColor: roseAccent,
                hovered: coordinator.isHoveringHub,
                help: coordinator.unreadNotificationCount > 0
                    ? "Open Continuity (\(coordinator.unreadNotificationCount) unread)"
                    : "Open Continuity Window"
            ) {
                coordinator.openContinuityHub(tab: .notifications)
            }
            .onHover { coordinator.isHoveringHub = $0 }

            // Button 2: In-Place Control Center Settings Page
            whisperIconButton(
                symbol: "slider.horizontal.3",
                badgeDot: !coordinator.locationAuthorized,
                badgeColor: amberAccent,
                hovered: coordinator.isHoveringSettings,
                help: "Settings"
            ) {
                withAnimation(smoothSpring) {
                    coordinator.navigate(to: .settings)
                }
            }
            .onHover { coordinator.isHoveringSettings = $0 }
        }
        .frame(height: 26)
    }

    private func whisperIconButton(
        symbol: String,
        badgeDot: Bool,
        badgeColor: Color,
        hovered: Bool,
        help: String,
        action: @escaping () -> Void
    ) -> some View {
        Button {
            NSHapticFeedbackManager.defaultPerformer.perform(.alignment, performanceTime: .now)
            action()
        } label: {
            ZStack(alignment: .topTrailing) {
                Image(systemName: symbol)
                    .font(.system(size: 11, weight: .semibold))
                    .foregroundStyle(hovered ? inkPrimary : inkSecondary)
                    .frame(width: 26, height: 26)
                    .background(
                        Circle()
                            .fill(plateColor.opacity(hovered ? 0.96 : 0.72))
                            .overlay(
                                Circle()
                                    .stroke(rimTint.opacity(hovered ? 0.22 : 0.12), lineWidth: 0.65)
                            )
                    )
                if badgeDot {
                    Circle()
                        .fill(badgeColor)
                        .frame(width: 5.5, height: 5.5)
                        .offset(x: -1.5, y: 1.5)
                }
            }
            .scaleEffect(hovered && !reduceMotion ? 1.04 : 1.0)
            .animation(snappySpring, value: hovered)
        }
        .buttonStyle(.plain)
        .help(help)
        .accessibilityLabel(help)
    }

    // MARK: - 2. Open Hero Section (Zero Boxy Borders)

    private var heroSection: some View {
        ZStack {
            // Subtle ambient RF waves when Beaming / Connecting (soft atmospheric bloom when Linked)
            if !reduceMotion && (hotspotActive || hotspotBusy) {
                AmbientRfWaveField(color: accentColor, speed: hotspotBusy ? 1.45 : 2.6)
                    .frame(height: 76)
                    .allowsHitTesting(false)
            } else if coordinator.isConnected {
                Ellipse()
                    .fill(
                        RadialGradient(
                            colors: [accentColor.opacity(0.14), Color.clear],
                            center: .center,
                            startRadius: 2,
                            endRadius: 82
                        )
                    )
                    .frame(width: 176, height: 64)
                    .allowsHitTesting(false)
            }

            // Reward pulse shockwave ring centered behind the hero word
            if !reduceMotion && coordinator.rewardRingOpacity > 0.005 {
                Circle()
                    .stroke(accentColor.opacity(coordinator.rewardRingOpacity), lineWidth: 1.8)
                    .frame(width: 72, height: 72)
                    .scaleEffect(coordinator.rewardRingScale)
                    .allowsHitTesting(false)
            }

            VStack(spacing: 4) {
                Text(heroWord)
                    .font(.system(size: 36, weight: .bold, design: .rounded))
                    .tracking(-0.9)
                    .foregroundStyle(
                        LinearGradient(
                            colors: [
                                inkPrimary,
                                hotspotActive
                                    ? Color(red: 0.82, green: 0.98, blue: 0.90)
                                    : Color(red: 0.94, green: 0.86, blue: 0.89)
                            ],
                            startPoint: .top,
                            endPoint: .bottom
                        )
                    )
                    .shadow(color: accentColor.opacity(hotspotActive ? 0.28 : 0.12), radius: 14, y: 2)
                    .contentTransition(.interpolate)
                    .animation(smoothSpring, value: heroWord)

                HStack(spacing: 5) {
                    if hotspotActive {
                        Circle()
                            .fill(mintAccent)
                            .frame(width: 5, height: 5)
                    }
                    Text(heroSubtitle)
                        .font(.system(size: 11.5, weight: .medium))
                        .foregroundStyle(
                            hotspotActive
                                ? mintAccent.opacity(0.96)
                                : inkSecondary
                        )
                        .lineLimit(1)
                        .truncationMode(.tail)
                }
                .animation(.easeInOut(duration: 0.2), value: heroSubtitle)
            }
            .padding(.vertical, 6)
        }
        .frame(maxWidth: .infinity)
    }

    // MARK: - 3. Tactile Machined Ceramic Slide-to-Beam Latch (`[S2-04]` Safe)

    private var ceramicSlideLatch: some View {
        let trackWidth: CGFloat = 276
        let trackHeight: CGFloat = 48
        let thumbWidth: CGFloat = 58
        let inset: CGFloat = 4
        let maxTravel = trackWidth - thumbWidth - inset * 2
        let clamped = min(max(coordinator.hotspotDragProgress, 0), 1)
        let idleCueOpacity = max(0.0, 1.0 - Double(clamped) * 2.5)
        let activeCueOpacity = max(0.0, (Double(clamped) - 0.55) / 0.35)

        return ZStack(alignment: .leading) {
            // Recessed anodized obsidian channel with top inner shadow
            RoundedRectangle(cornerRadius: 16, style: .continuous)
                .fill(
                    LinearGradient(
                        colors: [Color.black.opacity(0.56), plateColor.opacity(0.55)],
                        startPoint: .top,
                        endPoint: .bottom
                    )
                )
                .overlay(
                    RoundedRectangle(cornerRadius: 16, style: .continuous)
                        .stroke(
                            LinearGradient(
                                colors: [Color.black.opacity(0.45), rimTint.opacity(0.14)],
                                startPoint: .top,
                                endPoint: .bottom
                            ),
                            lineWidth: 0.85
                        )
                )

            // Precision calibrated micro-detent dots along channel floor
            VStack {
                Spacer()
                HStack(spacing: 0) {
                    ForEach(1..<8, id: \.self) { idx in
                        let frac = CGFloat(idx) / 8.0
                        Spacer()
                        Circle()
                            .fill(
                                frac <= clamped
                                    ? Color.black.opacity(0.32)
                                    : rimTint.opacity(0.18)
                            )
                            .frame(width: 2.3, height: 2.3)
                    }
                    Spacer()
                }
                .padding(.bottom, 5)
            }
            .allowsHitTesting(false)

            // Live luminous trail fill
            if clamped > 0.02 {
                RoundedRectangle(cornerRadius: 15, style: .continuous)
                    .fill(
                        LinearGradient(
                            colors: [
                                accentColor.opacity(0.72 + Double(clamped) * 0.16),
                                accentColor.opacity(0.96)
                            ],
                            startPoint: .leading,
                            endPoint: .trailing
                        )
                    )
                    .frame(width: min(trackWidth, thumbWidth + inset * 2 + maxTravel * clamped))
            }

            // Sweeping animated conic glow border while connecting / waking Wi-Fi
            if hotspotBusy && !reduceMotion {
                SweepingGlowBorder(cornerRadius: 16, accent: accentColor)
                    .allowsHitTesting(false)
            }

            // Dynamic channel cue copy (never collides with sliding thumb)
            HStack {
                if hotspotBusy {
                    Text(coordinator.wifiPowerOn ? "STARTING…" : "WAKING WI-FI…")
                        .font(.system(size: 10, weight: .bold, design: .monospaced))
                        .tracking(0.85)
                        .foregroundStyle(Color.black.opacity(0.80))
                        .padding(.leading, 16)
                    Spacer()
                } else if hotspotActive {
                    Text(coordinator.isDraggingHotspot && clamped < 0.45 ? "" : "SLIDE OFF")
                        .font(.system(size: 10, weight: .bold, design: .monospaced))
                        .tracking(0.85)
                        .foregroundStyle(Color.black.opacity(0.80 * activeCueOpacity))
                        .padding(.leading, 16)
                    Spacer()
                    if coordinator.isDraggingHotspot && clamped < 0.45 {
                        Text("RELEASE TO STOP")
                            .font(.system(size: 9.5, weight: .bold, design: .monospaced))
                            .tracking(0.8)
                            .foregroundStyle(inkPrimary.opacity(0.82))
                            .padding(.trailing, 15)
                    }
                } else {
                    if coordinator.isDraggingHotspot && clamped > 0.55 {
                        Text("RELEASE TO BEAM")
                            .font(.system(size: 9.5, weight: .bold, design: .monospaced))
                            .tracking(0.8)
                            .foregroundStyle(Color.black.opacity(0.80 * activeCueOpacity))
                            .padding(.leading, 15)
                        Spacer()
                    } else {
                        Spacer()
                        Text("SLIDE TO BEAM →")
                            .font(.system(size: 10, weight: .semibold, design: .monospaced))
                            .tracking(0.85)
                            .foregroundStyle(inkSecondary.opacity(idleCueOpacity))
                            .padding(.trailing, 16)
                    }
                }
            }
            .allowsHitTesting(false)

            // Machined 3D ribbed ceramic thumb (#F7F2EE → #DAD1CA)
            HStack(spacing: 3.5) {
                ForEach(0..<3, id: \.self) { _ in
                    HStack(spacing: 0.5) {
                        RoundedRectangle(cornerRadius: 0.9)
                            .fill(Color.black.opacity(0.28))
                            .frame(width: 1.7, height: 15.5)
                        RoundedRectangle(cornerRadius: 0.5)
                            .fill(Color.white.opacity(0.60))
                            .frame(width: 0.7, height: 15.5)
                    }
                }
            }
            .frame(width: thumbWidth, height: trackHeight - inset * 2)
            .background(
                RoundedRectangle(cornerRadius: 12, style: .continuous)
                    .fill(
                        LinearGradient(
                            colors: [ceramicTop, ceramicBottom],
                            startPoint: .top,
                            endPoint: .bottom
                        )
                    )
                    .overlay(
                        RoundedRectangle(cornerRadius: 12, style: .continuous)
                            .stroke(
                                LinearGradient(
                                    colors: [Color.white.opacity(0.92), Color.black.opacity(0.10)],
                                    startPoint: .top,
                                    endPoint: .bottom
                                ),
                                lineWidth: 0.8
                            )
                    )
            )
            .shadow(
                color: Color.black.opacity(coordinator.isDraggingHotspot ? 0.50 : 0.34),
                radius: coordinator.isDraggingHotspot ? 9 : 4.5,
                y: coordinator.isDraggingHotspot ? 3 : 2
            )
            .scaleEffect(
                coordinator.isDraggingHotspot && !reduceMotion
                    ? 0.96
                    : (coordinator.isHoveringLatch && !hotspotBusy && !reduceMotion ? 1.015 : 1.0)
            )
            .offset(x: inset + maxTravel * clamped)
            .gesture(
                DragGesture(minimumDistance: 3)
                    .onChanged { value in
                        guard !hotspotBusy else { return }
                        if !coordinator.isDraggingHotspot {
                            coordinator.isDraggingHotspot = true
                            coordinator.lastDragDetent = Int((coordinator.hotspotDragProgress * 4).rounded())
                            NSHapticFeedbackManager.defaultPerformer.perform(.alignment, performanceTime: .now)
                        }
                        let base: CGFloat = hotspotActive ? maxTravel : 0
                        let next = min(max((base + value.translation.width) / maxTravel, 0), 1)
                        let detent = Int((next * 4).rounded())
                        if detent != coordinator.lastDragDetent {
                            coordinator.lastDragDetent = detent
                            NSHapticFeedbackManager.defaultPerformer.perform(.alignment, performanceTime: .now)
                        }
                        coordinator.hotspotDragProgress = next
                    }
                    .onEnded { value in
                        coordinator.isDraggingHotspot = false
                        // Guard against cancelling a starting hotspot on accidental drag release (`[S2-04]`).
                        guard !hotspotBusy else { return }
                        let base: CGFloat = hotspotActive ? maxTravel : 0
                        let projected = min(max((base + value.predictedEndTranslation.width) / maxTravel, 0), 1)
                        let wantOn = projected >= 0.5
                        NSHapticFeedbackManager.defaultPerformer.perform(.levelChange, performanceTime: .now)
                        withAnimation(heavySpring) {
                            if !coordinator.isConnected {
                                coordinator.hotspotDragProgress = 0
                                if wantOn { coordinator.toggleHotspot() }
                            } else if wantOn != hotspotActive {
                                coordinator.hotspotDragProgress = wantOn ? 1 : 0
                                coordinator.toggleHotspot()
                            } else {
                                coordinator.hotspotDragProgress = hotspotActive ? 1 : 0
                            }
                        }
                    }
            )
        }
        .frame(width: trackWidth, height: trackHeight)
        .contentShape(Rectangle())
        .onHover { coordinator.isHoveringLatch = $0 }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(
            hotspotActive
                ? "Instant Hotspot active. Click or slide left to turn off."
                : (hotspotBusy ? "Starting Instant Hotspot." : "Instant Hotspot off. Click or slide right to beam.")
        )
        .accessibilityAddTraits(.isButton)
        .onTapGesture {
            guard !hotspotBusy else { return }
            NSHapticFeedbackManager.defaultPerformer.perform(.levelChange, performanceTime: .now)
            withAnimation(smoothSpring) {
                coordinator.toggleHotspot()
            }
        }
    }

    // MARK: - 4. Connected Degraded Radio Warning Pill (e.g. BLE-only while Wi-Fi is off)

    private func compactReadinessWarningPill(_ warning: ReadinessWarning) -> some View {
        HStack(spacing: 8) {
            Image(systemName: readinessActionSymbol(warning.action))
                .font(.system(size: 12, weight: .semibold))
                .foregroundStyle(amberAccent)

            VStack(alignment: .leading, spacing: 1) {
                Text(warning.title)
                    .font(.system(size: 11, weight: .semibold))
                    .foregroundStyle(inkPrimary)
                    .lineLimit(1)
                Text(warning.subtitle)
                    .font(.system(size: 9.5, weight: .medium))
                    .foregroundStyle(inkSecondary)
                    .lineLimit(1)
                    .truncationMode(.tail)
            }

            Spacer(minLength: 4)

            Button(warning.ctaLabel) {
                NSHapticFeedbackManager.defaultPerformer.perform(.alignment, performanceTime: .now)
                coordinator.handleReadinessAction(warning.action)
            }
            .buttonStyle(.plain)
            .font(.system(size: 10, weight: .bold))
            .foregroundStyle(Color.black.opacity(0.90))
            .padding(.horizontal, 9)
            .padding(.vertical, 4)
            .background(amberAccent, in: Capsule())
        }
        .padding(.horizontal, 11)
        .padding(.vertical, 7)
        .background(
            RoundedRectangle(cornerRadius: 12, style: .continuous)
                .fill(amberAccent.opacity(0.13))
                .overlay(
                    RoundedRectangle(cornerRadius: 12, style: .continuous)
                        .stroke(amberAccent.opacity(0.36), lineWidth: 0.75)
                )
        )
    }

    // MARK: - 5. Dynamic Live File Beam Pill (Only When Transferring)

    private func liveFileTransferPill(fileName: String, completed: Bool, savedURL: URL?) -> some View {
        let pillAccent = completed ? mintAccent : cyanAccent

        return HStack(spacing: 10) {
            ZStack {
                Circle()
                    .fill(pillAccent.opacity(0.18))
                    .frame(width: 26, height: 26)
                Image(systemName: completed ? "checkmark" : "arrow.down.circle.fill")
                    .font(.system(size: 12, weight: .bold))
                    .foregroundStyle(pillAccent)
            }

            VStack(alignment: .leading, spacing: 1.5) {
                Text(fileName)
                    .font(.system(size: 11.5, weight: .semibold))
                    .foregroundStyle(inkPrimary)
                    .lineLimit(1)
                Text(completed ? "Saved to Downloads" : "Beaming from phone…")
                    .font(.system(size: 10, weight: .medium))
                    .foregroundStyle(completed ? mintAccent : inkSecondary)
            }

            Spacer(minLength: 4)

            if completed, let savedURL {
                Button("Show") {
                    NSHapticFeedbackManager.defaultPerformer.perform(.alignment, performanceTime: .now)
                    coordinator.revealFile(savedURL)
                }
                .buttonStyle(.plain)
                .font(.system(size: 10, weight: .bold))
                .foregroundStyle(Color.black.opacity(0.88))
                .padding(.horizontal, 9)
                .padding(.vertical, 4)
                .background(mintAccent, in: Capsule())
            } else if !completed && !reduceMotion {
                BeamStreamChevrons(color: cyanAccent)
            }
        }
        .padding(.horizontal, 11)
        .padding(.vertical, 8)
        .background(
            RoundedRectangle(cornerRadius: 13, style: .continuous)
                .fill(plateColor.opacity(0.76))
        )
        .overlay(
            Group {
                if !completed && !reduceMotion {
                    SweepingGlowBorder(cornerRadius: 13, accent: cyanAccent)
                } else {
                    RoundedRectangle(cornerRadius: 13, style: .continuous)
                        .stroke(pillAccent.opacity(completed ? 0.55 : 0.18), lineWidth: 0.9)
                }
            }
        )
    }

    // MARK: - 6. Whisper Unread Notification Row (1-Click Open Hub)

    private func whisperNotificationRow(_ notif: PhoneNotification) -> some View {
        let rowAccent: Color = {
            switch notif.kind {
            case .otp: return amberAccent
            case .message: return mintAccent
            case .general: return roseAccent
            }
        }()

        return HStack(spacing: 8) {
            Image(systemName: notif.isOtp ? "key.fill" : (notif.isMessage ? "message.fill" : "bell.badge.fill"))
                .font(.system(size: 10.5, weight: .semibold))
                .foregroundStyle(rowAccent)
                .frame(width: 16)

            Text("\(notif.title.isEmpty ? notif.appName : notif.title): \(notif.text)")
                .font(.system(size: 11, weight: .medium))
                .foregroundStyle(inkPrimary.opacity(0.90))
                .lineLimit(1)
                .truncationMode(.tail)

            Spacer(minLength: 4)

            Button("Open") {
                NSHapticFeedbackManager.defaultPerformer.perform(.alignment, performanceTime: .now)
                coordinator.openContinuityHub(tab: .notifications)
            }
            .buttonStyle(.plain)
            .font(.system(size: 10, weight: .bold))
            .foregroundStyle(rowAccent)
            .padding(.horizontal, 7)
            .padding(.vertical, 3)
            .background(rowAccent.opacity(0.15), in: Capsule())
        }
        .padding(.horizontal, 11)
        .padding(.vertical, 7.5)
        .background(
            RoundedRectangle(cornerRadius: 11, style: .continuous)
                .fill(plateColor.opacity(0.72))
                .overlay(
                    RoundedRectangle(cornerRadius: 11, style: .continuous)
                        .stroke(rimTint.opacity(0.11), lineWidth: 0.65)
                )
        )
        .contentShape(Rectangle())
        .onTapGesture {
            NSHapticFeedbackManager.defaultPerformer.perform(.alignment, performanceTime: .now)
            coordinator.openContinuityHub(tab: .notifications)
        }
    }

    // MARK: - 7. Whisper Latest Clip / Activity Row (Single Line, Only When Present)

    private func whisperLatestActivityRow(_ item: BridgeActivity) -> some View {
        let rowAccent = activityTint(item.kind)
        let whisperLabel: String = {
            if item.kind == .clipboard && !item.subtitle.isEmpty {
                return item.subtitle
            }
            return item.title
        }()

        return HStack(spacing: 8) {
            Image(systemName: activitySymbol(item.kind))
                .font(.system(size: 10.5, weight: .semibold))
                .foregroundStyle(rowAccent)
                .frame(width: 16)

            Text(whisperLabel)
                .font(.system(size: 11, weight: .medium))
                .foregroundStyle(inkPrimary.opacity(0.88))
                .lineLimit(1)
                .truncationMode(.tail)

            Spacer(minLength: 4)

            if let fileURL = item.fileURL {
                Button("Show") {
                    NSHapticFeedbackManager.defaultPerformer.perform(.alignment, performanceTime: .now)
                    coordinator.revealFile(fileURL)
                }
                .buttonStyle(.plain)
                .font(.system(size: 10, weight: .bold))
                .foregroundStyle(rowAccent)
                .padding(.horizontal, 7)
                .padding(.vertical, 3)
                .background(rowAccent.opacity(0.15), in: Capsule())
            } else if let copyText = item.copyableText {
                Button("Copy") {
                    NSHapticFeedbackManager.defaultPerformer.perform(.alignment, performanceTime: .now)
                    coordinator.copyToPasteboard(copyText)
                }
                .buttonStyle(.plain)
                .font(.system(size: 10, weight: .bold))
                .foregroundStyle(rowAccent)
                .padding(.horizontal, 7)
                .padding(.vertical, 3)
                .background(rowAccent.opacity(0.15), in: Capsule())
            }
        }
        .padding(.horizontal, 11)
        .padding(.vertical, 7.5)
        .background(
            RoundedRectangle(cornerRadius: 11, style: .continuous)
                .fill(plateColor.opacity(0.72))
                .overlay(
                    RoundedRectangle(cornerRadius: 11, style: .continuous)
                        .stroke(rimTint.opacity(0.11), lineWidth: 0.65)
                )
        )
        .contentShape(Rectangle())
        .onTapGesture {
            NSHapticFeedbackManager.defaultPerformer.perform(.alignment, performanceTime: .now)
            withAnimation(smoothSpring) {
                coordinator.navigate(to: .activity)
            }
        }
    }

    // MARK: - 8. Crafted Settings Toggle Row

    private func settingsToggleRow(
        icon: String,
        title: String,
        verticalPadding: CGFloat,
        isOn: Binding<Bool>
    ) -> some View {
        Button {
            NSHapticFeedbackManager.defaultPerformer.perform(.alignment, performanceTime: .now)
            withAnimation(snappySpring) {
                isOn.wrappedValue.toggle()
            }
        } label: {
            HStack(spacing: 9) {
                Image(systemName: icon)
                    .font(.system(size: 11.5, weight: .semibold))
                    .foregroundStyle(isOn.wrappedValue ? accentColor : inkTertiary)
                    .frame(width: 18)

                Text(title)
                    .font(.system(size: 12, weight: .medium))
                    .foregroundStyle(inkPrimary.opacity(0.94))

                Spacer()

                ZStack(alignment: isOn.wrappedValue ? .trailing : .leading) {
                    Capsule()
                        .fill(isOn.wrappedValue ? accentColor : rimTint.opacity(0.16))
                        .frame(width: 32, height: 18)
                        .overlay(
                            Capsule()
                                .stroke(rimTint.opacity(isOn.wrappedValue ? 0.28 : 0.12), lineWidth: 0.6)
                        )
                    Circle()
                        .fill(ceramicTop)
                        .frame(width: 14, height: 14)
                        .shadow(color: Color.black.opacity(0.30), radius: 2, y: 1)
                        .padding(2)
                }
            }
            .padding(.horizontal, 12)
            .padding(.vertical, verticalPadding)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel("\(title), \(isOn.wrappedValue ? "on" : "off")")
    }

    // MARK: - 9. Floating Reward Toast Pill (Top-Anchored, Non-Interactive)

    private func toastPill(message: String, isError: Bool) -> some View {
        let iconColor = isError ? amberAccent : accentColor

        return HStack(spacing: 6) {
            Image(systemName: isError ? "exclamationmark.circle.fill" : "checkmark.circle.fill")
                .font(.system(size: 11, weight: .semibold))
                .foregroundStyle(iconColor)
            Text(message)
                .font(.system(size: 10.5, weight: .semibold))
                .foregroundStyle(inkPrimary)
                .lineLimit(1)
        }
        .padding(.horizontal, 11)
        .padding(.vertical, 5.5)
        .background(
            Capsule()
                .fill(Color(red: 0.08, green: 0.06, blue: 0.075).opacity(0.97))
                .overlay(
                    Capsule()
                        .stroke(iconColor.opacity(0.45), lineWidth: 0.85)
                )
        )
        .shadow(color: Color.black.opacity(0.55), radius: 12, y: 5)
    }

    // MARK: - Helpers

    private func triggerRewardWave() {
        guard !reduceMotion else { return }
        coordinator.rewardRingScale = 0.45
        coordinator.rewardRingOpacity = 0.68
        withAnimation(.easeOut(duration: 0.72)) {
            coordinator.rewardRingScale = 2.40
            coordinator.rewardRingOpacity = 0.0
        }
    }

    private func readinessActionSymbol(_ action: ReadinessAction) -> String {
        switch action {
        case .enableWifi: return "wifi"
        case .enableBluetooth, .openAppSettings: return "bolt.horizontal.circle.fill"
        case .openConnectivitySettings: return "antenna.radiowaves.left.and.right"
        case .openNotificationAccess: return "bell.badge.fill"
        case .rescan: return "arrow.clockwise"
        case .none: return "checkmark.circle.fill"
        }
    }

    private func activitySymbol(_ kind: BridgeActivity.Kind) -> String {
        switch kind {
        case .hotspot: return "personalhotspot"
        case .clipboard: return "doc.on.clipboard"
        case .otp: return "key.fill"
        case .file: return "arrow.down.doc.fill"
        case .system: return "bolt.horizontal.circle"
        }
    }

    private func activityTint(_ kind: BridgeActivity.Kind) -> Color {
        switch kind {
        case .hotspot: return mintAccent
        case .clipboard: return roseAccent
        case .otp: return amberAccent
        case .file: return cyanAccent
        case .system: return inkSecondary
        }
    }

    private func relativeTimeString(_ date: Date) -> String {
        let elapsed = max(0, Int(Date().timeIntervalSince(date)))
        if elapsed < 45 { return "now" }
        if elapsed < 3600 { return "\(elapsed / 60)m" }
        return "\(elapsed / 3600)h"
    }
}

// MARK: - Canonical Continuity Interlocking-Rings Brand Mark (Open-Arc Weave)

public struct ContinuityBrandMark: View {
    let leftColor: Color
    let rightColor: Color
    let connected: Bool
    let pulsing: Bool

    public init(
        leftColor: Color = Color(red: 0.969, green: 0.949, blue: 0.933),
        rightColor: Color = Color(red: 0.941, green: 0.471, blue: 0.553),
        connected: Bool = true,
        pulsing: Bool = false
    ) {
        self.leftColor = leftColor
        self.rightColor = rightColor
        self.connected = connected
        self.pulsing = pulsing
    }

    public var body: some View {
        GeometryReader { geo in
            let w = geo.size.width
            let h = geo.size.height
            let r = min(h * 0.39, w * 0.26)
            let offset = r * 0.58
            let strokeW = r * 0.31
            let dotR = r * 0.17
            let cx = w * 0.5
            let cy = h * 0.5
            let gapDeg = 22.0

            ZStack {
                // Left ring (Mac — Warm Ceramic) with open top-intersection gap (-54.5°)
                Path { path in
                    path.addArc(
                        center: CGPoint(x: cx - offset, y: cy),
                        radius: r,
                        startAngle: .degrees(-54.5 + gapDeg),
                        endAngle: .degrees(360.0 - 54.5 - gapDeg),
                        clockwise: false
                    )
                }
                .stroke(
                    leftColor.opacity(connected ? 0.96 : 0.55),
                    style: StrokeStyle(lineWidth: strokeW, lineCap: .butt)
                )

                // Right ring (Phone — Adaptive Rose/Mint/Amber) with open bottom-intersection gap (+125.5°)
                Path { path in
                    path.addArc(
                        center: CGPoint(x: cx + offset, y: cy),
                        radius: r,
                        startAngle: .degrees(125.5 + gapDeg),
                        endAngle: .degrees(360.0 + 125.5 - gapDeg),
                        clockwise: false
                    )
                }
                .stroke(
                    rightColor.opacity(connected ? 1.0 : 0.72),
                    style: StrokeStyle(lineWidth: strokeW, lineCap: .butt)
                )

                // Breathing center signal node
                if pulsing {
                    TimelineView(.animation) { ctx in
                        let phase = (ctx.date.timeIntervalSinceReferenceDate.truncatingRemainder(dividingBy: 2.2)) / 2.2
                        Circle()
                            .fill(rightColor.opacity((1.0 - phase) * 0.45))
                            .frame(width: dotR * 2.0 + phase * 6.0, height: dotR * 2.0 + phase * 6.0)
                    }
                    .position(x: cx, y: cy)
                }

                Circle()
                    .fill(connected ? rightColor : leftColor.opacity(0.45))
                    .frame(width: dotR * 2.1, height: dotR * 2.1)
                    .position(x: cx, y: cy)
            }
        }
        .accessibilityHidden(true)
    }
}

// MARK: - Ambient Motion Primitives (GPU-Composited, Reduced-Motion Safe)

private struct AmbientRfWaveField: View {
    let color: Color
    let speed: Double

    var body: some View {
        TimelineView(.animation) { ctx in
            let t = ctx.date.timeIntervalSinceReferenceDate
            let p1 = (t / speed).truncatingRemainder(dividingBy: 1.0)
            let p2 = ((t / speed) + 0.5).truncatingRemainder(dividingBy: 1.0)
            ZStack {
                waveEllipse(progress: p1)
                waveEllipse(progress: p2)
            }
        }
    }

    private func waveEllipse(progress: Double) -> some View {
        let fade = sin(progress * .pi)
        return Ellipse()
            .stroke(color.opacity(fade * 0.24), lineWidth: 1.0)
            .frame(width: 82 + progress * 130, height: 36 + progress * 42)
    }
}

private struct SweepingGlowBorder: View {
    let cornerRadius: CGFloat
    let accent: Color

    var body: some View {
        TimelineView(.animation) { ctx in
            let angle = (ctx.date.timeIntervalSinceReferenceDate.truncatingRemainder(dividingBy: 2.0)) * 180.0
            RoundedRectangle(cornerRadius: cornerRadius, style: .continuous)
                .strokeBorder(
                    AngularGradient(
                        gradient: Gradient(colors: [
                            accent.opacity(0.08),
                            accent.opacity(0.95),
                            Color.white.opacity(0.78),
                            accent.opacity(0.08)
                        ]),
                        center: .center,
                        angle: .degrees(angle)
                    ),
                    lineWidth: 1.6
                )
        }
    }
}

private struct BeamStreamChevrons: View {
    let color: Color

    var body: some View {
        TimelineView(.animation) { ctx in
            let phase = (ctx.date.timeIntervalSinceReferenceDate * 2.4).truncatingRemainder(dividingBy: 3.0)
            HStack(spacing: 1.5) {
                ForEach(0..<3, id: \.self) { idx in
                    let dist = abs(phase - Double(idx))
                    let opacity = max(0.22, 1.0 - dist * 0.65)
                    Image(systemName: "chevron.right")
                        .font(.system(size: 8.5, weight: .bold))
                        .foregroundStyle(color.opacity(opacity))
                }
            }
        }
    }
}

// MARK: - MenuBarExtra Window Lifecycle Observer (`[S2-01]`, Zero @State Macros)

private struct PopoverWindowVisibilityObserver: NSViewRepresentable {
    let onVisibilityChanged: @MainActor (Bool) -> Void

    func makeNSView(context: Context) -> ObserverNSView {
        let view = ObserverNSView()
        view.onVisibilityChanged = onVisibilityChanged
        return view
    }

    func updateNSView(_ nsView: ObserverNSView, context: Context) {
        // Only update callback reference — NEVER mutate SwiftUI @Published state synchronously during view update (`[S2-01]`).
        nsView.onVisibilityChanged = onVisibilityChanged
    }

    final class ObserverNSView: NSView {
        var onVisibilityChanged: (@MainActor (Bool) -> Void)?
        private weak var observedWindow: NSWindow?
        private var lastReportedOpen: Bool?
        private var pendingRecheckTask: Task<Void, Never>?

        override func viewDidMoveToWindow() {
            super.viewDidMoveToWindow()
            attach(to: window)
        }

        deinit {
            NotificationCenter.default.removeObserver(self)
        }

        private func emit(_ open: Bool) {
            guard lastReportedOpen != open else { return }
            lastReportedOpen = open
            Task { @MainActor [weak self] in
                self?.onVisibilityChanged?(open)
            }
        }

        private func attach(to newWindow: NSWindow?) {
            if observedWindow === newWindow, newWindow != nil {
                scheduleVisibilityCheck(delayNs: 0)
                return
            }
            NotificationCenter.default.removeObserver(self)
            pendingRecheckTask?.cancel()
            pendingRecheckTask = nil
            observedWindow = newWindow

            guard let win = newWindow else {
                emit(false)
                return
            }

            let center = NotificationCenter.default
            center.addObserver(self, selector: #selector(handleWindowBecameKey), name: NSWindow.didBecomeKeyNotification, object: win)
            center.addObserver(self, selector: #selector(handleWindowResigned), name: NSWindow.didResignKeyNotification, object: win)
            center.addObserver(self, selector: #selector(handleWindowWillClose), name: NSWindow.willCloseNotification, object: win)
            center.addObserver(self, selector: #selector(handleWindowStateChanged), name: NSWindow.didChangeOcclusionStateNotification, object: win)
            center.addObserver(self, selector: #selector(handleWindowResigned), name: NSApplication.didResignActiveNotification, object: NSApp)

            scheduleVisibilityCheck(delayNs: 0)
        }

        @objc private func handleWindowBecameKey() {
            pendingRecheckTask?.cancel()
            emit(true)
        }

        @objc private func handleWindowWillClose() {
            pendingRecheckTask?.cancel()
            emit(false)
        }

        @objc private func handleWindowStateChanged() {
            scheduleVisibilityCheck(delayNs: 0)
        }

        @objc private func handleWindowResigned() {
            // Re-check both immediately and after MenuBarExtra's ~180ms fade-out so isPopoverOpen never leaks `true` (`[S2-01]`).
            scheduleVisibilityCheck(delayNs: 220_000_000)
        }

        private func scheduleVisibilityCheck(delayNs: UInt64) {
            pendingRecheckTask?.cancel()
            pendingRecheckTask = Task { @MainActor [weak self] in
                if delayNs > 0 {
                    try? await Task.sleep(nanoseconds: delayNs)
                }
                guard !Task.isCancelled, let self else { return }
                guard let win = self.observedWindow else {
                    self.emit(false)
                    return
                }
                let visible = win.isVisible && !win.isMiniaturized && win.occlusionState.contains(.visible)
                self.emit(visible)
            }
        }
    }
}
