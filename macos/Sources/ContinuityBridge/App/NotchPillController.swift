import AppKit
import ContinuityBridgeCore
import SwiftUI

/// Observable store for the MacBook Notch Pill ("Continuity Island") — zero `@State` macros for CLT SwiftUI parity.
@MainActor
public final class NotchPillStore: ObservableObject {
    @Published public var activeItem: NotchPillItem?
    @Published public var isExpanded: Bool = false
    @Published public var isHovered: Bool = false
    @Published public var hasPhysicalNotch: Bool = false
    @Published public var notchWidth: CGFloat = 176
    @Published public var notchHeight: CGFloat = 32

    public var onRevealFile: ((URL) -> Void)?
    public var onDismissTapped: (() -> Void)?
    public var onHoverChanged: ((Bool) -> Void)?

    public init() {}
}

/// Borderless, non-activating `NSPanel` anchored seamlessly to the MacBook camera notch (or top-center menu bar).
@MainActor
public final class NotchPillController {
    private let store = NotchPillStore()
    private var stateMachine = NotchPillStateMachine()
    private var panel: NSPanel?
    private var dismissTask: Task<Void, Never>?
    private var hidePanelTask: Task<Void, Never>?

    public var onRevealFile: ((URL) -> Void)? {
        didSet { store.onRevealFile = onRevealFile }
    }

    public init() {
        store.onDismissTapped = { [weak self] in
            self?.dismissNow()
        }
        store.onHoverChanged = { [weak self] hovered in
            self?.handleHover(hovered)
        }
    }

    public func present(_ kind: NotchPillItem.Kind) {
        let item = NotchPillItem(kind: kind)
        let action = stateMachine.present(item)
        apply(action)
    }

    public func dismissNow() {
        let action = stateMachine.dismissNow()
        apply(action)
    }

    private func handleHover(_ hovered: Bool) {
        store.isHovered = hovered
        let action = stateMachine.setHovered(hovered)
        apply(action)
    }

    private func apply(_ action: NotchPillStateMachine.Action) {
        switch action {
        case .none:
            break

        case .show(let item, let dismissAfter):
            dismissTask?.cancel()
            hidePanelTask?.cancel()
            ensurePanelPositioned()
            store.activeItem = item
            panel?.orderFrontRegardless()
            withAnimation(.spring(response: 0.36, dampingFraction: 0.76)) {
                store.isExpanded = true
            }
            if let delay = dismissAfter {
                scheduleDismiss(after: delay)
            }

        case .scheduleDismiss(let after):
            scheduleDismiss(after: after)

        case .cancelDismiss:
            dismissTask?.cancel()
            dismissTask = nil

        case .hide:
            dismissTask?.cancel()
            dismissTask = nil
            withAnimation(.spring(response: 0.32, dampingFraction: 0.86)) {
                store.isExpanded = false
            }
            hidePanelTask?.cancel()
            hidePanelTask = Task { @MainActor [weak self] in
                try? await Task.sleep(nanoseconds: 340_000_000)
                guard !Task.isCancelled, let self, !self.store.isExpanded else { return }
                self.store.activeItem = nil
                self.panel?.orderOut(nil)
            }
        }
    }

    private func scheduleDismiss(after seconds: TimeInterval) {
        dismissTask?.cancel()
        dismissTask = Task { @MainActor [weak self] in
            try? await Task.sleep(nanoseconds: UInt64(seconds * 1_000_000_000))
            guard !Task.isCancelled, let self else { return }
            let action = self.stateMachine.dismissTimerFired()
            self.apply(action)
        }
    }

    private func ensurePanelPositioned() {
        let screen = NSScreen.main ?? NSScreen.screens.first
        guard let screen else { return }

        let hasNotch: Bool
        let detectedNotchW: CGFloat
        let detectedNotchH: CGFloat
        if let left = screen.auxiliaryTopLeftArea, let right = screen.auxiliaryTopRightArea {
            hasNotch = true
            detectedNotchW = max(140, screen.frame.width - left.width - right.width)
            detectedNotchH = max(28, min(left.height, 42))
        } else {
            hasNotch = false
            detectedNotchW = 160
            detectedNotchH = 26
        }

        store.hasPhysicalNotch = hasNotch
        store.notchWidth = detectedNotchW
        store.notchHeight = detectedNotchH

        let panelW: CGFloat = 380
        let panelH: CGFloat = hasNotch ? 92 : 76
        let originX = screen.frame.midX - panelW / 2.0
        let originY = hasNotch
            ? (screen.frame.maxY - panelH)
            : (screen.visibleFrame.maxY - panelH - 6)
        let frame = NSRect(x: originX, y: originY, width: panelW, height: panelH)

        if let existing = panel {
            existing.setFrame(frame, display: true)
            return
        }

        let newPanel = NSPanel(
            contentRect: frame,
            styleMask: [.borderless, .nonactivatingPanel],
            backing: .buffered,
            defer: false
        )
        newPanel.level = .statusBar
        newPanel.backgroundColor = .clear
        newPanel.isOpaque = false
        newPanel.hasShadow = false
        newPanel.hidesOnDeactivate = false
        newPanel.collectionBehavior = [.canJoinAllSpaces, .fullScreenAuxiliary, .ignoresCycle, .stationary]
        newPanel.contentView = NSHostingView(rootView: NotchPillView(store: store))
        self.panel = newPanel
    }
}

