import AppKit
import ContinuityBridgeCore
@preconcurrency import CoreBluetooth
import SwiftUI

/// Ultra-minimal Apple-studio anodized transceiver popover for the macOS menu bar.
/// - One physical metaphor: a single machined obsidian-glass pocket transceiver with a tactile ceramic slide-to-beam latch.
/// - Zero repetitive status cards, zero permanent settings clutter, zero debug controls ("Test Banner", etc.).
/// - Live drag-reactive color & haptic detents, animated sweeping glow during connect/transfer, radial latch reward wave,
///   and full `accessibilityReduceMotion` graceful fallback.
public struct MenuBarView: View {
    @ObservedObject var coordinator: BridgeCoordinator
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    public init(coordinator: BridgeCoordinator) {
        self.coordinator = coordinator
    }

    // MARK: - Derived Visual State

    private var hotspotActive: Bool {
        coordinator.isHotspotActive
    }

    private var hotspotBusy: Bool {
        switch coordinator.hotspotState {
        case .requestingHotspot, .joiningHotspot, .debouncing: return true
        default: return false
        }
    }

    /// Live blend factor (0 = calm obsidian, 1 = glowing emerald) that reacts WHILE the finger/pointer drags.
    private var liveBeamFactor: Double {
        if coordinator.isDraggingHotspot {
            return Double(min(max(coordinator.hotspotDragProgress, 0), 1))
        }
        if hotspotActive { return 1.0 }
        if hotspotBusy { return 0.52 }
        return 0.0
    }

    private var accentColor: Color {
        if hotspotActive || (coordinator.isDraggingHotspot && coordinator.hotspotDragProgress > 0.55) {
            return Color(red: 0.24, green: 0.92, blue: 0.56)
        }
        if coordinator.isConnected {
            return Color(red: 0.92, green: 0.49, blue: 0.58) // Signature warm smoked-rose glass accent
        }
        return Color(red: 0.46, green: 0.74, blue: 0.96)
    }

    private var topCanvasColor: Color {
        let baseR = coordinator.isConnected ? 0.115 : 0.062
        let baseG = coordinator.isConnected ? 0.068 : 0.068
        let baseB = coordinator.isConnected ? 0.088 : 0.095
        let beamR = 0.042
        let beamG = 0.165
        let beamB = 0.105
        let t = liveBeamFactor
        return Color(
            red: baseR + (beamR - baseR) * t,
            green: baseG + (beamG - baseG) * t,
            blue: baseB + (beamB - baseB) * t
        )
    }

    private var heroWord: String {
        if hotspotActive { return "Beaming" }
        if hotspotBusy {
            if case .joiningHotspot = coordinator.hotspotState { return "Joining" }
            return "Connecting"
        }
        if coordinator.isConnected { return "Linked" }
        return "Waiting"
    }

    private var heroSubtitle: String {
        switch coordinator.hotspotState {
        case .connectedToHotspot(let ssid):
            return ssid
        case .joiningHotspot(let ssid, _):
            return "Joining \(ssid)…"
        case .requestingHotspot:
            return coordinator.wifiPowerOn ? "Starting phone hotspot…" : "Waking Mac Wi-Fi…"
        case .debouncing:
            return "Preparing hotspot…"
        case .failed(let reason):
            return reason
        default:
            if !coordinator.isConnected {
                return coordinator.bluetoothState == .poweredOn
                    ? "Keep your phone nearby"
                    : "Turn on Bluetooth to link"
            }
            if !coordinator.wifiPowerOn {
                return "Mac Wi-Fi off · slide to wake"
            }
            return "Hotspot ready"
        }
    }

