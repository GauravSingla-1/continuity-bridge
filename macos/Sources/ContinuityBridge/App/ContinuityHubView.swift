import AppKit
import ContinuityBridgeCore
@preconcurrency import CoreBluetooth
import SwiftUI

/// Openable Apple-Studio macOS **Continuity** Hub Window (`760 × 520pt`, min `640 × 440pt`):
/// - Unified Smoked Rose-Obsidian Glass aesthetic matching `MenuBarView` & Android Companion.
/// - Calm 2-column studio receiver console: anodized `#110C10` Left Rail (canonical `ContinuityBrandMark`,
///   live Paired Phone telemetry + rolling tabular battery `%`, 3 tactile nav pills with unread badge,
///   encryption/radio status whisper) + adaptive glass Main Stage (Notifications, Clipboard, Transfers).
/// - Driven by `ConnectionReadinessValidator` for truthful radio & permission banners (zero misleading "Waiting").
/// - Zero view-local state macros (strict macOS CommandLineTools Swift 6 compliance) and zero emoji as UI icons.
public struct ContinuityHubView: View {
    @ObservedObject var coordinator: BridgeCoordinator
    @ObservedObject var notificationStore: PhoneNotificationStore
    @ObservedObject var viewModel: ContinuityHubViewModel
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    private let onReadinessAction: (ReadinessAction) -> Void

    public init(
        coordinator: BridgeCoordinator,
        notificationStore: PhoneNotificationStore,
        viewModel: ContinuityHubViewModel,
        onReadinessAction: @escaping (ReadinessAction) -> Void = { _ in }
    ) {
        self.coordinator = coordinator
        self.notificationStore = notificationStore
        self.viewModel = viewModel
        self.onReadinessAction = onReadinessAction
    }

    // MARK: - Unified Smoked Rose Palette Tokens (#6 & #21 Specs)

    private var railBackground: Color { Color(red: 0.067, green: 0.047, blue: 0.063) }  // #110C10
    private var plateColor: Color { Color(red: 0.129, green: 0.094, blue: 0.114) }      // #21181D
    private var plateHover: Color { Color(red: 0.165, green: 0.118, blue: 0.145) }      // #2A1E25
    private var recessedColor: Color { Color(red: 0.063, green: 0.047, blue: 0.059) }   // #100C0F
    private var rimTint: Color { Color(red: 1.000, green: 0.949, blue: 0.961) }         // #FFF2F5
    private var ceramicTop: Color { Color(red: 0.969, green: 0.949, blue: 0.933) }      // #F7F2EE
    private var roseAccent: Color { Color(red: 0.941, green: 0.471, blue: 0.553) }      // #F0788D
    private var mintAccent: Color { Color(red: 0.204, green: 0.863, blue: 0.541) }      // #34DC8A
    private var cyanAccent: Color { Color(red: 0.353, green: 0.784, blue: 0.980) }      // #5AC8FA
    private var amberAccent: Color { Color(red: 1.000, green: 0.624, blue: 0.263) }     // #FF9F43
    private var waitingAccent: Color { Color(red: 0.784, green: 0.718, blue: 0.737) }   // #C8B7BC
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

    // MARK: - Derived Readiness & Adaptive Canvas State

    private var readiness: ConnectionReadiness {
        let btPermissionGranted = coordinator.bluetoothState != .unauthorized
        // Treat cold-start `.unknown` / sleep-wake `.resetting` as temporarily warming rather than a false off alert.
        let btPoweredOn = coordinator.bluetoothState != .poweredOff && coordinator.bluetoothState != .unsupported
        let input = ConnectionReadinessInput(
            platform: .macOS,
            bluetoothOn: btPoweredOn,
            wifiOn: coordinator.wifiPowerOn,
            bluetoothPermissionGranted: btPermissionGranted,
            locationPermissionGranted: coordinator.locationAuthorized,
            notificationAccessGranted: viewModel.phoneNotificationAccessGranted,
            isConnected: coordinator.isConnected,
            bleConnected: coordinator.bleConnected,
            wifiConnected: coordinator.wifiConnected,
            hotspotState: ReadinessHotspotState(from: coordinator.hotspotState),
            peerName: coordinator.isConnected ? coordinator.peerName : nil,
            hotspotSsid: coordinator.hotspotSSID,
            hotspotFailureReason: coordinator.lastError
        )
        return ConnectionReadinessValidator.evaluate(input)
    }

    private var isBeamingOrBusy: Bool {
        if coordinator.isHotspotActive { return true }
        switch coordinator.hotspotState {
        case .requestingHotspot, .joiningHotspot, .debouncing: return true
        default: return false
        }
    }

    private var stageTopColor: Color {
        if coordinator.isHotspotActive {
            return Color(red: 0.063, green: 0.133, blue: 0.098) // Beaming #102219
        }
        if coordinator.isConnected {
            return Color(red: 0.137, green: 0.082, blue: 0.110) // Linked #23151C
        }
        return Color(red: 0.078, green: 0.059, blue: 0.075)     // Standby #140F13
    }

    private var stageBottomColor: Color {
        if coordinator.isHotspotActive {
            return Color(red: 0.047, green: 0.078, blue: 0.063) // Beaming #0C1410
        }
        if coordinator.isConnected {
            return Color(red: 0.078, green: 0.059, blue: 0.075) // Linked #140F13
        }
        return Color(red: 0.047, green: 0.035, blue: 0.047)     // Standby #0C090C
    }

    private var activeThemeAccent: Color {
        switch readiness.tint {
        case .amber: return amberAccent
        case .mint: return mintAccent
        case .rose: return roseAccent
        case .waiting: return waitingAccent
        }
    }

    private var clipboardItems: [BridgeActivity] {
        let base = coordinator.activities.filter { $0.kind == .clipboard || $0.kind == .otp }
        let q = viewModel.clipboardSearchQuery.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        guard !q.isEmpty else { return base }
        return base.filter {
            $0.title.lowercased().contains(q)
                || $0.subtitle.lowercased().contains(q)
                || ($0.copyableText?.lowercased().contains(q) ?? false)
        }
    }

    private var transferItems: [BridgeActivity] {
        let base = coordinator.activities.filter { $0.kind == .file }
        let q = viewModel.transfersSearchQuery.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        guard !q.isEmpty else { return base }
        return base.filter {
            $0.title.lowercased().contains(q)
                || $0.subtitle.lowercased().contains(q)
                || ($0.fileURL?.lastPathComponent.lowercased().contains(q) ?? false)
        }
    }

    /// Works seamlessly whether `BridgeCoordinator.batteryPct` is `Int` or `Int?`.
    private func optionalInt(_ value: Int?) -> Int? { value }

    private var peerBatteryValue: Int? {
        guard coordinator.isConnected else { return nil }
        return optionalInt(coordinator.batteryPct)
    }

    private func batterySymbol(for pct: Int, charging: Bool) -> String {
        if charging { return "battery.100.bolt" }
        switch pct {
        case 88...100: return "battery.100"
        case 63..<88: return "battery.75"
        case 38..<63: return "battery.50"
        case 13..<38: return "battery.25"
        default: return "battery.0"
        }
    }

    // MARK: - Root Body

    public var body: some View {
        HStack(spacing: 0) {
            leftRail
                .frame(width: 216)

            Rectangle()
                .fill(rimTint.opacity(0.09))
                .frame(width: 1)

            mainStage
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .clipped()
        }
        .frame(minWidth: 640, minHeight: 440)
        .background(stageBottomColor)
        .preferredColorScheme(.dark)
        .animation(smoothSpring, value: viewModel.selectedTab)
        .animation(playfulSpring, value: viewModel.recentlyCopiedId)
        .animation(playfulSpring, value: viewModel.hubToastMessage)
    }

    // MARK: - 1. Anodized Smoked-Obsidian Left Rail (`216pt`)

    private var leftRail: some View {
        VStack(alignment: .leading, spacing: 0) {
            // Traffic-light clearance for full-size borderless titlebar
            Spacer()
                .frame(height: 42)

            // Canonical Brand Header
            HStack(spacing: 9) {
                ContinuityBrandMark(
                    leftColor: ceramicTop,
                    rightColor: activeThemeAccent,
                    connected: coordinator.isConnected,
                    pulsing: viewModel.isHubActive && !reduceMotion && (isBeamingOrBusy || readiness.severity == .readyToLink)
                )
                .frame(width: 26, height: 16)

                Text("Continuity")
                    .font(.system(size: 16, weight: .bold, design: .rounded))
                    .tracking(-0.3)
                    .foregroundStyle(inkPrimary)

                Spacer(minLength: 0)
            }
            .padding(.horizontal, 18)
            .padding(.bottom, 16)

            // Paired Phone Live Telemetry Card
            pairedPhoneCard
                .padding(.horizontal, 14)
                .padding(.bottom, 18)

            // Navigation Section Label
            Text("STREAM")
                .font(.system(size: 9.5, weight: .bold, design: .rounded))
                .tracking(1.0)
                .foregroundStyle(inkTertiary)
                .padding(.horizontal, 20)
                .padding(.bottom, 7)

            // 3 Tactile Navigation Pills (44pt+ targets, keyboard shortcuts ⌘1/⌘2/⌘3)
            VStack(spacing: 5) {
                navPill(
                    tab: .notifications,
                    badgeCount: notificationStore.unreadCount,
                    badgeAccent: roseAccent,
                    isLiveDot: false,
                    shortcut: "1"
                )
                navPill(
                    tab: .clipboard,
                    badgeCount: coordinator.activities.filter { $0.kind == .clipboard || $0.kind == .otp }.count,
                    badgeAccent: inkSecondary,
                    isLiveDot: false,
                    shortcut: "2"
                )
                navPill(
                    tab: .transfers,
                    badgeCount: coordinator.activities.filter { $0.kind == .file }.count,
                    badgeAccent: cyanAccent,
                    isLiveDot: coordinator.activeTransferFileName != nil && !coordinator.activeTransferCompleted,
                    shortcut: "3"
                )
            }
            .padding(.horizontal, 12)

            Spacer(minLength: 16)

            // Bottom Encryption & Live Radio Health Whisper
            railFooterWhisper
                .padding(.horizontal, 16)
                .padding(.bottom, 16)
        }
        .background(
            ZStack {
                railBackground
                RadialGradient(
                    colors: [activeThemeAccent.opacity(0.08), Color.clear],
                    center: UnitPoint(x: 0.25, y: 0.14),
                    startRadius: 8,
                    endRadius: 180
                )
                .allowsHitTesting(false)
            }
        )
    }