/// Dynamic-Island-inspired MacBook Notch Pill view with smooth spring bloom, warm glass accents,
/// sweeping transfer glow, and hover-to-read persistence.
public struct NotchPillView: View {
    @ObservedObject var store: NotchPillStore
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    public init(store: NotchPillStore) {
        self.store = store
    }

    private var accentColor: Color {
        guard let item = store.activeItem else { return Color(red: 0.92, green: 0.48, blue: 0.56) }
        switch item.kind {
        case .clipboardFromPhone, .clipboardToPhone:
            return Color(red: 0.94, green: 0.50, blue: 0.59) // Warm signature rose-blush
        case .otpCopied:
            return Color(red: 0.98, green: 0.72, blue: 0.28) // Warm amber gold
        case .fileReceiving:
            return Color(red: 0.36, green: 0.78, blue: 1.0)  // Crisp beam cyan
        case .fileSaved, .hotspotBeaming:
            return Color(red: 0.24, green: 0.92, blue: 0.56) // Signal emerald
        case .hotspotWakingWifi:
            return Color(red: 0.36, green: 0.84, blue: 0.72) // Teal wake
        case .hotspotStopped:
            return Color.white.opacity(0.65)
        }
    }

    private var iconName: String {
        guard let item = store.activeItem else { return "sparkles" }
        switch item.kind {
        case .clipboardFromPhone(_, let isUrl): return isUrl ? "link" : "doc.on.clipboard.fill"
        case .clipboardToPhone(_, let isUrl): return isUrl ? "arrow.up.right.circle.fill" : "arrow.up.doc.on.clipboard"
        case .otpCopied: return "key.fill"
        case .fileReceiving: return "arrow.down.circle.fill"
        case .fileSaved: return "checkmark.circle.fill"
        case .hotspotWakingWifi: return "wifi"
        case .hotspotBeaming: return "personalhotspot"
        case .hotspotStopped: return "personalhotspot.slash"
        }
    }

    private var pillWidth: CGFloat {
        store.isExpanded ? 336 : max(148, store.notchWidth)
    }

    private var pillHeight: CGFloat {
        if store.hasPhysicalNotch {
            return store.isExpanded ? (store.notchHeight + 48) : store.notchHeight
        }
        return store.isExpanded ? 54 : 10
    }

