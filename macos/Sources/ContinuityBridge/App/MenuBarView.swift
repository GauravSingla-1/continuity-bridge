import AppKit
import ContinuityBridgeCore
@preconcurrency import CoreBluetooth
import SwiftUI

/// Radically simple, tactile anodized transceiver deck menu bar popover.
/// Zero `@State` macros (strict CommandLineTools SwiftUI compatibility).
public struct MenuBarView: View {
    @ObservedObject var coordinator: BridgeCoordinator
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    public init(coordinator: BridgeCoordinator) {
        self.coordinator = coordinator
    }

    private var hotspotActive: Bool {
        if case .connectedToHotspot = coordinator.hotspotState { return true }
        return false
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

    public var body: some View {
        ZStack(alignment: .bottom) {
            VStack(alignment: .leading, spacing: 11) {
                // Hero Transceiver Plate
                VStack(alignment: .leading, spacing: 8) {
                    HStack(alignment: .top) {
                        VStack(alignment: .leading, spacing: 2) {
                            HStack(spacing: 6) {
                                Circle()
                                    .fill(accentColor)
                                    .frame(width: 7, height: 7)
                                Text(coordinator.isConnected ? coordinator.transportLabel.uppercased() : "WAITING FOR PHONE")
                                    .font(.system(size: 10, weight: .semibold, design: .monospaced))
                                    .foregroundStyle(accentColor)
                                    .lineLimit(1)
                            }
                            Text(heroWord)
                                .font(.system(size: 28, weight: .black, design: .rounded))
                                .foregroundStyle(Color.white)
                        }

                        Spacer()

                        if coordinator.isConnected {
                            VStack(alignment: .trailing, spacing: 2) {
                                HStack(spacing: 4) {
                                    Image(systemName: batterySymbolName)
                                        .font(.system(size: 13, weight: .medium))
                                        .foregroundStyle(coordinator.batteryPct > 20 ? accentColor : Color.red)
                                    Text("\(coordinator.batteryPct)%")
                                        .font(.system(size: 18, weight: .bold, design: .rounded).monospacedDigit())
                                        .foregroundStyle(Color.white)
                                        .contentTransition(.numericText(value: Double(coordinator.batteryPct)))
                                }
                                Text(coordinator.peerName)
                                    .font(.system(size: 10.5, weight: .medium))
                                    .foregroundStyle(Color.white.opacity(0.65))
                                    .lineLimit(1)
                            }
                        } else {
                            Button {
                                coordinator.rescanNow()
                            } label: {
                                Image(systemName: "arrow.clockwise")
                                    .font(.system(size: 12, weight: .semibold))
                                    .foregroundStyle(Color.white.opacity(0.85))
                                    .frame(width: 28, height: 28)
                                    .background(Color.white.opacity(0.08), in: Circle())
                            }
                            .buttonStyle(.plain)
                            .help("Reconnect to Galaxy")
                        }
                    }

                    Text(statusSubline)
                        .font(.system(size: 11.5))
                        .foregroundStyle(Color.white.opacity(0.68))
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

                // Gentle Bluetooth reminder when Mac Bluetooth is off or awaiting permission (needed for no-Wi-Fi Instant Hotspot)
                if coordinator.bluetoothState != .poweredOn {
                    HStack(spacing: 10) {
                        VStack(alignment: .leading, spacing: 2) {
                            Text("OFFLINE HOTSPOT & BLE")
                                .font(.system(size: 9.5, weight: .bold, design: .monospaced))
                                .foregroundStyle(Color.orange)
                            Text(
                                coordinator.bluetoothState == .poweredOff
                                    ? "Turn on Mac Bluetooth so Hotspot & Clipboard work without Wi-Fi"
                                    : "Allow Bluetooth access (or turn Bluetooth on) for offline Continuity"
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
                            Text("Bluetooth")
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

                // Signature Direct-Manipulation Slide-to-Beam Hotspot Control
                hotspotSlideDeck

                // Clean Feature Toggles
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
                        isOn: $coordinator.autoHotspotEnabled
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

                // Expandable Activity Tape
                if coordinator.showActivity && !coordinator.activities.isEmpty {
                    VStack(alignment: .leading, spacing: 6) {
                        Text("RECENT ACTIVITY")
                            .font(.system(size: 9.5, weight: .bold, design: .monospaced))
                            .foregroundStyle(Color.white.opacity(0.5))
                        ForEach(coordinator.activities.prefix(4)) { item in
                            HStack(spacing: 8) {
                                VStack(alignment: .leading, spacing: 1) {
                                    Text(item.title)
                                        .font(.system(size: 11.5, weight: .semibold))
                                        .foregroundStyle(Color.white.opacity(0.92))
                                        .lineLimit(1)
                                    Text(item.subtitle)
                                        .font(.system(size: 10.5))
                                        .foregroundStyle(Color.white.opacity(0.58))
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
                    .padding(10)
                    .background(Color.white.opacity(0.04), in: RoundedRectangle(cornerRadius: 11, style: .continuous))
                }

                // Expandable Settings (calm, optional items only)
                if coordinator.showPreferences {
                    VStack(spacing: 8) {
                        Toggle("Open at Login", isOn: Binding(
                            get: { coordinator.launchAtLogin },
                            set: { coordinator.toggleLaunchAtLogin($0) }
                        ))
                        .font(.system(size: 11.5))
                        .foregroundStyle(Color.white.opacity(0.9))
                        .toggleStyle(.switch)
                        .controlSize(.mini)

                        HStack {
                            Text("Wi-Fi Location")
                                .font(.system(size: 11.5))
                                .foregroundStyle(Color.white.opacity(0.65))
                            Spacer()
                            if coordinator.locationAuthorized {
                                Text("Allowed")
                                    .font(.system(size: 10.5, weight: .semibold, design: .monospaced))
                                    .foregroundStyle(Color(red: 0.17, green: 0.90, blue: 0.52))
                            } else {
                                Button("Allow") { coordinator.requestLocationOrOpenSettings() }
                                    .buttonStyle(.plain)
                                    .font(.system(size: 10.5, weight: .semibold))
                                    .foregroundStyle(Color.orange)
                            }
                        }

                        HStack {
                            Text("Bluetooth Link")
                                .font(.system(size: 11.5))
                                .foregroundStyle(Color.white.opacity(0.65))
                            Spacer()
                            if coordinator.bluetoothState == .poweredOn {
                                Text("On")
                                    .font(.system(size: 10.5, weight: .semibold, design: .monospaced))
                                    .foregroundStyle(Color(red: 0.17, green: 0.90, blue: 0.52))
                            } else {
                                Button("Turn On") { coordinator.openBluetoothSettings() }
                                    .buttonStyle(.plain)
                                    .font(.system(size: 10.5, weight: .semibold))
                                    .foregroundStyle(Color(red: 0.28, green: 0.76, blue: 1.0))
                            }
                        }
                    }
                    .padding(10)
                    .background(Color.white.opacity(0.04), in: RoundedRectangle(cornerRadius: 11, style: .continuous))
                }

                Divider().background(Color.white.opacity(0.1))

                // Footer Bar
                HStack(spacing: 12) {
                    Button {
                        withAnimation(reduceMotion ? .easeInOut(duration: 0.16) : .spring(response: 0.28, dampingFraction: 0.72)) {
                            coordinator.showActivity.toggle()
                        }
                    } label: {
                        Label(
                            coordinator.activities.isEmpty ? "Activity" : "Activity (\(min(coordinator.activities.count, 9)))",
                            systemImage: "waveform.path.ecg"
                        )
                        .font(.system(size: 11))
                    }
                    .buttonStyle(.plain)
                    .foregroundStyle(coordinator.showActivity ? accentColor : Color.white.opacity(0.65))

                    Button {
                        withAnimation(reduceMotion ? .easeInOut(duration: 0.16) : .spring(response: 0.28, dampingFraction: 0.72)) {
                            coordinator.showPreferences.toggle()
                        }
                    } label: {
                        Label("Settings", systemImage: "gearshape")
                            .font(.system(size: 11))
                    }
                    .buttonStyle(.plain)
                    .foregroundStyle(coordinator.showPreferences ? accentColor : Color.white.opacity(0.65))

                    Spacer()

                    Button("Quit") { NSApplication.shared.terminate(nil) }
                        .buttonStyle(.plain)
                        .font(.system(size: 11))
                        .foregroundStyle(Color.white.opacity(0.55))
                }
                .padding(.horizontal, 2)
            }
            .padding(14)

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
                        .fill(Color.black.opacity(0.90))
                        .overlay(Capsule().stroke(Color.white.opacity(0.18), lineWidth: 1))
                )
                .padding(.bottom, 36)
                .shadow(color: Color.black.opacity(0.55), radius: 10, y: 4)
                .transition(.opacity.combined(with: .move(edge: .bottom)))
            }
        }
        .frame(width: 306)
        .background(
            LinearGradient(
                colors: [ambientTint, Color(red: 0.05, green: 0.06, blue: 0.08)],
                startPoint: .topLeading,
                endPoint: .bottomTrailing
            )
            .animation(.easeInOut(duration: 0.65), value: ambientTint)
        )
    }

    private var hotspotSlideDeck: some View {
        let trackWidth: CGFloat = 258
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

    private var statusSubline: String {
        if coordinator.isConnected {
            return "Instant Hotspot, Clipboard & 2FA active"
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
