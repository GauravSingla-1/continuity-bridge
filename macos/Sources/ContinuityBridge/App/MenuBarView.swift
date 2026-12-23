import AppKit
import ContinuityBridgeCore
@preconcurrency import CoreBluetooth
import SwiftUI

/// Scroll-safe, 3-zone tactile anodized transceiver deck for the macOS menu bar.
/// - Pinned top bar (unified ContinuityBridge mark + live transport + battery) never clips off-screen.
/// - Smooth `ScrollView` middle deck lets you scroll freely up & down across all controls, activity history, and settings.
/// - Pinned footer keeps Activity, Settings, and Quit anchored cleanly.
/// - Zero `@State` macros (strict CommandLineTools SwiftUI compatibility).
public struct MenuBarView: View {
    @ObservedObject var coordinator: BridgeCoordinator
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    public init(coordinator: BridgeCoordinator) {
        self.coordinator = coordinator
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

    private var accentColor: Color {
        if hotspotActive { return Color(red: 0.34, green: 1.0, blue: 0.60) }
        if coordinator.isConnected { return Color(red: 0.17, green: 0.90, blue: 0.52) }
        return Color(red: 0.28, green: 0.76, blue: 1.0)
    }

    private var ambientTint: Color {
        if hotspotActive { return Color(red: 0.04, green: 0.15, blue: 0.09) }
        if coordinator.isConnected { return Color(red: 0.04, green: 0.11, blue: 0.08) }
        return Color(red: 0.06, green: 0.08, blue: 0.11)
    }

    private var heroWord: String {
        if hotspotActive { return "BEAMING" }
        if coordinator.isConnected { return "LINKED" }
        return "READY"
    }

    private var batterySymbolName: String {
        if coordinator.isCharging { return "battery.100.bolt" }
        switch coordinator.batteryPct {
        case 88...100: return "battery.100"
        case 63..<88: return "battery.75"
        case 38..<63: return "battery.50"
        case 13..<38: return "battery.25"
        default: return "battery.0"
        }
    }

    private var popoverHeight: CGFloat {
        if coordinator.showActivity || coordinator.showPreferences {
            return 536
        }
        if coordinator.bluetoothState != .poweredOn {
            return 458
        }
        return 406
    }

    public var body: some View {
        ZStack(alignment: .bottom) {
            VStack(spacing: 0) {
                // 1. Pinned Top Brand & Telemetry Bar (never scrolls or clips off-screen)
                topHeaderBar
                    .padding(.horizontal, 14)
                    .padding(.top, 12)
                    .padding(.bottom, 10)

                Divider().background(Color.white.opacity(0.08))

                // 2. Smooth Scrollable Middle Deck (full vertical trackpad/wheel scrolling)
                ScrollView(.vertical, showsIndicators: true) {
                    VStack(alignment: .leading, spacing: 10) {
                        heroStatusPlate

                        if coordinator.bluetoothState != .poweredOn {
                            bluetoothBanner
                        }

                        hotspotSlideDeck

                        togglesPlate

                        if coordinator.showActivity {
                            activityPanel
                        }

                        if coordinator.showPreferences {
                            settingsPanel
                        }
                    }
                    .padding(.horizontal, 14)
                    .padding(.vertical, 11)
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .clipped()
                .layoutPriority(1)

                Divider().background(Color.white.opacity(0.09))

                // 3. Pinned Bottom Navigation Footer
                footerBar
                    .padding(.horizontal, 14)
                    .padding(.vertical, 10)
            }

            // Floating Reward Toast cleanly above the pinned footer
            if let toast = coordinator.toastMessage {
                HStack(spacing: 6) {
                    Image(systemName: coordinator.toastIsError ? "exclamationmark.triangle.fill" : "checkmark.circle.fill")
                        .font(.system(size: 11.5))
                        .foregroundStyle(coordinator.toastIsError ? Color.orange : Color(red: 0.17, green: 0.90, blue: 0.52))
                    Text(toast)
                        .font(.system(size: 11, weight: .medium))
                        .foregroundStyle(Color.white)
                        .lineLimit(1)
                }
                .padding(.horizontal, 12)
                .padding(.vertical, 7)
                .background(
                    Capsule()
                        .fill(Color.black.opacity(0.92))
                        .overlay(Capsule().stroke(Color.white.opacity(0.18), lineWidth: 1))
                )
                .padding(.bottom, 44)
                .shadow(color: Color.black.opacity(0.55), radius: 10, y: 4)
                .transition(.opacity.combined(with: .move(edge: .bottom)))
            }
        }
        .frame(width: 322, height: popoverHeight)
        .background(
            LinearGradient(
                colors: [ambientTint, Color(red: 0.05, green: 0.06, blue: 0.08)],
                startPoint: .topLeading,
                endPoint: .bottomTrailing
            )
            .animation(.easeInOut(duration: 0.55), value: ambientTint)
        )
        .animation(reduceMotion ? .easeInOut(duration: 0.16) : .spring(response: 0.30, dampingFraction: 0.80), value: popoverHeight)
    }

    // MARK: - Top Header Bar

    private var topHeaderBar: some View {
        HStack(spacing: 9) {
            BrandMarkSquare(accent: accentColor)

            VStack(alignment: .leading, spacing: 1) {
                Text("Continuity")
                    .font(.system(size: 13.5, weight: .bold))
                    .foregroundStyle(Color.white)
                HStack(spacing: 5) {
                    Circle()
                        .fill(accentColor)
                        .frame(width: 6, height: 6)
                    Text(coordinator.isConnected ? coordinator.transportLabel.uppercased() : "WAITING")
                        .font(.system(size: 9.5, weight: .semibold, design: .monospaced))
                        .foregroundStyle(accentColor)
                }
            }

            Spacer()

            if coordinator.isConnected {
                HStack(spacing: 4) {
                    Image(systemName: batterySymbolName)
                        .font(.system(size: 12.5, weight: .medium))
                        .foregroundStyle(coordinator.batteryPct > 20 ? accentColor : Color.red)
                    Text("\(coordinator.batteryPct)%")
                        .font(.system(size: 14, weight: .bold, design: .rounded).monospacedDigit())
                        .foregroundStyle(Color.white)
                        .contentTransition(.numericText(value: Double(coordinator.batteryPct)))
                }
                .padding(.horizontal, 8)
                .padding(.vertical, 4)
                .background(Color.white.opacity(0.07), in: Capsule())
            }

            Button {
                NSHapticFeedbackManager.defaultPerformer.perform(.alignment, performanceTime: .now)
                coordinator.rescanNow()
            } label: {
                Image(systemName: "arrow.clockwise")
                    .font(.system(size: 11, weight: .semibold))
                    .foregroundStyle(Color.white.opacity(0.8))
                    .frame(width: 26, height: 26)
                    .background(Color.white.opacity(0.07), in: Circle())
            }
            .buttonStyle(.plain)
            .help("Reconnect to Galaxy")
        }
    }

    // MARK: - Hero Plate

    private var heroStatusPlate: some View {
        VStack(alignment: .leading, spacing: 5) {
            HStack(alignment: .firstTextBaseline) {
                Text(heroWord)
                    .font(.system(size: 26, weight: .black, design: .rounded))
                    .foregroundStyle(Color.white)
                Spacer()
                if coordinator.isConnected {
                    Text(coordinator.peerName)
                        .font(.system(size: 11, weight: .medium))
                        .foregroundStyle(Color.white.opacity(0.68))
                        .lineLimit(1)
                }
            }

            Text(statusSubline)
                .font(.system(size: 11.5))
                .foregroundStyle(Color.white.opacity(0.66))
                .lineLimit(2)
        }
        .padding(12)
        .background(
            RoundedRectangle(cornerRadius: 14, style: .continuous)
                .fill(Color.white.opacity(0.06))
                .overlay(
                    RoundedRectangle(cornerRadius: 14, style: .continuous)
                        .stroke(accentColor.opacity(0.32), lineWidth: 1)
                )
        )
    }

    // MARK: - Bluetooth Reminder

    private var bluetoothBanner: some View {
        HStack(spacing: 10) {
            VStack(alignment: .leading, spacing: 2) {
                Text("OFFLINE BLUETOOTH LINK")
                    .font(.system(size: 9.5, weight: .bold, design: .monospaced))
                    .foregroundStyle(Color.orange)
                Text(
                    coordinator.bluetoothState == .poweredOff
                        ? "Turn on Mac Bluetooth so Hotspot & Clipboard work without Wi-Fi"
                        : "Allow Bluetooth access in System Settings for offline Continuity"
                )
                .font(.system(size: 11, weight: .medium))
                .foregroundStyle(Color.white.opacity(0.9))
                .fixedSize(horizontal: false, vertical: true)
            }
            Spacer(minLength: 4)
            Button {
                NSHapticFeedbackManager.defaultPerformer.perform(.alignment, performanceTime: .now)
                coordinator.openBluetoothSettings()
            } label: {
                Text("Allow")
                    .font(.system(size: 11, weight: .bold))
                    .foregroundStyle(Color.black)
                    .padding(.horizontal, 10)
                    .padding(.vertical, 6)
                    .background(Color.orange, in: Capsule())
            }
            .buttonStyle(.plain)
        }
        .padding(10)
        .background(
            RoundedRectangle(cornerRadius: 12, style: .continuous)
                .fill(Color.orange.opacity(0.14))
                .overlay(
                    RoundedRectangle(cornerRadius: 12, style: .continuous)
                        .stroke(Color.orange.opacity(0.45), lineWidth: 1)
                )
        )
    }

    // MARK: - Slide-to-Beam Hotspot Latch

    private var hotspotSlideDeck: some View {
        let trackWidth: CGFloat = 274
        let thumbWidth: CGFloat = 56
        let maxTravel = trackWidth - thumbWidth - 8
        let clamped = min(max(coordinator.hotspotDragProgress, 0), 1)

        return VStack(alignment: .leading, spacing: 9) {
            HStack(spacing: 8) {
                Image(systemName: "personalhotspot")
                    .font(.system(size: 13, weight: .bold))
                    .foregroundStyle(hotspotActive ? Color(red: 0.34, green: 1.0, blue: 0.60) : Color.white.opacity(0.85))
                VStack(alignment: .leading, spacing: 1) {
                    Text("Instant Hotspot")
                        .font(.system(size: 12.5, weight: .semibold))
                        .foregroundStyle(Color.white)
                    Text(hotspotSubtitle)
                        .font(.system(size: 10.5))
                        .foregroundStyle(Color.white.opacity(0.62))
                        .lineLimit(1)
                }
                Spacer()
                if hotspotBusy {
                    HStack(spacing: 4) {
                        Circle()
                            .fill(accentColor)
                            .frame(width: 6, height: 6)
                        Text("SYNCING")
                            .font(.system(size: 9, weight: .bold, design: .monospaced))
                            .foregroundStyle(accentColor)
                    }
                    .padding(.horizontal, 7)
                    .padding(.vertical, 3)
                    .background(accentColor.opacity(0.14), in: Capsule())
                }
            }

            ZStack(alignment: .leading) {
                RoundedRectangle(cornerRadius: 12, style: .continuous)
                    .fill(Color.black.opacity(0.42))
                    .overlay(
                        RoundedRectangle(cornerRadius: 12, style: .continuous)
                            .stroke(Color.white.opacity(0.10), lineWidth: 1)
                    )

                if clamped > 0.02 {
                    RoundedRectangle(cornerRadius: 12, style: .continuous)
                        .fill(
                            LinearGradient(
                                colors: [accentColor.opacity(0.72), accentColor.opacity(0.95)],
                                startPoint: .leading,
                                endPoint: .trailing
                            )
                        )
                        .frame(width: max(thumbWidth + 8, thumbWidth + 8 + maxTravel * clamped))
                }

                HStack {
                    if hotspotActive {
                        Text("ACTIVE · SLIDE OFF")
                            .font(.system(size: 9.5, weight: .bold, design: .monospaced))
                            .foregroundStyle(Color.black.opacity(0.85))
                            .padding(.leading, 12)
                        Spacer()
                    } else if hotspotBusy {
                        Text("CONNECTING…")
                            .font(.system(size: 9.5, weight: .bold, design: .monospaced))
                            .foregroundStyle(Color.black.opacity(0.82))
                            .padding(.leading, 12)
                        Spacer()
                    } else {
                        Spacer()
                        Text(coordinator.isConnected ? "SLIDE OR CLICK TO JOIN →" : "WAITING FOR GALAXY")
                            .font(.system(size: 9.5, weight: .bold, design: .monospaced))
                            .foregroundStyle(Color.white.opacity(0.55))
                            .padding(.trailing, 12)
                    }
                }

                HStack(spacing: 3) {
                    ForEach(0..<3, id: \.self) { _ in
                        RoundedRectangle(cornerRadius: 1)
                            .fill(Color.black.opacity(0.35))
                            .frame(width: 2, height: 14)
                    }
                }
                .frame(width: thumbWidth, height: 32)
                .background(
                    RoundedRectangle(cornerRadius: 9, style: .continuous)
                        .fill(
                            LinearGradient(
                                colors: [Color(red: 0.96, green: 0.95, blue: 0.92), Color(red: 0.84, green: 0.82, blue: 0.78)],
                                startPoint: .top,
                                endPoint: .bottom
                            )
                        )
                )
                .offset(x: 4 + maxTravel * clamped)
                .gesture(
                    DragGesture(minimumDistance: 4)
                        .onChanged { value in
                            guard !hotspotBusy else { return }
                            coordinator.isDraggingHotspot = true
                            let base: CGFloat = hotspotActive ? maxTravel : 0
                            let next = min(max((base + value.translation.width) / maxTravel, 0), 1)
                            coordinator.hotspotDragProgress = next
                        }
                        .onEnded { value in
                            coordinator.isDraggingHotspot = false
                            let base: CGFloat = hotspotActive ? maxTravel : 0
                            let projected = min(max((base + value.predictedEndTranslation.width) / maxTravel, 0), 1)
                            let wantOn = projected >= 0.5
                            NSHapticFeedbackManager.defaultPerformer.perform(.alignment, performanceTime: .now)
                            withAnimation(reduceMotion ? .easeInOut(duration: 0.16) : .spring(response: 0.39, dampingFraction: 0.81)) {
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
            .frame(width: trackWidth, height: 40)
            .contentShape(Rectangle())
            .onTapGesture {
                NSHapticFeedbackManager.defaultPerformer.perform(.alignment, performanceTime: .now)
                withAnimation(reduceMotion ? .easeInOut(duration: 0.16) : .spring(response: 0.39, dampingFraction: 0.81)) {
                    coordinator.toggleHotspot()
                }
            }
        }
        .padding(10)
        .background(
            RoundedRectangle(cornerRadius: 14, style: .continuous)
                .fill(Color.white.opacity(0.05))
                .overlay(
                    RoundedRectangle(cornerRadius: 14, style: .continuous)
                        .stroke(hotspotActive ? accentColor.opacity(0.55) : Color.white.opacity(0.09), lineWidth: 1)
                )
        )
    }

    // MARK: - Feature Toggles

    private var togglesPlate: some View {
        VStack(spacing: 0) {
            controlToggleRow(
                title: "Universal Clipboard",
                icon: "doc.on.clipboard",
                badgeColor: Color(red: 0.28, green: 0.76, blue: 1.0),
                isOn: Binding(
                    get: { coordinator.clipboardSyncEnabled },
                    set: { coordinator.setClipboardSync($0) }
                )
            )
            Divider().background(Color.white.opacity(0.08)).padding(.leading, 40)
            controlToggleRow(
                title: "Auto-Join Hotspot",
                icon: "wifi",
                badgeColor: Color(red: 0.17, green: 0.90, blue: 0.52),
                isOn: Binding(
                    get: { coordinator.autoHotspotEnabled },
                    set: { coordinator.setAutoHotspotEnabled($0) }
                )
            )
        }
        .background(
            RoundedRectangle(cornerRadius: 13, style: .continuous)
                .fill(Color.white.opacity(0.05))
                .overlay(
                    RoundedRectangle(cornerRadius: 13, style: .continuous)
                        .stroke(Color.white.opacity(0.09), lineWidth: 1)
                )
        )
    }

    // MARK: - Activity History (Scrollable up to 20 items)

    private var activityPanel: some View {
        VStack(alignment: .leading, spacing: 7) {
            HStack {
                Text("RECENT ACTIVITY")
                    .font(.system(size: 9.5, weight: .bold, design: .monospaced))
                    .foregroundStyle(Color.white.opacity(0.5))
                Spacer()
                if !coordinator.activities.isEmpty {
                    Button("Clear") { coordinator.clearActivities() }
                        .buttonStyle(.plain)
                        .font(.system(size: 10, weight: .medium))
                        .foregroundStyle(Color.white.opacity(0.48))
                }
            }

            if coordinator.activities.isEmpty {
                Text("Copied clips, 2FA codes, and transferred files will show up here.")
                    .font(.system(size: 11))
                    .foregroundStyle(Color.white.opacity(0.52))
                    .padding(.vertical, 6)
            } else {
                ForEach(coordinator.activities) { item in
                    HStack(spacing: 8) {
                        Image(systemName: activitySymbol(item.kind))
                            .font(.system(size: 11, weight: .semibold))
                            .foregroundStyle(accentColor.opacity(0.85))
                            .frame(width: 18)

                        VStack(alignment: .leading, spacing: 1) {
                            Text(item.title)
                                .font(.system(size: 11.5, weight: .semibold))
                                .foregroundStyle(Color.white.opacity(0.92))
                                .lineLimit(1)
                            Text(item.subtitle)
                                .font(.system(size: 10.5))
                                .foregroundStyle(Color.white.opacity(0.56))
                                .lineLimit(1)
                        }

                        Spacer()

                        if let fileURL = item.fileURL {
                            Button("Show") { coordinator.revealFile(fileURL) }
                                .buttonStyle(.plain)
                                .font(.system(size: 10.5, weight: .semibold))
                                .foregroundStyle(accentColor)
                        } else if let copyText = item.copyableText {
                            Button("Copy") { coordinator.copyToPasteboard(copyText) }
                                .buttonStyle(.plain)
                                .font(.system(size: 10.5, weight: .semibold))
                                .foregroundStyle(accentColor)
                        }
                    }
                    .padding(.vertical, 3)
                }
            }
        }
        .padding(10)
        .background(
            RoundedRectangle(cornerRadius: 12, style: .continuous)
                .fill(Color.white.opacity(0.045))
                .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous).stroke(Color.white.opacity(0.08), lineWidth: 1))
        )
    }

    // MARK: - Settings Panel

    private var settingsPanel: some View {
        VStack(spacing: 9) {
            HStack {
                Text("SETTINGS")
                    .font(.system(size: 9.5, weight: .bold, design: .monospaced))
                    .foregroundStyle(Color.white.opacity(0.5))
                Spacer()
            }

            Toggle("Open at Login", isOn: Binding(
                get: { coordinator.launchAtLogin },
                set: { coordinator.toggleLaunchAtLogin($0) }
            ))
            .font(.system(size: 11.5))
            .foregroundStyle(Color.white.opacity(0.9))
            .toggleStyle(.switch)
            .controlSize(.mini)

            Divider().background(Color.white.opacity(0.07))

            settingsStatusRow(
                label: "Bluetooth Link",
                ok: coordinator.bluetoothState == .poweredOn,
                okText: coordinator.bleConnected ? "Connected" : "On",
                actionText: "Open Settings"
            ) {
                coordinator.openBluetoothSettings()
            }

            settingsStatusRow(
                label: "Wi-Fi SSID Access",
                ok: coordinator.locationAuthorized,
                okText: "Allowed",
                actionText: "Allow"
            ) {
                coordinator.requestLocationOrOpenSettings()
            }

            HStack {
                Text("Phone Background Engine")
                    .font(.system(size: 11.5))
                    .foregroundStyle(Color.white.opacity(0.65))
                Spacer()
                Text(coordinator.shizukuReady ? "Active" : "Standby")
                    .font(.system(size: 10.5, weight: .semibold, design: .monospaced))
                    .foregroundStyle(coordinator.shizukuReady ? Color(red: 0.17, green: 0.90, blue: 0.52) : Color.white.opacity(0.45))
            }

            Divider().background(Color.white.opacity(0.07))

            HStack {
                Text("Notification Banners")
                    .font(.system(size: 11.5))
                    .foregroundStyle(Color.white.opacity(0.65))
                Spacer()
                Button("Test Banner") { coordinator.sendTestNotification() }
                    .buttonStyle(.plain)
                    .font(.system(size: 10.5, weight: .semibold))
                    .foregroundStyle(accentColor)
            }
        }
        .padding(10)
        .background(
            RoundedRectangle(cornerRadius: 12, style: .continuous)
                .fill(Color.white.opacity(0.045))
                .overlay(RoundedRectangle(cornerRadius: 12, style: .continuous).stroke(Color.white.opacity(0.08), lineWidth: 1))
        )
    }

    // MARK: - Pinned Footer Bar

    private var footerBar: some View {
        HStack(spacing: 10) {
            Button {
                NSHapticFeedbackManager.defaultPerformer.perform(.alignment, performanceTime: .now)
                withAnimation(reduceMotion ? .easeInOut(duration: 0.16) : .spring(response: 0.28, dampingFraction: 0.78)) {
                    coordinator.toggleActivityPanel()
                }
            } label: {
                Label(
                    coordinator.activities.isEmpty ? "Activity" : "Activity (\(coordinator.activities.count))",
                    systemImage: "waveform.path.ecg"
                )
                .font(.system(size: 11, weight: coordinator.showActivity ? .semibold : .regular))
                .padding(.horizontal, 8)
                .padding(.vertical, 4)
                .background(coordinator.showActivity ? accentColor.opacity(0.14) : Color.clear, in: Capsule())
            }
            .buttonStyle(.plain)
            .foregroundStyle(coordinator.showActivity ? accentColor : Color.white.opacity(0.68))

            Button {
                NSHapticFeedbackManager.defaultPerformer.perform(.alignment, performanceTime: .now)
                withAnimation(reduceMotion ? .easeInOut(duration: 0.16) : .spring(response: 0.28, dampingFraction: 0.78)) {
                    coordinator.togglePreferencesPanel()
                }
            } label: {
                Label("Settings", systemImage: "gearshape")
                    .font(.system(size: 11, weight: coordinator.showPreferences ? .semibold : .regular))
                    .padding(.horizontal, 8)
                    .padding(.vertical, 4)
                    .background(coordinator.showPreferences ? accentColor.opacity(0.14) : Color.clear, in: Capsule())
            }
            .buttonStyle(.plain)
            .foregroundStyle(coordinator.showPreferences ? accentColor : Color.white.opacity(0.68))

            Spacer()

            Button("Quit") { NSApplication.shared.terminate(nil) }
                .buttonStyle(.plain)
                .font(.system(size: 11))
                .foregroundStyle(Color.white.opacity(0.52))
        }
    }

    // MARK: - Helpers

    private var statusSubline: String {
        if hotspotActive {
            return "Sharing mobile internet · Clipboard & 2FA active"
        }
        if coordinator.isConnected {
            return "Instant Hotspot, Clipboard & 2FA ready"
        }
        return "Keep Galaxy nearby · Bluetooth or Wi-Fi"
    }

    private var hotspotSubtitle: String {
        switch coordinator.hotspotState {
        case .connectedToHotspot(let ssid): return "\(ssid) · Connected"
        case .joiningHotspot: return "Joining Galaxy Hotspot…"
        case .requestingHotspot: return "Starting Hotspot on Galaxy…"
        case .debouncing: return "Wi-Fi lost, preparing…"
        case .failed(let reason): return reason
        default:
            return coordinator.isConnected ? "Off · Slide or click to connect" : "Waiting for Galaxy link"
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

    private func settingsStatusRow(label: String, ok: Bool, okText: String, actionText: String, action: @escaping () -> Void) -> some View {
        HStack {
            Text(label)
                .font(.system(size: 11.5))
                .foregroundStyle(Color.white.opacity(0.65))
            Spacer()
            if ok {
                Text(okText)
                    .font(.system(size: 10.5, weight: .semibold, design: .monospaced))
                    .foregroundStyle(Color(red: 0.17, green: 0.90, blue: 0.52))
            } else {
                Button(actionText, action: action)
                    .buttonStyle(.plain)
                    .font(.system(size: 10.5, weight: .semibold))
                    .foregroundStyle(Color.orange)
            }
        }
    }

    private func controlToggleRow(title: String, icon: String, badgeColor: Color, isOn: Binding<Bool>) -> some View {
        HStack(spacing: 10) {
            ZStack {
                RoundedRectangle(cornerRadius: 7, style: .continuous)
                    .fill(badgeColor.opacity(0.18))
                    .frame(width: 24, height: 24)
                Image(systemName: icon)
                    .font(.system(size: 11, weight: .semibold))
                    .foregroundStyle(badgeColor)
            }
            Text(title)
                .font(.system(size: 12, weight: .medium))
                .foregroundStyle(Color.white.opacity(0.92))
            Spacer()
            Toggle("", isOn: isOn)
                .labelsHidden()
                .toggleStyle(.switch)
                .controlSize(.mini)
        }
        .padding(.horizontal, 10)
        .padding(.vertical, 8)
    }
}

/// Unified anodized interlocking-rings app mark matching AppIcon.icns, macOS menu bar, and Android.
private struct BrandMarkSquare: View {
    let accent: Color

    var body: some View {
        ZStack {
            RoundedRectangle(cornerRadius: 7, style: .continuous)
                .fill(
                    LinearGradient(
                        colors: [Color(red: 0.13, green: 0.16, blue: 0.19), Color(red: 0.06, green: 0.08, blue: 0.10)],
                        startPoint: .topLeading,
                        endPoint: .bottomTrailing
                    )
                )
                .overlay(
                    RoundedRectangle(cornerRadius: 7, style: .continuous)
                        .stroke(Color.white.opacity(0.16), lineWidth: 0.8)
                )

            ZStack {
                Circle()
                    .stroke(Color(red: 0.95, green: 0.94, blue: 0.91), lineWidth: 1.7)
                    .frame(width: 9.5, height: 9.5)
                    .offset(x: -3.2)
                Circle()
                    .stroke(accent, lineWidth: 1.7)
                    .frame(width: 9.5, height: 9.5)
                    .offset(x: 3.2)
                Circle()
                    .fill(accent)
                    .frame(width: 2.5, height: 2.5)
            }
        }
        .frame(width: 26, height: 26)
    }
}