    public var body: some View {
        VStack(spacing: 0) {
            ZStack(alignment: .bottom) {
                // Seamless matte-black notch housing that melts cleanly into the MacBook bezel
                UnevenRoundedRectangle(
                    topLeadingRadius: store.hasPhysicalNotch ? 0 : 22,
                    bottomLeadingRadius: store.isExpanded ? 22 : 14,
                    bottomTrailingRadius: store.isExpanded ? 22 : 14,
                    topTrailingRadius: store.hasPhysicalNotch ? 0 : 22,
                    style: .continuous
                )
                .fill(Color(red: 0.035, green: 0.032, blue: 0.038))
                .overlay(
                    UnevenRoundedRectangle(
                        topLeadingRadius: store.hasPhysicalNotch ? 0 : 22,
                        bottomLeadingRadius: store.isExpanded ? 22 : 14,
                        bottomTrailingRadius: store.isExpanded ? 22 : 14,
                        topTrailingRadius: store.hasPhysicalNotch ? 0 : 22,
                        style: .continuous
                    )
                    .fill(
                        LinearGradient(
                            colors: [Color.clear, accentColor.opacity(store.isExpanded ? 0.14 : 0.0)],
                            startPoint: .top,
                            endPoint: .bottom
                        )
                    )
                )
                .overlay(
                    Group {
                        if let item = store.activeItem, item.isOngoing, store.isExpanded, !reduceMotion {
                            NotchSweepingEdge(
                                topRadius: store.hasPhysicalNotch ? 0 : 22,
                                bottomRadius: 22,
                                accent: accentColor
                            )
                        } else {
                            UnevenRoundedRectangle(
                                topLeadingRadius: store.hasPhysicalNotch ? 0 : 22,
                                bottomLeadingRadius: store.isExpanded ? 22 : 14,
                                bottomTrailingRadius: store.isExpanded ? 22 : 14,
                                topTrailingRadius: store.hasPhysicalNotch ? 0 : 22,
                                style: .continuous
                            )
                            .stroke(
                                accentColor.opacity(store.isExpanded ? 0.34 : 0.0),
                                lineWidth: 0.9
                            )
                        }
                    }
                )

                // Content tucked cleanly beneath the camera notch
                if let item = store.activeItem {
                    HStack(spacing: 11) {
                        ZStack {
                            Circle()
                                .fill(accentColor.opacity(0.18))
                                .frame(width: 28, height: 28)
                            Image(systemName: iconName)
                                .font(.system(size: 12.5, weight: .semibold))
                                .foregroundStyle(accentColor)
                        }

                        VStack(alignment: .leading, spacing: 1.5) {
                            Text(item.title)
                                .font(
                                    isOtp(item)
                                        ? .system(size: 14, weight: .bold, design: .monospaced)
                                        : .system(size: 12, weight: .semibold)
                                )
                                .foregroundStyle(Color.white.opacity(0.96))
                                .lineLimit(1)

                            Text(item.subtitle)
                                .font(.system(size: 10.5, weight: .medium))
                                .foregroundStyle(Color.white.opacity(0.60))
                                .lineLimit(1)
                                .truncationMode(.tail)
                        }

                        Spacer(minLength: 4)

                        if let revealPath = item.revealFilePath {
                            Button("Show") {
                                NSHapticFeedbackManager.defaultPerformer.perform(.alignment, performanceTime: .now)
                                store.onRevealFile?(URL(fileURLWithPath: revealPath))
                                store.onDismissTapped?()
                            }
                            .buttonStyle(.plain)
                            .font(.system(size: 10.5, weight: .semibold))
                            .foregroundStyle(Color.black)
                            .padding(.horizontal, 9)
                            .padding(.vertical, 4)
                            .background(accentColor, in: Capsule())
                        } else if item.isOngoing && !reduceMotion {
                            NotchStreamChevrons(color: accentColor)
                        } else if isOtp(item) {
                            Text("⌘V")
                                .font(.system(size: 10, weight: .bold, design: .monospaced))
                                .foregroundStyle(accentColor)
                                .padding(.horizontal, 7)
                                .padding(.vertical, 3)
                                .background(accentColor.opacity(0.16), in: Capsule())
                        }
                    }
                    .padding(.horizontal, 14)
                    .padding(.bottom, 10)
                    .opacity(store.isExpanded ? 1.0 : 0.0)
                    .scaleEffect(store.isExpanded || reduceMotion ? 1.0 : 0.92)
                }
            }
            .frame(width: pillWidth, height: pillHeight)
            .shadow(color: Color.black.opacity(store.isExpanded ? 0.50 : 0.0), radius: 18, y: 8)
            .opacity(store.isExpanded || store.hasPhysicalNotch ? (store.activeItem == nil ? 0 : 1) : 0)
            .onHover { store.onHoverChanged?($0) }
            .onTapGesture {
                store.onDismissTapped?()
            }

            Spacer(minLength: 0)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
        .animation(
            reduceMotion ? .easeInOut(duration: 0.16) : .spring(response: 0.36, dampingFraction: 0.76),
            value: store.isExpanded
        )
    }

    private func isOtp(_ item: NotchPillItem) -> Bool {
        if case .otpCopied = item.kind { return true }
        return false
    }
}

private struct NotchSweepingEdge: View {
    let topRadius: CGFloat
    let bottomRadius: CGFloat
    let accent: Color

    var body: some View {
        TimelineView(.animation) { ctx in
            let angle = (ctx.date.timeIntervalSinceReferenceDate.truncatingRemainder(dividingBy: 2.0)) * 180.0
            UnevenRoundedRectangle(
                topLeadingRadius: topRadius,
                bottomLeadingRadius: bottomRadius,
                bottomTrailingRadius: bottomRadius,
                topTrailingRadius: topRadius,
                style: .continuous
            )
            .strokeBorder(
                AngularGradient(
                    gradient: Gradient(colors: [
                        accent.opacity(0.08),
                        accent.opacity(0.95),
                        Color.white.opacity(0.80),
                        accent.opacity(0.08)
                    ]),
                    center: .center,
                    angle: .degrees(angle)
                ),
                lineWidth: 1.5
            )
        }
    }
}

private struct NotchStreamChevrons: View {
    let color: Color

    var body: some View {
        TimelineView(.animation) { ctx in
            let phase = (ctx.date.timeIntervalSinceReferenceDate * 2.6).truncatingRemainder(dividingBy: 3.0)
            HStack(spacing: 1.5) {
                ForEach(0..<3, id: \.self) { idx in
                    let dist = abs(phase - Double(idx))
                    let opacity = max(0.20, 1.0 - dist * 0.65)
                    Image(systemName: "chevron.right")
                        .font(.system(size: 8.5, weight: .bold))
                        .foregroundStyle(color.opacity(opacity))
                }
            }
        }
    }
}