    private var pairedPhoneCard: some View {
        let dotColor: Color = {
            if coordinator.isHotspotActive { return mintAccent }
            if readiness.isBlocked { return amberAccent }
            if coordinator.isConnected { return roseAccent }
            return waitingAccent
        }()

        return VStack(alignment: .leading, spacing: 10) {
            // Status micro-badge
            HStack(spacing: 6) {
                Circle()
                    .fill(dotColor)
                    .frame(width: 6.5, height: 6.5)
                    .shadow(color: dotColor.opacity(0.65), radius: 4)

                Text(readiness.badge)
                    .font(.system(size: 9.2, weight: .bold, design: .rounded))
                    .tracking(0.65)
                    .foregroundStyle(dotColor)
                    .lineLimit(1)
                    .truncationMode(.tail)

                Spacer(minLength: 0)
            }

            if coordinator.isConnected {
                // Paired phone name + Hero Rolling Battery %
                VStack(alignment: .leading, spacing: 4) {
                    Text(displaySafeText(coordinator.peerName))
                        .font(.system(size: 13.5, weight: .semibold))
                        .foregroundStyle(inkPrimary)
                        .lineLimit(1)
                        .truncationMode(.tail)

                    if let pct = peerBatteryValue {
                        HStack(alignment: .firstTextBaseline, spacing: 6) {
                            Text("\(pct)%")
                                .font(.system(size: 26, weight: .bold, design: .rounded).monospacedDigit())
                                .tracking(-0.6)
                                .foregroundStyle(inkPrimary)
                                .contentTransition(.numericText(value: Double(pct)))

                            Image(systemName: batterySymbol(for: pct, charging: coordinator.isCharging))
                                .font(.system(size: 12.5, weight: .semibold))
                                .foregroundStyle(
                                    coordinator.isCharging
                                        ? mintAccent
                                        : (pct <= 20 ? Color(red: 1.0, green: 0.42, blue: 0.44) : inkSecondary)
                                )

                            Spacer(minLength: 0)
                        }
                    }
                }

                // Compact 1-click Instant Hotspot pill
                Button {
                    NSHapticFeedbackManager.defaultPerformer.perform(.levelChange, performanceTime: .now)
                    withAnimation(snappySpring) {
                        coordinator.toggleHotspot()
                    }
                } label: {
                    HStack(spacing: 5) {
                        Image(systemName: coordinator.isHotspotActive ? "personalhotspot" : "antenna.radiowaves.left.and.right")
                            .font(.system(size: 10, weight: .bold))
                        Text(hotspotPillLabel)
                            .font(.system(size: 11, weight: .semibold))
                            .lineLimit(1)
                        Spacer(minLength: 0)
                        if coordinator.isHotspotActive {
                            Text("ON")
                                .font(.system(size: 9, weight: .bold, design: .monospaced))
                                .tracking(0.5)
                        } else {
                            Image(systemName: "chevron.right")
                                .font(.system(size: 8.5, weight: .bold))
                                .foregroundStyle(inkTertiary)
                        }
                    }
                    .foregroundStyle(
                        coordinator.isHotspotActive
                            ? Color.black.opacity(0.88)
                            : (viewModel.hoveredActionId == "rail-hotspot" ? inkPrimary : inkSecondary)
                    )
                    .padding(.horizontal, 10)
                    .padding(.vertical, 7)
                    .background(
                        RoundedRectangle(cornerRadius: 9, style: .continuous)
                            .fill(
                                coordinator.isHotspotActive
                                    ? mintAccent
                                    : recessedColor.opacity(viewModel.hoveredActionId == "rail-hotspot" ? 0.95 : 0.72)
                            )
                            .overlay(
                                RoundedRectangle(cornerRadius: 9, style: .continuous)
                                    .stroke(
                                        coordinator.isHotspotActive
                                            ? Color.white.opacity(0.28)
                                            : rimTint.opacity(0.11),
                                        lineWidth: 0.7
                                    )
                            )
                    )
                }
                .buttonStyle(.plain)
                .onHover { hovering in
                    viewModel.hoveredActionId = hovering ? "rail-hotspot" : (viewModel.hoveredActionId == "rail-hotspot" ? nil : viewModel.hoveredActionId)
                }
                .accessibilityLabel(coordinator.isHotspotActive ? "Turn off Instant Hotspot" : "Start Instant Hotspot")
            } else {
                // Disconnected: Calm status summary in rail (single authoritative CTA lives in Main Stage when blocked)
                VStack(alignment: .leading, spacing: 3) {
                    Text(readiness.title)
                        .font(.system(size: 13.5, weight: .bold, design: .rounded))
                        .foregroundStyle(inkPrimary)
                        .lineLimit(2)
                        .fixedSize(horizontal: false, vertical: true)

                    Text(readiness.subtitle)
                        .font(.system(size: 11, weight: .regular))
                        .foregroundStyle(inkSecondary)
                        .lineLimit(2)
                        .fixedSize(horizontal: false, vertical: true)
                }

                if !readiness.isBlocked && readiness.action != .none && !readiness.ctaLabel.isEmpty {
                    Button {
                        NSHapticFeedbackManager.defaultPerformer.perform(.alignment, performanceTime: .now)
                        onReadinessAction(readiness.action)
                    } label: {
                        HStack(spacing: 5) {
                            Image(systemName: actionSymbol(readiness.action))
                                .font(.system(size: 10.5, weight: .bold))
                            Text(readiness.ctaLabel)
                                .font(.system(size: 11, weight: .bold))
                        }
                        .foregroundStyle(inkPrimary)
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 7)
                        .background(
                            RoundedRectangle(cornerRadius: 9, style: .continuous)
                                .fill(plateHover)
                                .overlay(
                                    RoundedRectangle(cornerRadius: 9, style: .continuous)
                                        .stroke(rimTint.opacity(0.16), lineWidth: 0.7)
                                )
                        )
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel(readiness.ctaLabel)
                }
            }
        }
        .padding(12)
        .background(
            RoundedRectangle(cornerRadius: 15, style: .continuous)
                .fill(plateColor.opacity(0.76))
                .overlay(
                    RoundedRectangle(cornerRadius: 15, style: .continuous)
                        .stroke(
                            LinearGradient(
                                colors: [
                                    (readiness.isBlocked ? amberAccent : rimTint).opacity(readiness.isBlocked ? 0.34 : 0.16),
                                    rimTint.opacity(0.05)
                                ],
                                startPoint: .top,
                                endPoint: .bottom
                            ),
                            lineWidth: 0.8
                        )
                )
        )
    }

    private var hotspotPillLabel: String {
        switch coordinator.hotspotState {
        case .connectedToHotspot: return "Hotspot Beaming"
        case .joiningHotspot: return "Joining…"
        case .requestingHotspot: return coordinator.wifiPowerOn ? "Starting…" : "Waking Wi-Fi…"
        case .debouncing: return "Preparing…"
        default: return "Instant Hotspot"
        }
    }