    private var latestNonSystemActivity: BridgeActivity? {
        coordinator.activities.first { $0.kind != .system }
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

    private var hasTransferBanner: Bool {
        coordinator.activeTransferFileName != nil
    }

    private var hasBluetoothAlert: Bool {
        coordinator.bluetoothState != .poweredOn
    }

    private var popoverHeight: CGFloat {
        var h: CGFloat = 210
        if hasBluetoothAlert { h += 52 }
        if hasTransferBanner { h += 54 }
        else if latestNonSystemActivity != nil { h += 42 }
        if coordinator.showPreferences { h += 168 }
        if coordinator.showActivity { h += 176 }
        return min(h, 460)
    }

    // MARK: - Body

    public var body: some View {
        ZStack(alignment: .bottom) {
            // Adaptive hardware obsidian canvas
            LinearGradient(
                colors: [topCanvasColor, Color(red: 0.047, green: 0.051, blue: 0.060)],
                startPoint: .top,
                endPoint: .bottom
            )
            .animation(
                coordinator.isDraggingHotspot ? nil : .easeInOut(duration: 0.65),
                value: topCanvasColor
            )

            // Subtle top rim specular light (consistent single top-center light source)
            RadialGradient(
                colors: [
                    accentColor.opacity(0.08 + liveBeamFactor * 0.14),
                    Color.clear
                ],
                center: UnitPoint(x: 0.5, y: 0.18),
                startRadius: 4,
                endRadius: 175
            )
            .allowsHitTesting(false)

            VStack(spacing: 0) {
                whisperTopBar
                    .padding(.horizontal, 16)
                    .padding(.top, 14)
                    .padding(.bottom, 6)

                VStack(spacing: 14) {
                    heroSection

                    if hasBluetoothAlert {
                        compactBluetoothPill
                            .transition(.opacity.combined(with: .scale(scale: 0.96)))
                    }

                    ceramicSlideLatch

                    if let fileName = coordinator.activeTransferFileName {
                        liveFileTransferPill(
                            fileName: fileName,
                            completed: coordinator.activeTransferCompleted
                        )
                        .transition(
                            reduceMotion
                                ? .opacity
                                : .move(edge: .bottom).combined(with: .opacity)
                        )
                    } else if let latest = latestNonSystemActivity, !coordinator.showActivity {
                        whisperLatestActivityRow(latest)
                            .transition(.opacity)
                    }

                    if coordinator.showActivity {
                        compactActivityDrawer
                            .transition(
                                reduceMotion
                                    ? .opacity
                                    : .move(edge: .bottom).combined(with: .opacity)
                            )
                    }

                    if coordinator.showPreferences {
                        compactSettingsDrawer
                            .transition(
                                reduceMotion
                                    ? .opacity
                                    : .move(edge: .bottom).combined(with: .opacity)
                            )
                    }
                }
                .padding(.horizontal, 16)
                .padding(.top, 4)
                .padding(.bottom, 16)

                Spacer(minLength: 0)
            }

            // Crafted floating glass reward toast
            if let toast = coordinator.toastMessage {
                HStack(spacing: 6) {
                    Image(systemName: coordinator.toastIsError ? "exclamationmark.circle.fill" : "checkmark.circle.fill")
                        .font(.system(size: 11.5, weight: .semibold))
                        .foregroundStyle(coordinator.toastIsError ? Color.orange : accentColor)
                    Text(toast)
                        .font(.system(size: 11, weight: .medium))
                        .foregroundStyle(Color.white.opacity(0.95))
                        .lineLimit(1)
                }
                .padding(.horizontal, 12)
                .padding(.vertical, 7)
                .background(
                    Capsule()
                        .fill(Color(red: 0.07, green: 0.08, blue: 0.09).opacity(0.95))
                        .overlay(
                            Capsule()
                                .stroke(
                                    (coordinator.toastIsError ? Color.orange : accentColor).opacity(0.35),
                                    lineWidth: 0.8
                                )
                        )
                )
                .shadow(color: Color.black.opacity(0.45), radius: 12, y: 5)
                .padding(.bottom, 12)
                .transition(
                    reduceMotion
                        ? .opacity
                        : .move(edge: .bottom).combined(with: .scale(scale: 0.92)).combined(with: .opacity)
                )
            }
        }
        .frame(width: 292, height: popoverHeight)
        .animation(
            reduceMotion ? .easeInOut(duration: 0.16) : .spring(response: 0.39, dampingFraction: 0.81),
            value: popoverHeight
        )
        .animation(
            reduceMotion ? .easeInOut(duration: 0.16) : .spring(response: 0.31, dampingFraction: 0.55),
            value: coordinator.toastMessage
        )
        .onChange(of: coordinator.rewardPulseToken) { _, _ in
            triggerRewardWave()
        }
    }

    // MARK: - 1. Whisper Top Bar

    private var whisperTopBar: some View {
        HStack(spacing: 7) {
            // Subtle breathing LED indicator
            AmbientStatusDot(
                color: accentColor,
                pulsing: !reduceMotion && (hotspotActive || hotspotBusy || !coordinator.isConnected)
            )

            Text(coordinator.isConnected ? coordinator.peerName : "Continuity")
                .font(.system(size: 12, weight: .semibold))
                .foregroundStyle(Color.white.opacity(0.86))
                .lineLimit(1)

            if coordinator.isConnected {
                HStack(spacing: 3) {
                    Image(systemName: batterySymbolName)
                        .font(.system(size: 10.5, weight: .medium))
                        .foregroundStyle(coordinator.batteryPct > 20 ? Color.white.opacity(0.50) : Color.red.opacity(0.9))
                    Text("\(coordinator.batteryPct)%")
                        .font(.system(size: 11, weight: .medium, design: .rounded).monospacedDigit())
                        .foregroundStyle(Color.white.opacity(0.50))
                        .contentTransition(.numericText(value: Double(coordinator.batteryPct)))
                }
            }

            Spacer(minLength: 4)

            if !coordinator.isConnected {
                whisperIconButton(
                    symbol: "arrow.clockwise",
                    active: false,
                    hovered: coordinator.isHoveringRefresh,
                    help: "Reconnect"
                ) {
                    coordinator.rescanNow()
                }
                .onHover { coordinator.isHoveringRefresh = $0 }
            }

            if !coordinator.activities.isEmpty {
                whisperIconButton(
                    symbol: "clock.arrow.circlepath",
                    active: coordinator.showActivity,
                    hovered: coordinator.isHoveringActivity,
                    help: "Recent Activity"
                ) {
                    withAnimation(reduceMotion ? .easeInOut(duration: 0.16) : .spring(response: 0.39, dampingFraction: 0.81)) {
                        coordinator.toggleActivityPanel()
                    }
                }
                .onHover { coordinator.isHoveringActivity = $0 }
            }

            whisperIconButton(
                symbol: "slider.horizontal.3",
                active: coordinator.showPreferences,
                hovered: coordinator.isHoveringSettings,
                help: "Settings"
            ) {
                withAnimation(reduceMotion ? .easeInOut(duration: 0.16) : .spring(response: 0.39, dampingFraction: 0.81)) {
                    coordinator.togglePreferencesPanel()
                }
            }
            .onHover { coordinator.isHoveringSettings = $0 }
        }
    }

    private func whisperIconButton(
        symbol: String,
        active: Bool,
        hovered: Bool,
        help: String,
        action: @escaping () -> Void
    ) -> some View {
        Button {
            NSHapticFeedbackManager.defaultPerformer.perform(.alignment, performanceTime: .now)
            action()
        } label: {
            Image(systemName: symbol)
                .font(.system(size: 11, weight: .semibold))
                .foregroundStyle(active ? accentColor : Color.white.opacity(hovered ? 0.90 : 0.56))
                .frame(width: 26, height: 26)
                .background(
                    Circle()
                        .fill(active ? accentColor.opacity(0.16) : Color.white.opacity(hovered ? 0.10 : 0.04))
                )
        }
        .buttonStyle(.plain)
        .help(help)
        .accessibilityLabel(help)
    }

    // MARK: - 2. Open Hero Section (No Card Border Clutter)

    private var heroSection: some View {
        ZStack {
            // Subtle ambient RF ripple waves while beaming or connecting
            if !reduceMotion && (hotspotActive || hotspotBusy) {
                AmbientRfWaveField(color: accentColor, speed: hotspotBusy ? 1.5 : 2.8)
                    .frame(height: 68)
                    .allowsHitTesting(false)
            }

            // Reward pulse shockwave ring centered directly behind the hero word
            if !reduceMotion && coordinator.rewardRingOpacity > 0.005 {
                Circle()
                    .stroke(accentColor.opacity(coordinator.rewardRingOpacity), lineWidth: 1.6)
                    .frame(width: 72, height: 72)
                    .scaleEffect(coordinator.rewardRingScale)
                    .allowsHitTesting(false)
            }

            VStack(spacing: 4) {
                Text(heroWord)
                    .font(.system(size: 32, weight: .bold, design: .rounded))
                    .tracking(-0.6)
                    .foregroundStyle(Color.white)
                    .contentTransition(.interpolate)
                    .animation(
                        reduceMotion ? .easeInOut(duration: 0.16) : .spring(response: 0.35, dampingFraction: 0.80),
                        value: heroWord
                    )

                Text(heroSubtitle)
                    .font(.system(size: 11.5, weight: .regular))
                    .foregroundStyle(
                        hotspotActive
                            ? accentColor.opacity(0.92)
                            : Color.white.opacity(0.54)
                    )
                    .lineLimit(1)
                    .truncationMode(.tail)
                    .animation(.easeInOut(duration: 0.2), value: heroSubtitle)
            }
            .padding(.vertical, 8)
        }
        .frame(maxWidth: .infinity)
    }

    // MARK: - 3. Signature Machined Ceramic Slide-to-Beam Latch

    private var ceramicSlideLatch: some View {
        let trackWidth: CGFloat = 260
        let trackHeight: CGFloat = 46
        let thumbWidth: CGFloat = 56
        let inset: CGFloat = 4
        let maxTravel = trackWidth - thumbWidth - inset * 2
        let clamped = min(max(coordinator.hotspotDragProgress, 0), 1)

        return ZStack(alignment: .leading) {
            // Recessed anodized channel
            RoundedRectangle(cornerRadius: 15, style: .continuous)
                .fill(Color.black.opacity(0.46))
                .overlay(
                    RoundedRectangle(cornerRadius: 15, style: .continuous)
                        .stroke(Color.white.opacity(0.09), lineWidth: 0.8)
                )

            // Subtle calibrated micro-dots along the channel floor (never cross text)
            VStack {
                Spacer()
                HStack(spacing: 0) {
                    ForEach(1..<8, id: \.self) { idx in
                        let frac = CGFloat(idx) / 8.0
                        Spacer()
                        Circle()
                            .fill(Color.white.opacity(frac <= clamped ? 0.36 : 0.12))
                            .frame(width: 2.2, height: 2.2)
                    }
                    Spacer()
                }
                .padding(.bottom, 5)
            }
            .allowsHitTesting(false)

            // Live luminous fill
            if clamped > 0.02 {
                RoundedRectangle(cornerRadius: 14, style: .continuous)
                    .fill(
                        LinearGradient(
                            colors: [
                                accentColor.opacity(0.68 + Double(clamped) * 0.18),
                                accentColor.opacity(0.94)
                            ],
                            startPoint: .leading,
                            endPoint: .trailing
                        )
                    )
                    .frame(width: min(trackWidth, thumbWidth + inset * 2 + maxTravel * clamped))
            }

            // Sweeping animated glow border while connecting / waking Wi-Fi (no generic spinner)
            if hotspotBusy && !reduceMotion {
                SweepingGlowBorder(cornerRadius: 15, accent: accentColor)
                    .allowsHitTesting(false)
            }

            // Channel cue copy
            HStack {
                if hotspotActive {
                    Text("SLIDE OFF")
                        .font(.system(size: 10, weight: .bold, design: .monospaced))
                        .tracking(0.8)
                        .foregroundStyle(Color.black.opacity(0.76))
                        .padding(.leading, 16)
                    Spacer()
                } else if hotspotBusy {
                    Text("STARTING…")
                        .font(.system(size: 10, weight: .bold, design: .monospaced))
                        .tracking(0.8)
                        .foregroundStyle(Color.black.opacity(0.76))
                        .padding(.leading, 16)
                    Spacer()
                } else {
                    Spacer()
                    Text(coordinator.isConnected ? "SLIDE TO BEAM →" : "WAITING FOR PHONE")
                        .font(.system(size: 10, weight: .semibold, design: .monospaced))
                        .tracking(0.8)
                        .foregroundStyle(Color.white.opacity(coordinator.isConnected ? 0.50 : 0.30))
                        .padding(.trailing, 16)
                }
            }
            .allowsHitTesting(false)

            // Machined ribbed ceramic thumb
            HStack(spacing: 3.5) {
                ForEach(0..<3, id: \.self) { _ in
                    RoundedRectangle(cornerRadius: 1)
                        .fill(Color.black.opacity(0.32))
                        .frame(width: 1.8, height: 15)
                }
            }
            .frame(width: thumbWidth, height: trackHeight - inset * 2)
            .background(
                RoundedRectangle(cornerRadius: 11, style: .continuous)
                    .fill(
                        LinearGradient(
                            colors: [
                                Color(red: 0.97, green: 0.96, blue: 0.94),
                                Color(red: 0.85, green: 0.84, blue: 0.81)
                            ],
                            startPoint: .top,
                            endPoint: .bottom
                        )
                    )
                    .overlay(
                        RoundedRectangle(cornerRadius: 11, style: .continuous)
                            .stroke(Color.white.opacity(0.75), lineWidth: 0.7)
                    )
            )
            .shadow(color: Color.black.opacity(coordinator.isDraggingHotspot ? 0.45 : 0.30), radius: coordinator.isDraggingHotspot ? 8 : 4, y: 2)
            .scaleEffect(coordinator.isDraggingHotspot && !reduceMotion ? 0.97 : 1.0)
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
                        let base: CGFloat = hotspotActive ? maxTravel : 0
                        let projected = min(max((base + value.predictedEndTranslation.width) / maxTravel, 0), 1)
                        let wantOn = projected >= 0.5
                        NSHapticFeedbackManager.defaultPerformer.perform(.levelChange, performanceTime: .now)
                        withAnimation(
                            reduceMotion
                                ? .easeInOut(duration: 0.16)
                                : .spring(response: 0.70, dampingFraction: 0.82)
                        ) {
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
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(hotspotActive ? "Instant Hotspot active. Click or slide left to turn off." : "Instant Hotspot off. Click or slide right to beam.")
        .accessibilityAddTraits(.isButton)
        .onTapGesture {
            NSHapticFeedbackManager.defaultPerformer.perform(.levelChange, performanceTime: .now)
            withAnimation(
                reduceMotion
                    ? .easeInOut(duration: 0.16)
                    : .spring(response: 0.39, dampingFraction: 0.81)
            ) {
                coordinator.toggleHotspot()
            }
        }
    }

    // MARK: - 4. Live File Beam Animation Pill

    private func liveFileTransferPill(fileName: String, completed: Bool) -> some View {
        ZStack {
            HStack(spacing: 10) {
                ZStack {
                    Circle()
                        .fill((completed ? accentColor : Color(red: 0.32, green: 0.76, blue: 1.0)).opacity(0.18))
                        .frame(width: 26, height: 26)
                    Image(systemName: completed ? "checkmark" : "arrow.down.circle.fill")
                        .font(.system(size: 12, weight: .bold))
                        .foregroundStyle(completed ? accentColor : Color(red: 0.36, green: 0.78, blue: 1.0))
                        .scaleEffect(completed ? 1.0 : 0.95)
                }

                VStack(alignment: .leading, spacing: 2) {
                    Text(fileName)
                        .font(.system(size: 11.5, weight: .semibold))
                        .foregroundStyle(Color.white.opacity(0.94))
                        .lineLimit(1)
                    Text(completed ? "Saved to Downloads" : "Beaming from phone…")
                        .font(.system(size: 10, weight: .medium))
                        .foregroundStyle(completed ? accentColor : Color.white.opacity(0.54))
                }

                Spacer(minLength: 4)

                if !completed && !reduceMotion {
                    BeamStreamChevrons(color: Color(red: 0.36, green: 0.78, blue: 1.0))
                }
            }
            .padding(.horizontal, 12)
            .padding(.vertical, 9)
            .background(
                RoundedRectangle(cornerRadius: 13, style: .continuous)
                    .fill(Color.white.opacity(0.055))
            )
            .overlay(
                Group {
                    if !completed && !reduceMotion {
                        SweepingGlowBorder(cornerRadius: 13, accent: Color(red: 0.36, green: 0.78, blue: 1.0))
                    } else {
                        RoundedRectangle(cornerRadius: 13, style: .continuous)
                            .stroke(accentColor.opacity(completed ? 0.55 : 0.14), lineWidth: 1)
                    }
                }
            )
        }
    }

    // MARK: - 5. Whisper Latest Activity Row (Single Line)

    private func whisperLatestActivityRow(_ item: BridgeActivity) -> some View {
        HStack(spacing: 8) {
            Image(systemName: activitySymbol(item.kind))
                .font(.system(size: 10.5, weight: .semibold))
                .foregroundStyle(accentColor.opacity(0.85))
                .frame(width: 16)

            Text(item.title)
                .font(.system(size: 11, weight: .medium))
                .foregroundStyle(Color.white.opacity(0.76))
                .lineLimit(1)

            Spacer(minLength: 4)

            if let fileURL = item.fileURL {
                Button("Show") {
                    NSHapticFeedbackManager.defaultPerformer.perform(.alignment, performanceTime: .now)
                    coordinator.revealFile(fileURL)
                }
                .buttonStyle(.plain)
                .font(.system(size: 10.5, weight: .semibold))
                .foregroundStyle(accentColor)
            } else if let copyText = item.copyableText {
                Button("Copy") {
                    NSHapticFeedbackManager.defaultPerformer.perform(.alignment, performanceTime: .now)
                    coordinator.copyToPasteboard(copyText)
                }
                .buttonStyle(.plain)
                .font(.system(size: 10.5, weight: .semibold))
                .foregroundStyle(accentColor)
            }
        }
        .padding(.horizontal, 11)
        .padding(.vertical, 7)
        .background(
            RoundedRectangle(cornerRadius: 10, style: .continuous)
                .fill(Color.white.opacity(0.04))
                .overlay(
                    RoundedRectangle(cornerRadius: 10, style: .continuous)
                        .stroke(Color.white.opacity(0.07), lineWidth: 0.7)
                )
        )
    }

    // MARK: - 6. Compact Bluetooth Alert (Only When Needed)

    private var compactBluetoothPill: some View {
        HStack(spacing: 8) {
            Image(systemName: "bolt.horizontal.circle.fill")
                .font(.system(size: 13))
                .foregroundStyle(Color.orange)
            Text(coordinator.bluetoothState == .poweredOff ? "Bluetooth is off" : "Allow Bluetooth access")
                .font(.system(size: 11, weight: .medium))
                .foregroundStyle(Color.white.opacity(0.90))
            Spacer()
            Button("Settings") {
                NSHapticFeedbackManager.defaultPerformer.perform(.alignment, performanceTime: .now)
                coordinator.openBluetoothSettings()
            }
            .buttonStyle(.plain)
            .font(.system(size: 10.5, weight: .semibold))
            .foregroundStyle(Color.black)
            .padding(.horizontal, 9)
            .padding(.vertical, 4)
            .background(Color.orange, in: Capsule())
        }
        .padding(.horizontal, 11)
        .padding(.vertical, 8)
        .background(
            RoundedRectangle(cornerRadius: 11, style: .continuous)
                .fill(Color.orange.opacity(0.12))
                .overlay(
                    RoundedRectangle(cornerRadius: 11, style: .continuous)
                        .stroke(Color.orange.opacity(0.35), lineWidth: 0.8)
                )
        )
    }

    // MARK: - 7. Expandable Activity Drawer

    private var compactActivityDrawer: some View {
        VStack(alignment: .leading, spacing: 6) {
            HStack {
                Text("RECENT")
                    .font(.system(size: 9.5, weight: .bold, design: .monospaced))
                    .tracking(0.6)
                    .foregroundStyle(Color.white.opacity(0.42))
                Spacer()
                Button("Clear") { coordinator.clearActivities() }
                    .buttonStyle(.plain)
                    .font(.system(size: 10, weight: .medium))
                    .foregroundStyle(Color.white.opacity(0.45))
            }

            ForEach(coordinator.activities.prefix(6)) { item in
                HStack(spacing: 8) {
                    Image(systemName: activitySymbol(item.kind))
                        .font(.system(size: 10.5, weight: .semibold))
                        .foregroundStyle(accentColor.opacity(0.85))
                        .frame(width: 16)

                    VStack(alignment: .leading, spacing: 1) {
                        Text(item.title)
                            .font(.system(size: 11, weight: .medium))
                            .foregroundStyle(Color.white.opacity(0.90))
                            .lineLimit(1)
                        Text(item.subtitle)
                            .font(.system(size: 10))
                            .foregroundStyle(Color.white.opacity(0.46))
                            .lineLimit(1)
                    }

                    Spacer()

                    if let fileURL = item.fileURL {
                        Button("Show") { coordinator.revealFile(fileURL) }
                            .buttonStyle(.plain)
                            .font(.system(size: 10, weight: .semibold))
                            .foregroundStyle(accentColor)
                    } else if let copyText = item.copyableText {
                        Button("Copy") { coordinator.copyToPasteboard(copyText) }
                            .buttonStyle(.plain)
                            .font(.system(size: 10, weight: .semibold))
                            .foregroundStyle(accentColor)
                    }
                }
                .padding(.vertical, 2)
            }
        }
        .padding(11)
        .background(
            RoundedRectangle(cornerRadius: 13, style: .continuous)
                .fill(Color.white.opacity(0.045))
                .overlay(
                    RoundedRectangle(cornerRadius: 13, style: .continuous)
                        .stroke(Color.white.opacity(0.08), lineWidth: 0.7)
                )
        )
    }

    // MARK: - 8. Expandable Minimal Settings Drawer (Zero Debug Controls)

    private var compactSettingsDrawer: some View {
        VStack(spacing: 9) {
            settingsToggleRow(
                title: "Universal Clipboard",
                isOn: Binding(
                    get: { coordinator.clipboardSyncEnabled },
                    set: { coordinator.setClipboardSync($0) }
                )
            )
            Divider().background(Color.white.opacity(0.07))
            settingsToggleRow(
                title: "Auto-Join Hotspot",
                isOn: Binding(
                    get: { coordinator.autoHotspotEnabled },
                    set: { coordinator.setAutoHotspotEnabled($0) }
                )
            )
            Divider().background(Color.white.opacity(0.07))
            settingsToggleRow(
                title: "Open at Login",
                isOn: Binding(
                    get: { coordinator.launchAtLogin },
                    set: { coordinator.toggleLaunchAtLogin($0) }
                )
            )

            if !coordinator.locationAuthorized {
                Divider().background(Color.white.opacity(0.07))
                HStack {
                    Text("Wi-Fi SSID Access")
                        .font(.system(size: 11.5))
                        .foregroundStyle(Color.white.opacity(0.72))
                    Spacer()
                    Button("Allow") { coordinator.requestLocationOrOpenSettings() }
                        .buttonStyle(.plain)
                        .font(.system(size: 10.5, weight: .semibold))
                        .foregroundStyle(Color.orange)
                }
            }

            Divider().background(Color.white.opacity(0.07))

            HStack {
                Button("Reconnect") {
                    NSHapticFeedbackManager.defaultPerformer.perform(.alignment, performanceTime: .now)
                    coordinator.rescanNow()
                }
                .buttonStyle(.plain)
                .font(.system(size: 11, weight: .medium))
                .foregroundStyle(Color.white.opacity(0.66))

                Spacer()

                Button("Quit Continuity") {
                    NSApplication.shared.terminate(nil)
                }
                .buttonStyle(.plain)
                .font(.system(size: 11, weight: .medium))
                .foregroundStyle(Color.white.opacity(0.48))
            }
        }
        .padding(12)
        .background(
            RoundedRectangle(cornerRadius: 13, style: .continuous)
                .fill(Color.white.opacity(0.045))
                .overlay(
                    RoundedRectangle(cornerRadius: 13, style: .continuous)
                        .stroke(Color.white.opacity(0.08), lineWidth: 0.7)
                )
        )
    }

    private func settingsToggleRow(title: String, isOn: Binding<Bool>) -> some View {
        Button {
            NSHapticFeedbackManager.defaultPerformer.perform(.alignment, performanceTime: .now)
            withAnimation(
                reduceMotion
                    ? .easeInOut(duration: 0.14)
                    : .spring(response: 0.28, dampingFraction: 0.72)
            ) {
                isOn.wrappedValue.toggle()
            }
        } label: {
            HStack {
                Text(title)
                    .font(.system(size: 11.5, weight: .medium))
                    .foregroundStyle(Color.white.opacity(0.86))
                Spacer()
                ZStack(alignment: isOn.wrappedValue ? .trailing : .leading) {
                    Capsule()
                        .fill(isOn.wrappedValue ? accentColor : Color.white.opacity(0.14))
                        .frame(width: 30, height: 17)
                        .overlay(
                            Capsule()
                                .stroke(Color.white.opacity(isOn.wrappedValue ? 0.22 : 0.10), lineWidth: 0.6)
                        )
                    Circle()
                        .fill(Color(red: 0.96, green: 0.95, blue: 0.93))
                        .frame(width: 13, height: 13)
                        .shadow(color: Color.black.opacity(0.28), radius: 2, y: 1)
                        .padding(2)
                }
            }
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel("\(title), \(isOn.wrappedValue ? "on" : "off")")
    }

    // MARK: - Helpers

    private func triggerRewardWave() {
        guard !reduceMotion else { return }
        coordinator.rewardRingScale = 0.45
        coordinator.rewardRingOpacity = 0.65
        withAnimation(.easeOut(duration: 0.72)) {
            coordinator.rewardRingScale = 2.35
            coordinator.rewardRingOpacity = 0.0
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
}

// MARK: - Ambient Motion Primitives (GPU-Composited, Reduced-Motion Safe)

private struct AmbientStatusDot: View {
    let color: Color
    let pulsing: Bool

    var body: some View {
        ZStack {
            if pulsing {
                TimelineView(.animation) { ctx in
                    let phase = (ctx.date.timeIntervalSinceReferenceDate.truncatingRemainder(dividingBy: 2.4)) / 2.4
                    Circle()
                        .fill(color.opacity((1.0 - phase) * 0.45))
                        .frame(width: 6 + phase * 10, height: 6 + phase * 10)
                }
            }
            Circle()
                .fill(color)
                .frame(width: 6, height: 6)
        }
        .frame(width: 14, height: 14)
    }
}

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
            .stroke(color.opacity(fade * 0.22), lineWidth: 1.0)
            .frame(width: 78 + progress * 124, height: 34 + progress * 40)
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
                            Color.white.opacity(0.75),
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
                    let opacity = max(0.2, 1.0 - dist * 0.65)
                    Image(systemName: "chevron.right")
                        .font(.system(size: 8.5, weight: .bold))
                        .foregroundStyle(color.opacity(opacity))
                }
            }
        }
    }
}
