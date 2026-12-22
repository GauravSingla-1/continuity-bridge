import AppKit
import ContinuityBridgeCore
import SwiftUI

/// Native macOS Control Center-inspired menu bar popover.
/// Uses `.ultraThinMaterial` translucency, SF Symbol circular badges, and zero technical clutter.
public struct MenuBarView: View {
    @ObservedObject var coordinator: BridgeCoordinator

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

    public var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            // Device Header
            HStack(spacing: 10) {
                ZStack {
                    Circle()
                        .fill(coordinator.isConnected ? Color.green.opacity(0.18) : Color.secondary.opacity(0.15))
                        .frame(width: 34, height: 34)
                    Image(systemName: coordinator.isConnected ? "iphone" : "iphone.slash")
                        .font(.system(size: 15, weight: .medium))
                        .foregroundStyle(coordinator.isConnected ? Color.green : Color.secondary)
                }

                VStack(alignment: .leading, spacing: 1) {
                    Text(coordinator.isConnected ? coordinator.peerName : "No Phone Nearby")
                        .font(.system(size: 13.5, weight: .semibold))
                        .lineLimit(1)
                    Text(coordinator.isConnected ? "Connected" : (coordinator.isScanning ? "Searching…" : "Offline"))
                        .font(.system(size: 11))
                        .foregroundStyle(Color.secondary)
                }

                Spacer()

                if coordinator.isConnected {
                    HStack(spacing: 3) {
                        Image(systemName: coordinator.isCharging ? "battery.100.bolt" : "battery.75")
                            .font(.system(size: 12))
                            .foregroundStyle(coordinator.batteryPct > 20 ? Color.secondary : Color.red)
                        Text("\(coordinator.batteryPct)%")
                            .font(.system(size: 11, weight: .medium).monospacedDigit())
                            .foregroundStyle(Color.secondary)
                    }
                }
            }
            .padding(.horizontal, 4)

            // Primary Control Center Pill — Instant Hotspot
            Button {
                withAnimation(.spring(response: 0.3, dampingFraction: 0.8)) {
                    coordinator.toggleHotspot()
                }
            } label: {
                HStack(spacing: 11) {
                    ZStack {
                        Circle()
                            .fill(hotspotActive ? Color.white : Color.green)
                            .frame(width: 30, height: 30)
                        Image(systemName: "personalhotspot")
                            .font(.system(size: 14, weight: .semibold))
                            .foregroundStyle(hotspotActive ? Color.green : Color.white)
                    }

                    VStack(alignment: .leading, spacing: 1) {
                        Text("Instant Hotspot")
                            .font(.system(size: 13, weight: .semibold))
                            .foregroundStyle(hotspotActive ? Color.white : Color.primary)
                        Text(hotspotSubtitle)
                            .font(.system(size: 11))
                            .foregroundStyle(hotspotActive ? Color.white.opacity(0.85) : Color.secondary)
                            .lineLimit(1)
                    }

                    Spacer()

                    if hotspotBusy {
                        ProgressView()
                            .controlSize(.small)
                    }
                }
                .padding(.horizontal, 12)
                .padding(.vertical, 10)
                .background(
                    RoundedRectangle(cornerRadius: 12, style: .continuous)
                        .fill(hotspotActive ? Color.green : Color.primary.opacity(0.06))
                )
            }
            .buttonStyle(.plain)

            // Clean Toggles
            VStack(spacing: 0) {
                controlToggleRow(
                    title: "Universal Clipboard",
                    icon: "doc.on.clipboard",
                    badgeColor: .blue,
                    isOn: Binding(
                        get: { coordinator.clipboardSyncEnabled },
                        set: { coordinator.setClipboardSync($0) }
                    )
                )
                Divider().padding(.leading, 40)
                controlToggleRow(
                    title: "Auto-Join Hotspot",
                    icon: "wifi",
                    badgeColor: .indigo,
                    isOn: $coordinator.autoHotspotEnabled
                )
            }
            .background(Color.primary.opacity(0.05), in: RoundedRectangle(cornerRadius: 12, style: .continuous))

            // Progressive Disclosure Preferences
            if coordinator.showPreferences {
                VStack(spacing: 8) {
                    Toggle("Open at Login", isOn: Binding(
                        get: { coordinator.launchAtLogin },
                        set: { coordinator.toggleLaunchAtLogin($0) }
                    ))
                    .font(.system(size: 12))
                    .toggleStyle(.switch)
                    .controlSize(.mini)

                    HStack {
                        Text("Phone Setup")
                            .font(.system(size: 12))
                            .foregroundStyle(Color.secondary)
                        Spacer()
                        Text(coordinator.shizukuReady ? "Ready" : "Shizuku Needed")
                            .font(.system(size: 11, weight: .medium))
                            .foregroundStyle(coordinator.shizukuReady ? Color.green : Color.orange)
                    }
                }
                .padding(10)
                .background(Color.primary.opacity(0.04), in: RoundedRectangle(cornerRadius: 10, style: .continuous))
                .transition(.opacity.combined(with: .move(edge: .top)))
            }

            Divider()

            HStack {
                Button {
                    withAnimation(.easeInOut(duration: 0.2)) { coordinator.showPreferences.toggle() }
                } label: {
                    Label(coordinator.showPreferences ? "Hide Settings" : "Settings", systemImage: "gearshape")
                        .font(.system(size: 11.5))
                }
                .buttonStyle(.plain)
                .foregroundStyle(Color.secondary)

                Spacer()

                Button("Quit") { NSApplication.shared.terminate(nil) }
                    .buttonStyle(.plain)
                    .font(.system(size: 11.5))
                    .foregroundStyle(Color.secondary)
            }
            .padding(.horizontal, 4)
        }
        .padding(14)
        .frame(width: 276)
        .background(.ultraThinMaterial)
    }

    private var hotspotSubtitle: String {
        switch coordinator.hotspotState {
        case .connectedToHotspot(let ssid): return ssid
        case .joiningHotspot: return "Connecting…"
        case .requestingHotspot: return "Starting on phone…"
        case .debouncing: return "Wi-Fi lost, preparing…"
        case .failed: return "Tap to retry"
        default: return "Off"
        }
    }

    private func controlToggleRow(title: String, icon: String, badgeColor: Color, isOn: Binding<Bool>) -> some View {
        HStack(spacing: 10) {
            ZStack {
                Circle()
                    .fill(badgeColor)
                    .frame(width: 24, height: 24)
                Image(systemName: icon)
                    .font(.system(size: 11, weight: .semibold))
                    .foregroundStyle(Color.white)
            }
            Text(title)
                .font(.system(size: 12.5))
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