    private func navPill(
        tab: HubTab,
        badgeCount: Int,
        badgeAccent: Color,
        isLiveDot: Bool,
        shortcut: KeyEquivalent
    ) -> some View {
        let isSelected = viewModel.selectedTab == tab
        let isHovered = viewModel.hoveredNavTab == tab
        let iconTint: Color = {
            if !isSelected { return isHovered ? inkPrimary : inkSecondary }
            switch tab {
            case .notifications: return roseAccent
            case .clipboard: return roseAccent
            case .transfers: return cyanAccent
            }
        }()

        return Button {
            NSHapticFeedbackManager.defaultPerformer.perform(.alignment, performanceTime: .now)
            withAnimation(smoothSpring) {
                viewModel.selectedTab = tab
            }
        } label: {
            HStack(spacing: 10) {
                ZStack {
                    RoundedRectangle(cornerRadius: 8, style: .continuous)
                        .fill(isSelected ? iconTint.opacity(0.18) : Color.clear)
                        .frame(width: 28, height: 28)
                    Image(systemName: tab.symbolName)
                        .font(.system(size: 12.5, weight: .semibold))
                        .foregroundStyle(iconTint)
                }

                Text(tab.title)
                    .font(.system(size: 13, weight: isSelected ? .semibold : .medium))
                    .foregroundStyle(isSelected ? inkPrimary : (isHovered ? inkPrimary.opacity(0.92) : inkSecondary))
                    .lineLimit(1)

                Spacer(minLength: 4)

                if isLiveDot {
                    Circle()
                        .fill(cyanAccent)
                        .frame(width: 7, height: 7)
                        .shadow(color: cyanAccent.opacity(0.75), radius: 4)
                } else if badgeCount > 0 {
                    let isUnread = (tab == .notifications)
                    Text("\(min(badgeCount, 99))\(badgeCount > 99 ? "+" : "")")
                        .font(.system(size: 10.5, weight: .bold, design: .rounded).monospacedDigit())
                        .foregroundStyle(isUnread ? Color.black.opacity(0.90) : inkSecondary)
                        .padding(.horizontal, 7)
                        .padding(.vertical, 2.5)
                        .background(
                            Capsule()
                                .fill(isUnread ? badgeAccent : plateColor.opacity(0.95))
                        )
                        .contentTransition(.numericText(value: Double(badgeCount)))
                }
            }
            .padding(.horizontal, 10)
            .frame(maxWidth: .infinity)
            .frame(height: 44)
            .background(
                RoundedRectangle(cornerRadius: 12, style: .continuous)
                    .fill(
                        isSelected
                            ? plateColor.opacity(0.96)
                            : (isHovered ? plateColor.opacity(0.46) : Color.clear)
                    )
                    .overlay(
                        RoundedRectangle(cornerRadius: 12, style: .continuous)
                            .stroke(
                                isSelected ? rimTint.opacity(0.16) : Color.clear,
                                lineWidth: 0.75
                            )
                    )
            )
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .keyboardShortcut(shortcut, modifiers: .command)
        .onHover { hovering in
            viewModel.hoveredNavTab = hovering ? tab : (viewModel.hoveredNavTab == tab ? nil : viewModel.hoveredNavTab)
        }
        .accessibilityLabel("\(tab.title)\(badgeCount > 0 ? ", \(badgeCount) items" : "")")
        .accessibilityAddTraits(isSelected ? [.isSelected] : [])
    }

    private var railFooterWhisper: some View {
        let btWarming = coordinator.bluetoothState == .unknown || coordinator.bluetoothState == .resetting
        let btOk = coordinator.bluetoothState == .poweredOn
        let wifiOk = coordinator.wifiPowerOn || coordinator.wifiConnected || coordinator.isHotspotActive

        return VStack(alignment: .leading, spacing: 8) {
            Rectangle()
                .fill(rimTint.opacity(0.08))
                .frame(height: 0.6)

            HStack(spacing: 10) {
                radioMiniChip(label: "BT", isOn: btOk, isWarming: btWarming)
                radioMiniChip(label: "Wi-Fi", isOn: wifiOk, isWarming: false)
                Spacer(minLength: 0)
            }

            HStack(spacing: 5) {
                Image(systemName: "lock.shield.fill")
                    .font(.system(size: 10, weight: .semibold))
                    .foregroundStyle(coordinator.isConnected ? mintAccent.opacity(0.85) : inkTertiary)
                Text(coordinator.isConnected ? "Encrypted · \(coordinator.transportLabel)" : "AES-GCM Local Bridge")
                    .font(.system(size: 10.5, weight: .medium))
                    .foregroundStyle(inkTertiary)
                    .lineLimit(1)
                    .truncationMode(.tail)
            }
        }
    }

    private func radioMiniChip(label: String, isOn: Bool, isWarming: Bool) -> some View {
        let dotColor: Color = isOn ? mintAccent : (isWarming ? waitingAccent : amberAccent)
        let labelColor: Color = (isOn || isWarming) ? inkSecondary : amberAccent
        let fillColor: Color = (isOn || isWarming) ? plateColor.opacity(0.75) : amberAccent.opacity(0.14)
        let strokeColor: Color = (isOn || isWarming) ? rimTint.opacity(0.10) : amberAccent.opacity(0.30)

        return HStack(spacing: 4.5) {
            Circle()
                .fill(dotColor)
                .frame(width: 5.5, height: 5.5)
            Text(label)
                .font(.system(size: 10, weight: .semibold, design: .rounded))
                .foregroundStyle(labelColor)
        }
        .padding(.horizontal, 8)
        .padding(.vertical, 4)
        .background(
            Capsule()
                .fill(fillColor)
                .overlay(
                    Capsule()
                        .stroke(strokeColor, lineWidth: 0.6)
                )
        )
    }

    // MARK: - 2. Adaptive Glass Main Stage

    private var mainStage: some View {
        ZStack(alignment: .bottomTrailing) {
            // Adaptive Smoked Rose-Obsidian glass canvas
            LinearGradient(
                colors: [stageTopColor, stageBottomColor],
                startPoint: .top,
                endPoint: .bottom
            )
            .animation(reduceMotion ? .easeInOut(duration: 0.16) : .easeInOut(duration: 0.65), value: stageTopColor)

            // Consistent single top-center studio specular glow
            RadialGradient(
                colors: [
                    activeThemeAccent.opacity(0.12),
                    activeThemeAccent.opacity(0.03),
                    Color.clear
                ],
                center: UnitPoint(x: 0.45, y: 0.04),
                startRadius: 12,
                endRadius: 340
            )
            .allowsHitTesting(false)

            VStack(spacing: 0) {
                stageHeaderBar
                    .padding(.horizontal, 24)
                    .padding(.top, 20)
                    .padding(.bottom, 12)

                // Truthful Radio / Permission Banner (whenever any radio or permission needs attention)
                if let banner = activeValidationBanner {
                    validationBannerView(banner)
                        .padding(.horizontal, 24)
                        .padding(.bottom, 14)
                        .transition(reduceMotion ? .opacity : .move(edge: .top).combined(with: .opacity))
                }

                // Active Tab Content
                Group {
                    switch viewModel.selectedTab {
                    case .notifications:
                        notificationsStage
                    case .clipboard:
                        clipboardStage
                    case .transfers:
                        transfersStage
                    }
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
            }

            // Non-overlapping floating confirmation whisper (bottom-right, passthrough clicks)
            if let toast = viewModel.hubToastMessage {
                hubToastPill(message: toast, isError: viewModel.hubToastIsError)
                    .padding(.trailing, 22)
                    .padding(.bottom, 18)
                    .allowsHitTesting(false)
                    .transition(
                        reduceMotion
                            ? .opacity
                            : .move(edge: .bottom).combined(with: .scale(scale: 0.92)).combined(with: .opacity)
                    )
            }
        }
        .animation(smoothSpring, value: activeValidationBanner?.title)
    }

    private var stageHeaderBar: some View {
        HStack(alignment: .center, spacing: 12) {
            VStack(alignment: .leading, spacing: 2) {
                Text(viewModel.selectedTab.title)
                    .font(.system(size: 26, weight: .bold, design: .rounded))
                    .tracking(-0.55)
                    .foregroundStyle(inkPrimary)

                Text(stageSubtitle)
                    .font(.system(size: 12, weight: .medium))
                    .foregroundStyle(inkSecondary)
                    .lineLimit(1)
            }

            Spacer(minLength: 8)

            stageHeaderTrailingAction
        }
    }

    private var stageSubtitle: String {
        switch viewModel.selectedTab {
        case .notifications:
            let total = notificationStore.notifications.count
            if !coordinator.isConnected {
                return readiness.subtitle
            }
            if !viewModel.phoneNotificationAccessGranted {
                return "Notification Access paused on \(displaySafeText(coordinator.peerName))"
            }
            if !viewModel.phoneNotificationSyncEnabled {
                return "Phone Notifications off on \(displaySafeText(coordinator.peerName))"
            }
            if total == 0 {
                return "Mirroring live from \(displaySafeText(coordinator.peerName))"
            }
            let unread = notificationStore.unreadCount
            return unread > 0 ? "\(total) mirrored · \(unread) unread" : "\(total) mirrored from your phone"
        case .clipboard:
            let count = clipboardItems.count
            return count == 0 ? "Universal Clipboard & 2FA history" : "\(count) recent synced \(count == 1 ? "item" : "items")"
        case .transfers:
            if let active = coordinator.activeTransferFileName, !coordinator.activeTransferCompleted {
                return "Receiving \(displaySafeText(active))…"
            }
            let count = transferItems.count
            return count == 0 ? "Encrypted local LAN file drop" : "\(count) saved in Downloads"
        }
    }

    @ViewBuilder
    private var stageHeaderTrailingAction: some View {
        switch viewModel.selectedTab {
        case .notifications:
            if !notificationStore.notifications.isEmpty {
                quietHeaderButton(id: "clear-notifs", symbol: "trash", label: "Clear All") {
                    NSHapticFeedbackManager.defaultPerformer.perform(.alignment, performanceTime: .now)
                    let wasConnected = coordinator.isConnected
                    withAnimation(smoothSpring) {
                        notificationStore.clearAll(dismissOnPhone: true)
                    }
                    viewModel.showHubToast(
                        wasConnected
                            ? "Cleared on Mac & Phone"
                            : "Cleared · Will dismiss on phone on reconnect"
                    )
                }
            }
        case .clipboard:
            if !clipboardItems.isEmpty {
                quietHeaderButton(id: "clear-clips", symbol: "trash", label: "Clear") {
                    NSHapticFeedbackManager.defaultPerformer.perform(.alignment, performanceTime: .now)
                    withAnimation(smoothSpring) {
                        // Clear ONLY clipboard/OTP entries — never wipe saved file Transfers!
                        coordinator.activities.removeAll { $0.kind == .clipboard || $0.kind == .otp }
                    }
                    viewModel.showHubToast("Clipboard history cleared")
                }
            }
        case .transfers:
            quietHeaderButton(id: "open-downloads", symbol: "folder.fill", label: "Downloads") {
                NSHapticFeedbackManager.defaultPerformer.perform(.alignment, performanceTime: .now)
                if let downloads = FileManager.default.urls(for: .downloadsDirectory, in: .userDomainMask).first {
                    NSWorkspace.shared.open(downloads)
                }
            }
        }
    }

    private func quietHeaderButton(id: String, symbol: String, label: String, action: @escaping () -> Void) -> some View {
        let hovered = viewModel.hoveredActionId == id
        return Button(action: action) {
            HStack(spacing: 6) {
                Image(systemName: symbol)
                    .font(.system(size: 11, weight: .semibold))
                Text(label)
                    .font(.system(size: 12, weight: .semibold))
            }
            .foregroundStyle(hovered ? inkPrimary : inkSecondary)
            .padding(.horizontal, 12)
            .frame(height: 36)
            .background(
                Capsule()
                    .fill(plateColor.opacity(hovered ? 0.96 : 0.72))
                    .overlay(
                        Capsule()
                            .stroke(rimTint.opacity(hovered ? 0.22 : 0.12), lineWidth: 0.75)
                    )
            )
            .contentShape(Capsule())
        }
        .buttonStyle(.plain)
        .onHover { h in
            viewModel.hoveredActionId = h ? id : (viewModel.hoveredActionId == id ? nil : viewModel.hoveredActionId)
        }
    }

    // MARK: - Truthful Radio & Permission Banner Model

    private struct HubValidationBanner: Equatable {
        let symbol: String
        let title: String
        let subtitle: String
        let ctaLabel: String
        let action: ReadinessAction
        let isAmber: Bool
    }

    private var activeValidationBanner: HubValidationBanner? {
        let notificationsEmptyAndBlocked = viewModel.selectedTab == .notifications
            && notificationStore.notifications.isEmpty
            && readiness.isBlocked
        let notificationsEmptyAndAccessMissing = viewModel.selectedTab == .notifications
            && notificationStore.notifications.isEmpty
            && coordinator.isConnected
            && !viewModel.phoneNotificationAccessGranted
        let notificationsEmptyAndSyncOff = viewModel.selectedTab == .notifications
            && notificationStore.notifications.isEmpty
            && coordinator.isConnected
            && viewModel.phoneNotificationAccessGranted
            && !viewModel.phoneNotificationSyncEnabled

        // 1. Blocked disconnected radio / Bluetooth permission state
        // Avoid duplicating the identical hero CTA when Notifications empty state already owns the full stage.
        if readiness.isBlocked {
            if notificationsEmptyAndBlocked { return nil }
            return HubValidationBanner(
                symbol: actionSymbol(readiness.action),
                title: readiness.title,
                subtitle: readiness.subtitle,
                ctaLabel: readiness.ctaLabel,
                action: readiness.action,
                isAmber: true
            )
        }

        // 2. Partial degradation while connected (e.g. BLE-only while Wi-Fi is off)
        if let radioWarn = readiness.warning {
            return HubValidationBanner(
                symbol: actionSymbol(radioWarn.action),
                title: radioWarn.title,
                subtitle: radioWarn.subtitle,
                ctaLabel: radioWarn.ctaLabel,
                action: radioWarn.action,
                isAmber: true
            )
        }

        // 3. Notifications tab specific: Phone Notification Access or Sync disabled while connected
        if viewModel.selectedTab == .notifications && coordinator.isConnected {
            if let notifWarn = readiness.notificationWarning {
                if notificationsEmptyAndAccessMissing { return nil }
                return HubValidationBanner(
                    symbol: "bell.slash.fill",
                    title: notifWarn.title,
                    subtitle: notifWarn.subtitle,
                    ctaLabel: "How to Enable",
                    action: notifWarn.action,
                    isAmber: true
                )
            }
            if !viewModel.phoneNotificationSyncEnabled {
                if notificationsEmptyAndSyncOff { return nil }
                return HubValidationBanner(
                    symbol: "bell.badge.slash.fill",
                    title: "Phone Notifications Off",
                    subtitle: "Turn on Phone Notifications in Continuity Settings on your phone",
                    ctaLabel: "",
                    action: .none,
                    isAmber: false
                )
            }
        }

        return nil
    }

    private func validationBannerView(_ banner: HubValidationBanner) -> some View {
        let tint = banner.isAmber ? amberAccent : roseAccent

        return HStack(spacing: 12) {
            ZStack {
                RoundedRectangle(cornerRadius: 10, style: .continuous)
                    .fill(tint.opacity(0.20))
                    .frame(width: 34, height: 34)
                Image(systemName: banner.symbol)
                    .font(.system(size: 14, weight: .bold))
                    .foregroundStyle(tint)
            }

            VStack(alignment: .leading, spacing: 2) {
                Text(banner.title)
                    .font(.system(size: 13, weight: .bold, design: .rounded))
                    .foregroundStyle(inkPrimary)
                    .lineLimit(1)
                Text(banner.subtitle)
                    .font(.system(size: 11.5, weight: .regular))
                    .foregroundStyle(inkSecondary)
                    .lineLimit(2)
            }

            Spacer(minLength: 8)

            if banner.action != .none && !banner.ctaLabel.isEmpty {
                Button {
                    NSHapticFeedbackManager.defaultPerformer.perform(.alignment, performanceTime: .now)
                    onReadinessAction(banner.action)
                } label: {
                    Text(banner.ctaLabel)
                        .font(.system(size: 11.5, weight: .bold))
                        .foregroundStyle(Color.black.opacity(0.90))
                        .padding(.horizontal, 14)
                        .frame(height: 32)
                        .background(tint, in: Capsule())
                }
                .buttonStyle(.plain)
                .accessibilityLabel("\(banner.ctaLabel): \(banner.title)")
            }
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 11)
        .background(
            RoundedRectangle(cornerRadius: 15, style: .continuous)
                .fill(tint.opacity(0.11))
                .overlay(
                    RoundedRectangle(cornerRadius: 15, style: .continuous)
                        .stroke(tint.opacity(0.36), lineWidth: 0.9)
                )
        )
    }

    // MARK: - 3. Tab 1: Notifications Stage

    private var notificationsStage: some View {
        let hideFilterChrome = notificationStore.notifications.isEmpty
            && (readiness.isBlocked
                || !coordinator.isConnected
                || !viewModel.phoneNotificationAccessGranted
                || !viewModel.phoneNotificationSyncEnabled)

        return VStack(spacing: 0) {
            // Segmented Filter Pills + Recessed Glass Search Input (hidden during disconnected/blocked hero states)
            if !hideFilterChrome {
                HStack(spacing: 10) {
                    HStack(spacing: 4) {
                        filterPill(.all, count: notificationStore.notifications.count, activeColor: roseAccent)
                        filterPill(.messages, count: notificationStore.messageCount, activeColor: mintAccent)
                        filterPill(.otp, count: notificationStore.otpCount, activeColor: amberAccent)
                    }
                    .padding(3.5)
                    .background(
                        Capsule()
                            .fill(recessedColor.opacity(0.88))
                            .overlay(Capsule().stroke(rimTint.opacity(0.10), lineWidth: 0.7))
                    )

                    glassSearchField(
                        placeholder: "Search apps, messages, 2FA…",
                        text: Binding(
                            get: { notificationStore.searchQuery },
                            set: { notificationStore.searchQuery = $0 }
                        )
                    )
                }
                .padding(.horizontal, 24)
                .padding(.bottom, 14)
            }

            let items = notificationStore.filteredNotifications
            if items.isEmpty {
                notificationsEmptyState
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
            } else {
                ScrollView(.vertical, showsIndicators: false) {
                    LazyVStack(spacing: 10) {
                        ForEach(items) { notification in
                            notificationCard(notification)
                                .transition(
                                    reduceMotion
                                        ? .opacity
                                        : .asymmetric(
                                            insertion: .move(edge: .top).combined(with: .opacity),
                                            removal: .move(edge: .trailing).combined(with: .opacity)
                                        )
                                )
                        }
                    }
                    .padding(.horizontal, 24)
                    .padding(.top, 2)
                    .padding(.bottom, 56)
                }
                .animation(smoothSpring, value: items.map(\.id))
            }
        }
    }

    private func filterPill(_ filter: NotificationFilter, count: Int, activeColor: Color) -> some View {
        let isSelected = notificationStore.selectedFilter == filter
        let isHovered = viewModel.hoveredFilter == filter

        return Button {
            NSHapticFeedbackManager.defaultPerformer.perform(.alignment, performanceTime: .now)
            withAnimation(snappySpring) {
                notificationStore.selectedFilter = filter
            }
        } label: {
            HStack(spacing: 4) {
                Text(filter.label)
                    .font(.system(size: 11.5, weight: isSelected ? .bold : .semibold))
                    .lineLimit(1)
                if count > 0 {
                    Text("\(count)")
                        .font(.system(size: 10, weight: .bold, design: .rounded).monospacedDigit())
                        .foregroundStyle(isSelected ? activeColor : inkTertiary)
                        .lineLimit(1)
                        .contentTransition(.numericText(value: Double(count)))
                }
            }
            .fixedSize(horizontal: true, vertical: false)
            .foregroundStyle(isSelected ? inkPrimary : (isHovered ? inkPrimary.opacity(0.90) : inkSecondary))
            .padding(.horizontal, 9.5)
            .frame(height: 30)
            .background(
                Capsule()
                    .fill(isSelected ? activeColor.opacity(0.20) : Color.clear)
                    .overlay(
                        Capsule()
                            .stroke(isSelected ? activeColor.opacity(0.45) : Color.clear, lineWidth: 0.75)
                    )
            )
            .contentShape(Capsule())
        }
        .buttonStyle(.plain)
        .onHover { h in
            viewModel.hoveredFilter = h ? filter : (viewModel.hoveredFilter == filter ? nil : viewModel.hoveredFilter)
        }
        .accessibilityLabel("\(filter.label) notifications, \(count) items")
        .accessibilityAddTraits(isSelected ? [.isSelected] : [])
    }

    private func notificationCard(_ item: PhoneNotification) -> some View {
        let tint = notificationTint(item.kind)
        let isHovered = viewModel.hoveredCardId == item.id
        let isCopied = viewModel.recentlyCopiedId == item.id
        let dragOffset: CGFloat = (viewModel.swipingCardId == item.id) ? viewModel.swipingCardOffset : 0
        let revealProgress = min(1.0, max(0.0, -dragOffset / 92.0))

        let safeApp = displaySafeText(item.appName)
        let safeTitle = displaySafeText(item.title)
        let safeBody = displaySafeText(item.text)
        let safeSub = item.subText.map(displaySafeText)

        let dismissHelpText = item.canDismiss ? "Dismiss on Mac & Phone" : "Dismiss on Mac"
        let swipeDismissLabel = item.canDismiss ? "Dismiss on Phone" : "Dismiss on Mac"

        return ZStack(alignment: .trailing) {
            // Swipe-to-dismiss revealed channel underneath card
            if dragOffset < -4 {
                HStack(spacing: 6) {
                    Spacer()
                    Image(systemName: "xmark.circle.fill")
                        .font(.system(size: 14, weight: .bold))
                    Text(swipeDismissLabel)
                        .font(.system(size: 11.5, weight: .bold))
                }
                .foregroundStyle(inkPrimary.opacity(0.45 + 0.55 * revealProgress))
                .padding(.trailing, 18)
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .background(
                    RoundedRectangle(cornerRadius: 16, style: .continuous)
                        .fill(roseAccent.opacity(0.22 + 0.28 * revealProgress))
                )
            }

            HStack(alignment: .top, spacing: 13) {
                // App category badge (36×36pt, zero emoji)
                ZStack {
                    RoundedRectangle(cornerRadius: 11, style: .continuous)
                        .fill(tint.opacity(0.16))
                        .frame(width: 36, height: 36)
                        .overlay(
                            RoundedRectangle(cornerRadius: 11, style: .continuous)
                                .stroke(tint.opacity(0.32), lineWidth: 0.75)
                        )
                    Image(systemName: notificationSymbol(for: item))
                        .font(.system(size: 14.5, weight: .semibold))
                        .foregroundStyle(tint)
                }
                .padding(.top, 2)

                // Notification copy & optional luminous 2FA OTP pill
                VStack(alignment: .leading, spacing: 4) {
                    HStack(spacing: 6) {
                        Text(safeApp.uppercased())
                            .font(.system(size: 9.8, weight: .bold, design: .rounded))
                            .tracking(0.75)
                            .foregroundStyle(tint)
                            .lineLimit(1)

                        if let safeSub, !safeSub.isEmpty {
                            Text("·")
                                .font(.system(size: 10, weight: .bold))
                                .foregroundStyle(inkTertiary)
                            Text(safeSub)
                                .font(.system(size: 10.5, weight: .medium))
                                .foregroundStyle(inkTertiary)
                                .lineLimit(1)
                                .truncationMode(.tail)
                        }

                        Spacer(minLength: 6)

                        Text(relativeTimestamp(ms: item.timestampMs))
                            .font(.system(size: 10.5, weight: .medium, design: .rounded).monospacedDigit())
                            .foregroundStyle(inkTertiary)
                    }

                    if !safeTitle.isEmpty {
                        Text(safeTitle)
                            .font(.system(size: 13.5, weight: .semibold))
                            .foregroundStyle(inkPrimary)
                            .lineLimit(1)
                            .truncationMode(.tail)
                    }

                    if !safeBody.isEmpty {
                        Text(safeBody)
                            .font(.system(size: 12.2, weight: .regular))
                            .foregroundStyle(inkSecondary)
                            .lineSpacing(2)
                            .lineLimit(2)
                            .truncationMode(.tail)
                    }

                    if let otpDisplay = item.formattedOtpCode, let rawOtp = item.otpCode {
                        Button {
                            NSHapticFeedbackManager.defaultPerformer.perform(.levelChange, performanceTime: .now)
                            coordinator.copyToPasteboard(rawOtp)
                            withAnimation(playfulSpring) {
                                viewModel.flashCopied(id: item.id, feedbackText: "2FA code \(otpDisplay) copied")
                            }
                        } label: {
                            HStack(spacing: 7) {
                                Image(systemName: isCopied ? "checkmark.circle.fill" : "key.fill")
                                    .font(.system(size: 11, weight: .bold))
                                    .foregroundStyle(isCopied ? mintAccent : amberAccent)

                                Text(displaySafeText(otpDisplay))
                                    .font(.system(size: 15.5, weight: .bold, design: .monospaced))
                                    .tracking(0.6)
                                    .foregroundStyle(inkPrimary)
                            }
                            .padding(.horizontal, 11)
                            .padding(.vertical, 5.5)
                            .background(
                                Capsule()
                                    .fill((isCopied ? mintAccent : amberAccent).opacity(0.15))
                                    .overlay(
                                        Capsule()
                                            .stroke((isCopied ? mintAccent : amberAccent).opacity(0.40), lineWidth: 0.85)
                                    )
                            )
                        }
                        .buttonStyle(.plain)
                        .padding(.top, 4)
                        .accessibilityLabel("Copy verification code \(otpDisplay)")
                    }
                }

                // Trailing 1-click Copy & 2-Way Dismiss actions (44pt comfortable hit zones)
                HStack(spacing: 4) {
                    let copyHover = viewModel.hoveredCopyId == item.id
                    Button {
                        NSHapticFeedbackManager.defaultPerformer.perform(.alignment, performanceTime: .now)
                        coordinator.copyToPasteboard(item.copyableText)
                        withAnimation(playfulSpring) {
                            viewModel.flashCopied(
                                id: item.id,
                                feedbackText: item.isOtp ? "2FA code copied" : "Copied to clipboard"
                            )
                        }
                    } label: {
                        HStack(spacing: 4) {
                            Image(systemName: isCopied ? "checkmark" : "doc.on.doc")
                                .font(.system(size: 10.5, weight: .bold))
                            Text(isCopied ? "Copied" : "Copy")
                                .font(.system(size: 11, weight: .bold))
                        }
                        .foregroundStyle(isCopied ? Color.black.opacity(0.88) : (copyHover ? inkPrimary : tint))
                        .padding(.horizontal, 10)
                        .frame(height: 30)
                        .background(
                            Capsule()
                                .fill(isCopied ? mintAccent : tint.opacity(copyHover ? 0.24 : 0.14))
                                .overlay(
                                    Capsule()
                                        .stroke(isCopied ? Color.clear : tint.opacity(0.32), lineWidth: 0.7)
                                )
                        )
                        .scaleEffect(isCopied && !reduceMotion ? 1.04 : 1.0)
                        .frame(minHeight: 44)
                        .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    .onHover { h in
                        viewModel.hoveredCopyId = h ? item.id : (viewModel.hoveredCopyId == item.id ? nil : viewModel.hoveredCopyId)
                    }
                    .help("Copy text")
                    .accessibilityLabel("Copy \(safeApp) notification")

                    let dismissHover = viewModel.hoveredDismissId == item.id
                    Button {
                        NSHapticFeedbackManager.defaultPerformer.perform(.alignment, performanceTime: .now)
                        withAnimation(smoothSpring) {
                            notificationStore.dismiss(id: item.id)
                        }
                    } label: {
                        Image(systemName: "xmark")
                            .font(.system(size: 10.5, weight: .bold))
                            .foregroundStyle(dismissHover ? inkPrimary : inkTertiary)
                            .frame(width: 28, height: 28)
                            .background(
                                Circle()
                                    .fill(dismissHover ? roseAccent.opacity(0.24) : plateColor.opacity(0.75))
                                    .overlay(
                                        Circle()
                                            .stroke((dismissHover ? roseAccent : rimTint).opacity(dismissHover ? 0.45 : 0.12), lineWidth: 0.7)
                                    )
                            )
                            .frame(width: 36, height: 44)
                            .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                    .onHover { h in
                        viewModel.hoveredDismissId = h ? item.id : (viewModel.hoveredDismissId == item.id ? nil : viewModel.hoveredDismissId)
                    }
                    .help(dismissHelpText)
                    .accessibilityLabel("Dismiss \(safeApp) notification \(item.canDismiss ? "on Mac and phone" : "on Mac")")
                }
            }
            .padding(.horizontal, 15)
            .padding(.vertical, 13)
            .background(
                RoundedRectangle(cornerRadius: 16, style: .continuous)
                    .fill(isHovered ? plateHover.opacity(0.92) : plateColor.opacity(0.78))
                    .overlay(
                        RoundedRectangle(cornerRadius: 16, style: .continuous)
                            .stroke(
                                LinearGradient(
                                    colors: [
                                        (item.isOtp ? amberAccent : rimTint).opacity(isHovered ? 0.28 : (item.isOtp ? 0.24 : 0.14)),
                                        rimTint.opacity(0.05)
                                    ],
                                    startPoint: .top,
                                    endPoint: .bottom
                                ),
                                lineWidth: 0.85
                            )
                    )
            )
            .offset(x: dragOffset)
            .gesture(
                DragGesture(minimumDistance: 14)
                    .onChanged { value in
                        // Only engage horizontal left-swipe; never fight vertical scrolling!
                        guard abs(value.translation.width) > abs(value.translation.height) * 1.35 else { return }
                        let clamped = min(0, max(-132, value.translation.width))
                        viewModel.swipingCardId = item.id
                        viewModel.swipingCardOffset = clamped
                        let crossed = clamped <= -84
                        if crossed != viewModel.swipeCrossedDetent {
                            viewModel.swipeCrossedDetent = crossed
                            NSHapticFeedbackManager.defaultPerformer.perform(.alignment, performanceTime: .now)
                        }
                    }
                    .onEnded { value in
                        guard viewModel.swipingCardId == item.id else { return }
                        let projected = value.predictedEndTranslation.width
                        let shouldDismiss = viewModel.swipingCardOffset <= -84 || projected <= -150
                        viewModel.swipeCrossedDetent = false
                        if shouldDismiss {
                            NSHapticFeedbackManager.defaultPerformer.perform(.levelChange, performanceTime: .now)
                            withAnimation(smoothSpring) {
                                viewModel.swipingCardId = nil
                                viewModel.swipingCardOffset = 0
                                notificationStore.dismiss(id: item.id)
                            }
                        } else {
                            withAnimation(heavySpring) {
                                viewModel.swipingCardId = nil
                                viewModel.swipingCardOffset = 0
                            }
                        }
                    }
            )
        }
        .clipShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
        .onHover { h in
            viewModel.hoveredCardId = h ? item.id : (viewModel.hoveredCardId == item.id ? nil : viewModel.hoveredCardId)
        }
    }

    @ViewBuilder
    private var notificationsEmptyState: some View {
        let hasUnfilteredItems = !notificationStore.notifications.isEmpty
        if hasUnfilteredItems {
            // Search or category filter matched 0 items
            craftedEmptyCard(
                symbol: "magnifyingglass",
                tint: roseAccent,
                title: "No matching alerts",
                subtitle: "Try a different search term or return to All notifications.",
                ctaLabel: "Reset Filters",
                ctaTint: plateHover,
                ctaForeground: inkPrimary
            ) {
                withAnimation(snappySpring) {
                    notificationStore.selectedFilter = .all
                    notificationStore.searchQuery = ""
                }
            }
        } else if readiness.isBlocked {
            // Truthful radio/permission blocked empty state (NEVER says "Waiting")
            craftedEmptyCard(
                symbol: actionSymbol(readiness.action),
                tint: amberAccent,
                title: readiness.title,
                subtitle: readiness.subtitle,
                ctaLabel: readiness.ctaLabel,
                ctaTint: amberAccent,
                ctaForeground: Color.black.opacity(0.90)
            ) {
                onReadinessAction(readiness.action)
            }
        } else if !coordinator.isConnected {
            // Radios ON, waiting for nearby phone
            craftedEmptyBrandCard(
                title: "Waiting for your phone",
                subtitle: "Keep Continuity nearby — active phone messages and 2FA codes sync here automatically.",
                ctaLabel: "Reconnect",
                action: { coordinator.rescanNow() }
            )
        } else if !viewModel.phoneNotificationAccessGranted {
            // Connected, but Android Notification Access not granted
            craftedEmptyCard(
                symbol: "bell.slash.fill",
                tint: amberAccent,
                title: "Enable Notification Access on your phone",
                subtitle: "Open Continuity on your phone → Settings → Notification Access to mirror messages and 2FA codes live.",
                ctaLabel: "How to Enable",
                ctaTint: amberAccent,
                ctaForeground: Color.black.opacity(0.90)
            ) {
                onReadinessAction(.openNotificationAccess)
            }
        } else if !viewModel.phoneNotificationSyncEnabled {
            // Connected with access granted, but user switched Phone Notifications OFF on phone
            craftedEmptyCard(
                symbol: "bell.badge.slash.fill",
                tint: roseAccent,
                title: "Phone Notifications turned off",
                subtitle: "Turn on Phone Notifications in Continuity Settings on your phone to mirror alerts live.",
                ctaLabel: nil,
                ctaTint: roseAccent,
                ctaForeground: Color.black
            ) {}
        } else {
            // Connected & all caught up!
            craftedEmptyCard(
                symbol: "checkmark.seal.fill",
                tint: mintAccent,
                title: "All caught up",
                subtitle: "New phone messages, app alerts, and 2FA codes appear here live.",
                ctaLabel: nil,
                ctaTint: mintAccent,
                ctaForeground: Color.black
            ) {}
        }
    }

    // MARK: - 4. Tab 2: Clipboard Stage

    private var clipboardStage: some View {
        VStack(spacing: 0) {
            glassSearchField(
                placeholder: "Search synced clips, links & 2FA codes…",
                text: Binding(
                    get: { viewModel.clipboardSearchQuery },
                    set: { viewModel.clipboardSearchQuery = $0 }
                )
            )
            .padding(.horizontal, 24)
            .padding(.bottom, 14)

            let items = clipboardItems
            if items.isEmpty {
                let filtering = !viewModel.clipboardSearchQuery.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
                craftedEmptyCard(
                    symbol: filtering ? "magnifyingglass" : "doc.on.clipboard.fill",
                    tint: roseAccent,
                    title: filtering ? "No matching clips" : "Universal Clipboard is ready",
                    subtitle: filtering
                        ? "No synced clipboard items match your search."
                        : "Copy text, links, or 2FA codes on Mac or phone — they land here automatically.",
                    ctaLabel: filtering ? "Clear Search" : nil,
                    ctaTint: plateHover,
                    ctaForeground: inkPrimary
                ) {
                    viewModel.clipboardSearchQuery = ""
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
            } else {
                ScrollView(.vertical, showsIndicators: false) {
                    LazyVStack(spacing: 10) {
                        ForEach(items) { item in
                            clipboardRow(item)
                        }
                    }
                    .padding(.horizontal, 24)
                    .padding(.top, 2)
                    .padding(.bottom, 56)
                }
            }
        }
    }

    private func clipboardRow(_ item: BridgeActivity) -> some View {
        let rowKey = item.id.uuidString
        let isOtp = item.kind == .otp
        let isUrl = item.title.localizedCaseInsensitiveContains("URL") || (item.copyableText?.hasPrefix("http") == true)
        let tint: Color = isOtp ? amberAccent : (isUrl ? cyanAccent : roseAccent)
        let symbol: String = isOtp ? "key.fill" : (isUrl ? "link" : "doc.on.clipboard.fill")
        let isHovered = viewModel.hoveredCardId == rowKey
        let isCopied = viewModel.recentlyCopiedId == rowKey
        let copyText = item.copyableText ?? item.subtitle

        let directionTag: String = {
            if isOtp { return "2FA CODE" }
            if item.title.localizedCaseInsensitiveContains("Sent") { return "SENT TO PHONE" }
            return isUrl ? "LINK FROM PHONE" : "FROM PHONE"
        }()

        return HStack(spacing: 13) {
            ZStack {
                RoundedRectangle(cornerRadius: 11, style: .continuous)
                    .fill(tint.opacity(0.16))
                    .frame(width: 36, height: 36)
                    .overlay(
                        RoundedRectangle(cornerRadius: 11, style: .continuous)
                            .stroke(tint.opacity(0.32), lineWidth: 0.75)
                    )
                Image(systemName: symbol)
                    .font(.system(size: 14, weight: .semibold))
                    .foregroundStyle(tint)
            }

            VStack(alignment: .leading, spacing: 3) {
                HStack(spacing: 6) {
                    Text(directionTag)
                        .font(.system(size: 9.5, weight: .bold, design: .rounded))
                        .tracking(0.75)
                        .foregroundStyle(tint)

                    Spacer(minLength: 4)

                    Text(relativeDateString(item.timestamp))
                        .font(.system(size: 10.5, weight: .medium, design: .rounded).monospacedDigit())
                        .foregroundStyle(inkTertiary)
                }

                Text(displaySafeText(isOtp ? item.title : copyText))
                    .font(
                        isOtp
                            ? .system(size: 15, weight: .bold, design: .monospaced)
                            : .system(size: 13, weight: .medium)
                    )
                    .foregroundStyle(inkPrimary)
                    .lineLimit(2)
                    .truncationMode(.tail)

                if isOtp && !item.subtitle.isEmpty {
                    Text(displaySafeText(item.subtitle))
                        .font(.system(size: 11.5, weight: .regular))
                        .foregroundStyle(inkSecondary)
                        .lineLimit(1)
                }
            }

            Button {
                NSHapticFeedbackManager.defaultPerformer.perform(.alignment, performanceTime: .now)
                coordinator.copyToPasteboard(copyText)
                withAnimation(playfulSpring) {
                    viewModel.flashCopied(id: rowKey, feedbackText: "Copied to clipboard")
                }
            } label: {
                HStack(spacing: 4) {
                    Image(systemName: isCopied ? "checkmark" : "doc.on.doc")
                        .font(.system(size: 10.5, weight: .bold))
                    Text(isCopied ? "Copied" : "Copy")
                        .font(.system(size: 11.5, weight: .bold))
                }
                .foregroundStyle(isCopied ? Color.black.opacity(0.88) : tint)
                .padding(.horizontal, 12)
                .frame(height: 32)
                .background(
                    Capsule()
                        .fill(isCopied ? mintAccent : tint.opacity(0.15))
                        .overlay(
                            Capsule()
                                .stroke(isCopied ? Color.clear : tint.opacity(0.32), lineWidth: 0.7)
                        )
                )
                .frame(minHeight: 44)
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityLabel("Copy clipboard item")
        }
        .padding(.horizontal, 15)
        .padding(.vertical, 12)
        .background(
            RoundedRectangle(cornerRadius: 15, style: .continuous)
                .fill(isHovered ? plateHover.opacity(0.92) : plateColor.opacity(0.76))
                .overlay(
                    RoundedRectangle(cornerRadius: 15, style: .continuous)
                        .stroke(rimTint.opacity(isHovered ? 0.22 : 0.12), lineWidth: 0.8)
                )
        )
        .onHover { h in
            viewModel.hoveredCardId = h ? rowKey : (viewModel.hoveredCardId == rowKey ? nil : viewModel.hoveredCardId)
        }
    }

    // MARK: - 5. Tab 3: Transfers Stage

    private var transfersStage: some View {
        VStack(spacing: 0) {
            if let activeName = coordinator.activeTransferFileName {
                activeTransferBanner(
                    fileName: activeName,
                    completed: coordinator.activeTransferCompleted,
                    savedURL: coordinator.activeTransferSavedURL
                )
                .padding(.horizontal, 24)
                .padding(.bottom, 14)
                .transition(reduceMotion ? .opacity : .move(edge: .top).combined(with: .opacity))
            }

            if !coordinator.activities.filter({ $0.kind == .file }).isEmpty {
                glassSearchField(
                    placeholder: "Search saved files…",
                    text: Binding(
                        get: { viewModel.transfersSearchQuery },
                        set: { viewModel.transfersSearchQuery = $0 }
                    )
                )
                .padding(.horizontal, 24)
                .padding(.bottom, 14)
            }

            let items = transferItems
            if items.isEmpty && coordinator.activeTransferFileName == nil {
                let filtering = !viewModel.transfersSearchQuery.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
                craftedEmptyCard(
                    symbol: filtering ? "magnifyingglass" : "arrow.down.circle.fill",
                    tint: cyanAccent,
                    title: filtering ? "No matching files" : "Ready to beam files",
                    subtitle: filtering
                        ? "No transferred files match your search."
                        : "Send photos, videos, or docs from Continuity on your phone — they save straight to Downloads.",
                    ctaLabel: filtering ? "Clear Search" : "Open Downloads",
                    ctaTint: plateHover,
                    ctaForeground: inkPrimary
                ) {
                    if filtering {
                        viewModel.transfersSearchQuery = ""
                    } else if let downloads = FileManager.default.urls(for: .downloadsDirectory, in: .userDomainMask).first {
                        NSWorkspace.shared.open(downloads)
                    }
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
            } else {
                ScrollView(.vertical, showsIndicators: false) {
                    LazyVStack(spacing: 10) {
                        ForEach(items) { item in
                            transferRow(item)
                        }
                    }
                    .padding(.horizontal, 24)
                    .padding(.top, 2)
                    .padding(.bottom, 56)
                }
            }
        }
    }

    private func activeTransferBanner(fileName: String, completed: Bool, savedURL: URL?) -> some View {
        let tint = completed ? mintAccent : cyanAccent

        return HStack(spacing: 13) {
            ZStack {
                Circle()
                    .fill(tint.opacity(0.18))
                    .frame(width: 38, height: 38)
                Image(systemName: completed ? "checkmark.circle.fill" : "arrow.down.circle.fill")
                    .font(.system(size: 16, weight: .bold))
                    .foregroundStyle(tint)
            }

            VStack(alignment: .leading, spacing: 2.5) {
                Text(completed ? "BEAM COMPLETE" : "BEAMING OVER LOCAL LAN")
                    .font(.system(size: 9.5, weight: .bold, design: .rounded))
                    .tracking(0.8)
                    .foregroundStyle(tint)
                Text(displaySafeText(fileName))
                    .font(.system(size: 14, weight: .semibold))
                    .foregroundStyle(inkPrimary)
                    .lineLimit(1)
                    .truncationMode(.middle)
                Text(completed ? "Saved safely to Downloads" : "Encrypted AES-GCM transfer in progress…")
                    .font(.system(size: 11.5, weight: .regular))
                    .foregroundStyle(inkSecondary)
            }

            Spacer(minLength: 8)

            if completed, let savedURL {
                Button {
                    NSHapticFeedbackManager.defaultPerformer.perform(.alignment, performanceTime: .now)
                    coordinator.revealFile(savedURL)
                } label: {
                    HStack(spacing: 5) {
                        Image(systemName: "folder.fill")
                            .font(.system(size: 11, weight: .bold))
                        Text("Show in Finder")
                            .font(.system(size: 11.5, weight: .bold))
                    }
                    .foregroundStyle(Color.black.opacity(0.90))
                    .padding(.horizontal, 13)
                    .frame(height: 34)
                    .background(mintAccent, in: Capsule())
                }
                .buttonStyle(.plain)
            } else if !completed {
                HStack(spacing: 6) {
                    if !reduceMotion && viewModel.isHubActive {
                        HubBeamChevrons(color: cyanAccent)
                    } else {
                        Circle()
                            .fill(cyanAccent)
                            .frame(width: 6, height: 6)
                    }
                    Text("LIVE")
                        .font(.system(size: 9.5, weight: .bold, design: .monospaced))
                        .tracking(0.6)
                        .foregroundStyle(cyanAccent)
                }
                .padding(.horizontal, 10)
                .padding(.vertical, 5)
                .background(
                    Capsule()
                        .fill(cyanAccent.opacity(0.14))
                        .overlay(Capsule().stroke(cyanAccent.opacity(0.32), lineWidth: 0.7))
                )
            }
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 13)
        .background(
            RoundedRectangle(cornerRadius: 16, style: .continuous)
                .fill(plateColor.opacity(0.86))
        )
        .overlay(
            Group {
                if !completed && !reduceMotion && viewModel.isHubActive {
                    HubSweepingBorder(cornerRadius: 16, accent: cyanAccent)
                } else {
                    RoundedRectangle(cornerRadius: 16, style: .continuous)
                        .stroke(tint.opacity(0.48), lineWidth: 1.0)
                }
            }
        )
    }

    private func transferRow(_ item: BridgeActivity) -> some View {
        let rowKey = item.id.uuidString
        let isHovered = viewModel.hoveredCardId == rowKey
        let hasFile = item.fileURL != nil
        let tint = hasFile ? cyanAccent : amberAccent
        let fileName = item.fileURL?.lastPathComponent ?? item.title

        return HStack(spacing: 13) {
            ZStack {
                RoundedRectangle(cornerRadius: 11, style: .continuous)
                    .fill(tint.opacity(0.16))
                    .frame(width: 36, height: 36)
                    .overlay(
                        RoundedRectangle(cornerRadius: 11, style: .continuous)
                            .stroke(tint.opacity(0.32), lineWidth: 0.75)
                    )
                Image(systemName: fileSymbol(for: fileName, failed: !hasFile))
                    .font(.system(size: 14.5, weight: .semibold))
                    .foregroundStyle(tint)
            }

            VStack(alignment: .leading, spacing: 2.5) {
                Text(displaySafeText(fileName))
                    .font(.system(size: 13.5, weight: .semibold))
                    .foregroundStyle(inkPrimary)
                    .lineLimit(1)
                    .truncationMode(.middle)

                HStack(spacing: 6) {
                    Text(displaySafeText(item.subtitle == "Downloads · Click Show" ? "Saved in Downloads" : item.subtitle))
                        .font(.system(size: 11.5, weight: .regular))
                        .foregroundStyle(inkSecondary)
                        .lineLimit(1)
                    Text("·")
                        .foregroundStyle(inkTertiary)
                    Text(relativeDateString(item.timestamp))
                        .font(.system(size: 10.5, weight: .medium, design: .rounded).monospacedDigit())
                        .foregroundStyle(inkTertiary)
                }
            }

            Spacer(minLength: 8)

            if let fileURL = item.fileURL {
                Button {
                    NSHapticFeedbackManager.defaultPerformer.perform(.alignment, performanceTime: .now)
                    coordinator.revealFile(fileURL)
                } label: {
                    HStack(spacing: 5) {
                        Image(systemName: "magnifyingglass")
                            .font(.system(size: 10.5, weight: .bold))
                        Text("Show in Finder")
                            .font(.system(size: 11.5, weight: .bold))
                    }
                    .foregroundStyle(Color.black.opacity(0.88))
                    .padding(.horizontal, 12)
                    .frame(height: 32)
                    .background(cyanAccent, in: Capsule())
                    .frame(minHeight: 44)
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .accessibilityLabel("Show \(displaySafeText(fileName)) in Finder")
            }
        }
        .padding(.horizontal, 15)
        .padding(.vertical, 12)
        .background(
            RoundedRectangle(cornerRadius: 15, style: .continuous)
                .fill(isHovered ? plateHover.opacity(0.92) : plateColor.opacity(0.76))
                .overlay(
                    RoundedRectangle(cornerRadius: 15, style: .continuous)
                        .stroke(rimTint.opacity(isHovered ? 0.22 : 0.12), lineWidth: 0.8)
                )
        )
        .onHover { h in
            viewModel.hoveredCardId = h ? rowKey : (viewModel.hoveredCardId == rowKey ? nil : viewModel.hoveredCardId)
        }
    }

    // MARK: - 6. Reusable Studio Primitives

    private func glassSearchField(placeholder: String, text: Binding<String>) -> some View {
        HStack(spacing: 8) {
            Image(systemName: "magnifyingglass")
                .font(.system(size: 12, weight: .semibold))
                .foregroundStyle(inkTertiary)

            TextField("", text: text, prompt: Text(placeholder).foregroundStyle(inkTertiary))
                .textFieldStyle(.plain)
                .font(.system(size: 12.5, weight: .medium))
                .foregroundStyle(inkPrimary)

            if !text.wrappedValue.isEmpty {
                Button {
                    NSHapticFeedbackManager.defaultPerformer.perform(.alignment, performanceTime: .now)
                    text.wrappedValue = ""
                } label: {
                    Image(systemName: "xmark.circle.fill")
                        .font(.system(size: 12.5, weight: .semibold))
                        .foregroundStyle(inkTertiary)
                }
                .buttonStyle(.plain)
                .accessibilityLabel("Clear search")
            }
        }
        .padding(.horizontal, 12)
        .frame(minWidth: 130, maxWidth: .infinity)
        .frame(height: 37)
        .background(
            RoundedRectangle(cornerRadius: 11, style: .continuous)
                .fill(recessedColor.opacity(0.88))
                .overlay(
                    RoundedRectangle(cornerRadius: 11, style: .continuous)
                        .stroke(rimTint.opacity(0.11), lineWidth: 0.75)
                )
        )
    }

    private func craftedEmptyCard(
        symbol: String,
        tint: Color,
        title: String,
        subtitle: String,
        ctaLabel: String?,
        ctaTint: Color,
        ctaForeground: Color,
        action: @escaping () -> Void
    ) -> some View {
        VStack(spacing: 14) {
            ZStack {
                Circle()
                    .fill(tint.opacity(0.12))
                    .frame(width: 68, height: 68)
                Circle()
                    .fill(plateColor.opacity(0.92))
                    .frame(width: 52, height: 52)
                    .overlay(
                        Circle()
                            .stroke(tint.opacity(0.36), lineWidth: 0.9)
                    )
                Image(systemName: symbol)
                    .font(.system(size: 20, weight: .semibold))
                    .foregroundStyle(tint)
            }

            VStack(spacing: 5) {
                Text(title)
                    .font(.system(size: 16, weight: .bold, design: .rounded))
                    .foregroundStyle(inkPrimary)
                    .multilineTextAlignment(.center)

                Text(subtitle)
                    .font(.system(size: 12.5, weight: .regular))
                    .foregroundStyle(inkSecondary)
                    .multilineTextAlignment(.center)
                    .lineSpacing(2.5)
                    .frame(maxWidth: 340)
            }

            if let ctaLabel, !ctaLabel.isEmpty {
                Button {
                    NSHapticFeedbackManager.defaultPerformer.perform(.alignment, performanceTime: .now)
                    action()
                } label: {
                    Text(ctaLabel)
                        .font(.system(size: 12.5, weight: .bold))
                        .foregroundStyle(ctaForeground)
                        .padding(.horizontal, 18)
                        .frame(height: 36)
                        .background(
                            Capsule()
                                .fill(ctaTint)
                                .overlay(
                                    Capsule()
                                        .stroke(rimTint.opacity(0.16), lineWidth: 0.7)
                                )
                        )
                }
                .buttonStyle(.plain)
                .padding(.top, 2)
            }
        }
        .padding(.horizontal, 28)
        .padding(.bottom, 28)
    }

    private func craftedEmptyBrandCard(
        title: String,
        subtitle: String,
        ctaLabel: String,
        action: @escaping () -> Void
    ) -> some View {
        VStack(spacing: 14) {
            ZStack {
                Circle()
                    .fill(roseAccent.opacity(0.10))
                    .frame(width: 72, height: 72)
                Circle()
                    .fill(plateColor.opacity(0.92))
                    .frame(width: 56, height: 56)
                    .overlay(
                        Circle()
                            .stroke(rimTint.opacity(0.18), lineWidth: 0.9)
                    )
                ContinuityBrandMark(
                    leftColor: ceramicTop,
                    rightColor: roseAccent,
                    connected: false,
                    pulsing: viewModel.isHubActive && !reduceMotion
                )
                .frame(width: 30, height: 18)
            }

            VStack(spacing: 5) {
                Text(title)
                    .font(.system(size: 16, weight: .bold, design: .rounded))
                    .foregroundStyle(inkPrimary)

                Text(subtitle)
                    .font(.system(size: 12.5, weight: .regular))
                    .foregroundStyle(inkSecondary)
                    .multilineTextAlignment(.center)
                    .lineSpacing(2.5)
                    .frame(maxWidth: 340)
            }

            Button {
                NSHapticFeedbackManager.defaultPerformer.perform(.alignment, performanceTime: .now)
                action()
            } label: {
                HStack(spacing: 6) {
                    Image(systemName: "arrow.clockwise")
                        .font(.system(size: 11.5, weight: .bold))
                    Text(ctaLabel)
                        .font(.system(size: 12.5, weight: .bold))
                }
                .foregroundStyle(inkPrimary)
                .padding(.horizontal, 18)
                .frame(height: 36)
                .background(
                    Capsule()
                        .fill(plateHover)
                        .overlay(Capsule().stroke(rimTint.opacity(0.18), lineWidth: 0.75))
                )
            }
            .buttonStyle(.plain)
            .padding(.top, 2)
        }
        .padding(.horizontal, 28)
        .padding(.bottom, 28)
    }

    private func hubToastPill(message: String, isError: Bool) -> some View {
        let accent = isError ? amberAccent : mintAccent
        return HStack(spacing: 7) {
            Image(systemName: isError ? "exclamationmark.circle.fill" : "checkmark.circle.fill")
                .font(.system(size: 12, weight: .bold))
                .foregroundStyle(accent)
            Text(message)
                .font(.system(size: 12, weight: .semibold))
                .foregroundStyle(inkPrimary)
                .lineLimit(1)
        }
        .padding(.horizontal, 14)
        .padding(.vertical, 8)
        .background(
            Capsule()
                .fill(Color(red: 0.08, green: 0.06, blue: 0.075).opacity(0.96))
                .overlay(Capsule().stroke(accent.opacity(0.45), lineWidth: 0.9))
        )
        .shadow(color: Color.black.opacity(0.48), radius: 14, y: 6)
    }

    // MARK: - Formatting, Sanitization & Semantics

    private func notificationTint(_ kind: PhoneNotificationKind) -> Color {
        switch kind {
        case .message: return mintAccent
        case .otp: return amberAccent
        case .general: return roseAccent
        }
    }

    private func notificationSymbol(for item: PhoneNotification) -> String {
        if item.isOtp { return "key.fill" }
        if item.isMessage { return "message.fill" }
        let pkg = item.packageName.lowercased()
        let cat = (item.category ?? "").lowercased()
        if cat == "email" || pkg.contains("mail") || pkg.contains("gmail") || pkg.contains("outlook") {
            return "envelope.fill"
        }
        if cat == "call" || pkg.contains("dialer") || pkg.contains("phone") {
            return "phone.fill"
        }
        if cat == "event" || cat == "reminder" || pkg.contains("calendar") {
            return "calendar"
        }
        return "bell.badge.fill"
    }

    private func fileSymbol(for name: String, failed: Bool) -> String {
        if failed { return "exclamationmark.triangle.fill" }
        let ext = (name as NSString).pathExtension.lowercased()
        switch ext {
        case "png", "jpg", "jpeg", "heic", "webp", "gif":
            return "photo.fill"
        case "mp4", "mov", "m4v", "mkv":
            return "film.fill"
        case "pdf", "doc", "docx", "txt", "md", "rtf":
            return "doc.text.fill"
        case "zip", "tar", "gz", "7z":
            return "archivebox.fill"
        default:
            return "arrow.down.doc.fill"
        }
    }

    private func actionSymbol(_ action: ReadinessAction) -> String {
        switch action {
        case .openAppSettings: return "lock.shield.fill"
        case .openConnectivitySettings: return "antenna.radiowaves.left.and.right.slash"
        case .enableBluetooth: return "bolt.horizontal.circle.fill"
        case .enableWifi: return "wifi.slash"
        case .openNotificationAccess: return "bell.slash.fill"
        case .rescan: return "arrow.clockwise"
        case .none: return "sparkles"
        }
    }

    private func relativeTimestamp(ms: Int64) -> String {
        guard ms > 0 else { return "now" }
        let date = Date(timeIntervalSince1970: TimeInterval(ms) / 1000.0)
        return relativeDateString(date)
    }

    private func relativeDateString(_ date: Date) -> String {
        let elapsed = max(0, Int(Date().timeIntervalSince(date)))
        if elapsed < 45 { return "now" }
        if elapsed < 3600 { return "\(elapsed / 60)m" }
        if elapsed < 86_400 { return "\(elapsed / 3600)h" }
        return "\(elapsed / 86_400)d"
    }

    /// Defense-in-depth display filter stripping BiDi override/isolate and C1 control scalars
    /// so malformed Unicode/RTL notifications can never visually scramble OTP digits or timestamps.
    private func displaySafeText(_ raw: String) -> String {
        guard !raw.isEmpty else { return "" }
        var out = String.UnicodeScalarView()
        out.reserveCapacity(raw.unicodeScalars.count)
        for s in raw.unicodeScalars {
            let v = s.value
            if (0x202A...0x202E).contains(v)
                || (0x2066...0x2069).contains(v)
                || (0x0080...0x009F).contains(v)
                || v == 0x200E
                || v == 0x200F
                || v == 0xFEFF {
                continue
            }
            out.append(s)
        }
        return String(out)
    }
}

// MARK: - GPU-Composited Ambient Motion Primitives (Reduced-Motion Safe)

private struct HubSweepingBorder: View {
    let cornerRadius: CGFloat
    let accent: Color

    var body: some View {
        TimelineView(.animation) { ctx in
            let angle = (ctx.date.timeIntervalSinceReferenceDate.truncatingRemainder(dividingBy: 2.0)) * 180.0
            RoundedRectangle(cornerRadius: cornerRadius, style: .continuous)
                .strokeBorder(
                    AngularGradient(
                        gradient: Gradient(colors: [
                            accent.opacity(0.10),
                            accent.opacity(0.95),
                            Color.white.opacity(0.78),
                            accent.opacity(0.10)
                        ]),
                        center: .center,
                        angle: .degrees(angle)
                    ),
                    lineWidth: 1.5
                )
        }
    }
}

private struct HubBeamChevrons: View {
    let color: Color

    var body: some View {
        TimelineView(.animation) { ctx in
            let phase = (ctx.date.timeIntervalSinceReferenceDate * 2.4).truncatingRemainder(dividingBy: 3.0)
            HStack(spacing: 2) {
                ForEach(0..<3, id: \.self) { idx in
                    let dist = abs(phase - Double(idx))
                    let opacity = max(0.22, 1.0 - dist * 0.65)
                    Image(systemName: "chevron.right")
                        .font(.system(size: 10, weight: .bold))
                        .foregroundStyle(color.opacity(opacity))
                }
            }
        }
    }
}
