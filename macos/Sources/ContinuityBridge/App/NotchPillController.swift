import AppKit
import ContinuityBridgeCore
import SwiftUI

/// Observable store for the MacBook Notch Pill ("Continuity Island") — zero `@State` macros for CLT SwiftUI parity.
@MainActor
public final class NotchPillStore: ObservableObject {
    @Published public var activeItem: NotchPillItem?
    @Published public var isExpanded: Bool = false
    @Published public var isHovered: Bool = false
    @Published public var isHoveringShowButton: Bool = false
    @Published public var isHoveringActionButton: Bool = false
    @Published public var hasPhysicalNotch: Bool = false
    @Published public var notchWidth: CGFloat = 176
    @Published public var notchHeight: CGFloat = 32

    public var onRevealFile: ((URL) -> Void)?
    public var onOpenHub: (() -> Void)?
    public var onCopyOtp: ((String) -> Void)?
    public var onDismissTapped: (() -> Void)?
    public var onHoverChanged: ((Bool) -> Void)?

    public init() {}

    /// Exact rendered pill size matching `NotchPillView` so hit-testing passes clicks in the transparent shadow buffer through.
    public var renderedPillSize: CGSize {
        let isPhoneNotif: Bool = {
            if case .phoneNotification = activeItem?.kind { return true }
            return false
        }()
        let bandH: CGFloat = hasPhysicalNotch ? (isPhoneNotif ? 58 : 52) : (isPhoneNotif ? 62 : 56)
        let w: CGFloat = isExpanded ? 352 : max(152, notchWidth)
        let h: CGFloat = hasPhysicalNotch
            ? (isExpanded ? (notchHeight + bandH) : notchHeight)
            : (isExpanded ? bandH : 10)
        return CGSize(width: w, height: h)
    }
}

/// Custom non-activating `NSPanel` that refuses AppKit menu-bar clamping so the Notch Pill
/// stays locked flush against the MacBook camera bezel and never drifts toward screen center.
private final class NotchBezelPanel: NSPanel {
    override func constrainFrameRect(_ frameRect: NSRect, to screen: NSScreen?) -> NSRect {
        frameRect
    }
}

/// Custom `NSHostingView` that restricts mouse hit-testing strictly to the visible rendered pill rect,
/// allowing clicks inside the surrounding transparent shadow buffer to pass straight through to the
/// macOS menu bar and underlying app toolbars (`[S2-03]`).
private final class NotchHitFilterHostingView<Content: View>: NSHostingView<Content> {
    var pillHitRectProvider: (() -> NSRect)?

    override func hitTest(_ point: NSPoint) -> NSView? {
        let local = convert(point, from: superview)
        guard let hitRect = pillHitRectProvider?(), hitRect.width > 0, hitRect.height > 0 else {
            return nil
        }
        guard hitRect.contains(local) else {
            return nil
        }
        return super.hitTest(point)
    }
}

/// Borderless, non-activating `NSPanel` anchored seamlessly to the MacBook camera notch (or top-center menu bar).
@MainActor
public final class NotchPillController: NSObject {
    private let store = NotchPillStore()
    private var stateMachine = NotchPillStateMachine()
    private var panel: NSPanel?
    private weak var lockedScreen: NSScreen?
    private var dismissTask: Task<Void, Never>?
    private var hidePanelTask: Task<Void, Never>?

    public var onRevealFile: ((URL) -> Void)? {
        didSet { store.onRevealFile = onRevealFile }
    }

    public var onOpenHub: (() -> Void)? {
        didSet { store.onOpenHub = onOpenHub }
    }

    public var onCopyOtp: ((String) -> Void)? {
        didSet { store.onCopyOtp = onCopyOtp }
    }

    /// Live visibility callback from `BridgeCoordinator` (`isPopoverOpen || isHubWindowOpen`).
    public var isPopoverVisibleProvider: (() -> Bool)?

    public override init() {
        super.init()
        store.onDismissTapped = { [weak self] in
            self?.dismissNow()
        }
        store.onHoverChanged = { [weak self] hovered in
            self?.handleHover(hovered)
        }
        NotificationCenter.default.addObserver(
            self,
            selector: #selector(handleScreenParametersChanged),
            name: NSApplication.didChangeScreenParametersNotification,
            object: NSApp
        )
    }

    deinit {
        NotificationCenter.default.removeObserver(self)
    }

    public func setSuppressed(_ suppressed: Bool) {
        let action = stateMachine.setSuppressed(suppressed)
        if suppressed {
            hideImmediately(clearStateMachine: false)
            return
        }
        apply(action)
    }

    public func present(_ kind: NotchPillItem.Kind) {
        if stateMachine.isSuppressed || isAppWindowCurrentlyVisible() {
            if panel?.isVisible == true || store.activeItem != nil || store.isExpanded || stateMachine.currentItem != nil {
                hideImmediately(clearStateMachine: true)
            }
            return
        }
        let item = NotchPillItem(kind: kind)
        let action = stateMachine.present(item)
        apply(action)
    }

    public func dismissNow() {
        let action = stateMachine.dismissNow()
        apply(action)
    }

    private func hideImmediately(clearStateMachine: Bool) {
        if clearStateMachine {
            _ = stateMachine.dismissNow()
        }
        dismissTask?.cancel()
        dismissTask = nil
        hidePanelTask?.cancel()
        hidePanelTask = nil
        lockedScreen = nil
        store.isHovered = false
        store.isHoveringShowButton = false
        store.isHoveringActionButton = false
        store.isExpanded = false
        store.activeItem = nil
        panel?.ignoresMouseEvents = true
        panel?.orderOut(nil)
    }

    private func isAppWindowCurrentlyVisible() -> Bool {
        if isPopoverVisibleProvider?() == true {
            return true
        }
        // Belt-and-suspenders check for visible non-minimized Continuity windows on the active Space:
        // ignore our own Notch Pill panel and tiny NSStatusBarWindow menu bar icons (`[S2-02]`).
        return NSApp.windows.contains { window in
            guard window !== panel,
                  window.isVisible,
                  !window.isMiniaturized,
                  window.isOnActiveSpace,
                  window.occlusionState.contains(.visible),
                  window.alphaValue > 0.01 else { return false }
            let className = NSStringFromClass(type(of: window))
            if className.contains("NSStatusBarWindow") { return false }
            return window.frame.height > 80 && window.frame.width > 120
        }
    }

    @objc private func handleScreenParametersChanged() {
        Task { @MainActor [weak self] in
            guard let self else { return }
            guard self.store.isExpanded || self.panel?.isVisible == true else {
                self.lockedScreen = nil
                return
            }
            // If locked screen disconnected or resized, re-anchor immediately so the pill never strands mid-screen (`[S2-03]`).
            if let current = self.lockedScreen, !NSScreen.screens.contains(current) {
                self.lockedScreen = nil
            }
            if let frame = self.ensurePanelPositioned(allowScreenSwitch: self.lockedScreen == nil) {
                self.panel?.setFrame(frame, display: true, animate: false)
            }
        }
    }

    private func handleHover(_ hovered: Bool) {
        store.isHovered = hovered
        let action = stateMachine.setHovered(hovered)
        apply(action)
    }

    private func bloomAnimation(expanding: Bool) -> Animation {
        if NSWorkspace.shared.accessibilityDisplayShouldReduceMotion {
            return .easeInOut(duration: 0.16)
        }
        return expanding
            ? .spring(response: 0.36, dampingFraction: 0.78)
            : .spring(response: 0.32, dampingFraction: 0.86)
    }

    private func apply(_ action: NotchPillStateMachine.Action) {
        switch action {
        case .none:
            break

        case .show(let item, let dismissAfter):
            dismissTask?.cancel()
            hidePanelTask?.cancel()
            let wasAlreadyExpanded = store.isExpanded && panel?.isVisible == true
            store.activeItem = item
            guard let targetFrame = ensurePanelPositioned(allowScreenSwitch: !wasAlreadyExpanded) else { return }
            panel?.ignoresMouseEvents = false
            panel?.setFrame(targetFrame, display: true, animate: false)
            panel?.orderFrontRegardless()
            panel?.setFrame(targetFrame, display: true, animate: false)
            if isRewardState(item.kind) {
                NSHapticFeedbackManager.defaultPerformer.perform(.levelChange, performanceTime: .now)
            }
            withAnimation(bloomAnimation(expanding: true)) {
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
            panel?.ignoresMouseEvents = true
            withAnimation(bloomAnimation(expanding: false)) {
                store.isExpanded = false
            }
            hidePanelTask?.cancel()
            hidePanelTask = Task { @MainActor [weak self] in
                try? await Task.sleep(nanoseconds: 340_000_000)
                guard !Task.isCancelled, let self, !self.store.isExpanded else { return }
                self.lockedScreen = nil
                self.store.activeItem = nil
                self.store.isHovered = false
                self.store.isHoveringShowButton = false
                self.store.isHoveringActionButton = false
                self.panel?.ignoresMouseEvents = true
                self.panel?.orderOut(nil)
            }
        }
    }

    private func isRewardState(_ kind: NotchPillItem.Kind) -> Bool {
        switch kind {
        case .fileSaved, .hotspotBeaming, .otpCopied:
            return true
        case .phoneNotification(_, _, _, _, let otp):
            return otp != nil && !(otp?.isEmpty ?? true)
        default:
            return false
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

    /// Deterministic target screen resolution for an `LSUIElement` menu bar app:
    /// locked screen while already expanded -> cursor display -> built-in notched display -> `NSScreen.main` -> first screen.
    private func resolveTargetScreen(allowScreenSwitch: Bool) -> NSScreen? {
        if !allowScreenSwitch, let locked = lockedScreen, NSScreen.screens.contains(locked) {
            return locked
        }
        let mouseLocation = NSEvent.mouseLocation
        let chosen: NSScreen?
        if let cursorScreen = NSScreen.screens.first(where: { $0.frame.contains(mouseLocation) }) {
            chosen = cursorScreen
        } else if let notchedScreen = NSScreen.screens.first(where: {
            $0.auxiliaryTopLeftArea != nil && $0.auxiliaryTopRightArea != nil
        }) {
            chosen = notchedScreen
        } else {
            chosen = NSScreen.main ?? NSScreen.screens.first
        }
        lockedScreen = chosen
        return chosen
    }

    @discardableResult
    private func ensurePanelPositioned(allowScreenSwitch: Bool = true) -> NSRect? {
        guard let screen = resolveTargetScreen(allowScreenSwitch: allowScreenSwitch) else { return nil }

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

        // Generous shadow buffer so the drop shadow never clips (passthrough hit-testing ignores margins).
        let panelW: CGFloat = 424
        let panelH: CGFloat = hasNotch ? (detectedNotchH + 94) : 100
        let originX = (screen.frame.midX - panelW / 2.0).rounded()
        let originY = (hasNotch
            ? (screen.frame.maxY - panelH)
            : (screen.visibleFrame.maxY - panelH - 6)).rounded()
        let frame = NSRect(x: originX, y: originY, width: panelW, height: panelH)

        if let existing = panel {
            existing.setFrame(frame, display: true, animate: false)
            return frame
        }

        let newPanel = NotchBezelPanel(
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
        newPanel.isMovable = false
        newPanel.isMovableByWindowBackground = false
        newPanel.ignoresMouseEvents = true
        newPanel.animationBehavior = .none
        newPanel.collectionBehavior = [.canJoinAllSpaces, .fullScreenAuxiliary, .ignoresCycle, .stationary]

        // Disable SwiftUI intrinsic window resizing so expanding/collapsing never shifts the panel toward center.
        let hostingView = NotchHitFilterHostingView(rootView: NotchPillView(store: store))
        hostingView.sizingOptions = []
        hostingView.frame = NSRect(origin: .zero, size: frame.size)
        hostingView.autoresizingMask = [.width, .height]
        hostingView.pillHitRectProvider = { [weak self, weak hostingView] in
            guard let self, let view = hostingView, self.store.isExpanded else { return .zero }
            let pillSize = self.store.renderedPillSize
            let x = (view.bounds.width - pillSize.width) / 2.0
            // `NSHostingView` is flipped (`y = 0` at top), whereas non-flipped AppKit views place top at `height - pillH` (`[S2-17]`).
            let y: CGFloat = view.isFlipped ? 0 : (view.bounds.height - pillSize.height)
            return NSRect(x: x, y: y, width: pillSize.width, height: pillSize.height)
        }
        newPanel.contentView = hostingView
        newPanel.setFrame(frame, display: true, animate: false)
        self.panel = newPanel
        return frame
    }
}

/// Dynamic-Island-inspired MacBook Notch Pill ("Continuity Island"):
/// - Melts seamlessly from `#000000` hardware camera bezel black into smoked-rose obsidian glass.
/// - Inner content clipped strictly to `pillShape` before drop shadow so collapse animations never overflow (`[S2-03]`).
/// - Crisp spring bloom, sweeping conic border while beaming, hover-to-read retention, exact clipboard preview,
///   monospaced tabular 2FA OTP (`842 916`), 1-tap `Show` on saved files, and mirrored phone notification alerts.
public struct NotchPillView: View {
    @ObservedObject var store: NotchPillStore
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    public init(store: NotchPillStore) {
        self.store = store
    }

    private var accentColor: Color {
        guard let item = store.activeItem else { return Color(red: 0.941, green: 0.471, blue: 0.553) }
        switch item.kind {
        case .clipboardFromPhone, .clipboardToPhone:
            return Color(red: 0.941, green: 0.471, blue: 0.553) // Unified Rose #F0788D
        case .otpCopied:
            return Color(red: 1.000, green: 0.624, blue: 0.263) // Unified Amber #FF9F43
        case .fileReceiving:
            return Color(red: 0.353, green: 0.784, blue: 0.980) // Unified Cyan #5AC8FA
        case .fileSaved, .hotspotBeaming:
            return Color(red: 0.204, green: 0.863, blue: 0.541) // Unified Mint #34DC8A
        case .hotspotWakingWifi:
            return Color(red: 0.290, green: 0.840, blue: 0.740) // Wake Teal
        case .hotspotStopped:
            return Color(red: 0.784, green: 0.718, blue: 0.737) // Unified Secondary Ink #C8B7BC
        case .phoneNotification(_, _, _, let isMessage, let otpCode):
            if let otp = otpCode, !otp.isEmpty {
                return Color(red: 1.000, green: 0.624, blue: 0.263) // Amber #FF9F43
            }
            return isMessage
                ? Color(red: 0.204, green: 0.863, blue: 0.541)     // Mint #34DC8A
                : Color(red: 0.941, green: 0.471, blue: 0.553)     // Rose #F0788D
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
        case .phoneNotification(_, _, _, let isMessage, let otpCode):
            if let otp = otpCode, !otp.isEmpty { return "key.fill" }
            return isMessage ? "message.fill" : "bell.badge.fill"
        }
    }

    private var isPhoneNotificationActive: Bool {
        if case .phoneNotification = store.activeItem?.kind { return true }
        return false
    }

    private var contentBandHeight: CGFloat {
        store.hasPhysicalNotch
            ? (isPhoneNotificationActive ? 58 : 52)
            : (isPhoneNotificationActive ? 62 : 56)
    }

    private var pillWidth: CGFloat {
        store.renderedPillSize.width
    }

    private var pillHeight: CGFloat {
        store.renderedPillSize.height
    }

    private var pillShape: UnevenRoundedRectangle {
        UnevenRoundedRectangle(
            topLeadingRadius: store.hasPhysicalNotch ? 0 : 22,
            bottomLeadingRadius: store.isExpanded ? 22 : 14,
            bottomTrailingRadius: store.isExpanded ? 22 : 14,
            topTrailingRadius: store.hasPhysicalNotch ? 0 : 22,
            style: .continuous
        )
    }

    public var body: some View {
        VStack(spacing: 0) {
            ZStack(alignment: .top) {
                // Seamless hardware bezel black melting into smoked-rose obsidian housing
                pillShape
                    .fill(
                        LinearGradient(
                            colors: store.hasPhysicalNotch
                                ? [Color.black, Color.black, Color(red: 0.055, green: 0.045, blue: 0.053)]
                                : [Color(red: 0.065, green: 0.052, blue: 0.062), Color(red: 0.038, green: 0.032, blue: 0.038)],
                            startPoint: .top,
                            endPoint: .bottom
                        )
                    )
                    .overlay(
                        pillShape
                            .fill(
                                RadialGradient(
                                    colors: [
                                        accentColor.opacity(store.isExpanded ? 0.16 : 0.0),
                                        Color.clear
                                    ],
                                    center: UnitPoint(x: 0.16, y: 0.94),
                                    startRadius: 4,
                                    endRadius: 138
                                )
                            )
                            .mask(
                                LinearGradient(
                                    stops: store.hasPhysicalNotch
                                        ? [
                                            .init(color: .clear, location: 0.0),
                                            .init(color: .clear, location: 0.30),
                                            .init(color: .black, location: 0.56),
                                            .init(color: .black, location: 1.0)
                                        ]
                                        : [
                                            .init(color: .black, location: 0.0),
                                            .init(color: .black, location: 1.0)
                                        ],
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
                                    accent: accentColor,
                                    fadeTopEdge: store.hasPhysicalNotch
                                )
                            } else {
                                pillShape
                                    .strokeBorder(
                                        LinearGradient(
                                            stops: store.hasPhysicalNotch
                                                ? [
                                                    .init(color: Color.clear, location: 0.0),
                                                    .init(color: Color.clear, location: 0.24),
                                                    .init(color: accentColor.opacity(store.isExpanded ? 0.38 : 0.0), location: 0.72),
                                                    .init(color: accentColor.opacity(store.isExpanded ? 0.42 : 0.0), location: 1.0)
                                                ]
                                                : [
                                                    .init(color: accentColor.opacity(0.28), location: 0.0),
                                                    .init(color: accentColor.opacity(store.isExpanded ? 0.38 : 0.0), location: 1.0)
                                                ],
                                            startPoint: .top,
                                            endPoint: .bottom
                                        ),
                                        lineWidth: 0.9
                                    )
                            }
                        }
                    )

                // Content band positioned cleanly beneath the physical camera notch
                VStack(spacing: 0) {
                    if store.hasPhysicalNotch {
                        Spacer()
                            .frame(height: store.notchHeight)
                    }

                    if let item = store.activeItem {
                        pillContentRow(item)
                            .frame(height: contentBandHeight)
                            .padding(.horizontal, 14)
                            .opacity(store.isExpanded ? 1.0 : 0.0)
                            .scaleEffect(store.isExpanded || reduceMotion ? 1.0 : 0.93)
                    }
                }
            }
            .frame(width: pillWidth, height: pillHeight)
            .clipShape(pillShape)
            .shadow(color: Color.black.opacity(store.isExpanded ? 0.56 : 0.0), radius: 18, y: 8)
            .opacity(store.isExpanded || store.hasPhysicalNotch ? (store.activeItem == nil ? 0 : 1) : 0)
            .onHover { store.onHoverChanged?($0) }
            .onTapGesture {
                if case .phoneNotification = store.activeItem?.kind {
                    store.onOpenHub?()
                }
                store.onDismissTapped?()
            }

            Spacer(minLength: 0)
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
        .animation(
            reduceMotion ? .easeInOut(duration: 0.16) : .spring(response: 0.36, dampingFraction: 0.78),
            value: store.isExpanded
        )
        .animation(
            reduceMotion ? .easeInOut(duration: 0.16) : .spring(response: 0.32, dampingFraction: 0.80),
            value: store.activeItem
        )
    }

    @ViewBuilder
    private func pillContentRow(_ item: NotchPillItem) -> some View {
        HStack(spacing: 11) {
            ZStack {
                Circle()
                    .fill(accentColor.opacity(0.18))
                    .frame(width: 30, height: 30)
                    .overlay(
                        Circle()
                            .stroke(accentColor.opacity(0.32), lineWidth: 0.7)
                    )
                Image(systemName: iconName)
                    .font(.system(size: 13, weight: .semibold))
                    .foregroundStyle(accentColor)
            }

            if case .phoneNotification = item.kind, let appName = item.notificationAppName {
                VStack(alignment: .leading, spacing: 1) {
                    Text(appName.uppercased())
                        .font(.system(size: 8.5, weight: .bold, design: .rounded))
                        .tracking(0.65)
                        .foregroundStyle(accentColor.opacity(0.95))
                        .lineLimit(1)

                    Text(item.title)
                        .font(.system(size: 12, weight: .semibold))
                        .foregroundStyle(Color.white.opacity(0.97))
                        .lineLimit(1)
                        .truncationMode(.tail)

                    Text(item.subtitle)
                        .font(.system(size: 10.5, weight: .medium))
                        .foregroundStyle(Color.white.opacity(0.66))
                        .lineLimit(1)
                        .truncationMode(.tail)
                }
            } else if isClipboard(item) {
                VStack(alignment: .leading, spacing: 1.5) {
                    Text(item.title.uppercased())
                        .font(.system(size: 9, weight: .bold, design: .rounded))
                        .tracking(0.65)
                        .foregroundStyle(accentColor.opacity(0.92))
                        .lineLimit(1)

                    Text(item.subtitle)
                        .font(.system(size: 12.5, weight: .semibold))
                        .foregroundStyle(Color.white.opacity(0.97))
                        .lineLimit(1)
                        .truncationMode(.tail)
                }
            } else {
                VStack(alignment: .leading, spacing: 1.5) {
                    Text(item.title)
                        .font(
                            isOtp(item)
                                ? .system(size: 15, weight: .bold, design: .monospaced)
                                : .system(size: 12.5, weight: .semibold)
                        )
                        .tracking(isOtp(item) ? 0.6 : -0.1)
                        .foregroundStyle(Color.white.opacity(0.97))
                        .lineLimit(1)

                    Text(item.subtitle)
                        .font(.system(size: 10.5, weight: .medium))
                        .foregroundStyle(
                            isSavedOrBeaming(item)
                                ? accentColor.opacity(0.90)
                                : Color.white.opacity(0.64)
                        )
                        .lineLimit(1)
                        .truncationMode(.tail)
                }
            }

            Spacer(minLength: 4)

            trailingAccessory(for: item)
        }
    }

    @ViewBuilder
    private func trailingAccessory(for item: NotchPillItem) -> some View {
        if let revealPath = item.revealFilePath {
            Button("Show") {
                NSHapticFeedbackManager.defaultPerformer.perform(.alignment, performanceTime: .now)
                store.onRevealFile?(URL(fileURLWithPath: revealPath))
                store.onDismissTapped?()
            }
            .buttonStyle(.plain)
            .font(.system(size: 10.5, weight: .bold))
            .foregroundStyle(Color.black.opacity(0.90))
            .padding(.horizontal, 10)
            .padding(.vertical, 4.5)
            .background(
                accentColor.opacity(store.isHoveringShowButton ? 1.0 : 0.92),
                in: Capsule()
            )
            .scaleEffect(store.isHoveringShowButton && !reduceMotion ? 1.04 : 1.0)
            .onHover { store.isHoveringShowButton = $0 }
            .accessibilityLabel("Show saved file in Finder")
        } else if case .phoneNotification = item.kind {
            if let otp = item.notificationOtpCode {
                Button("⌘V") {
                    NSHapticFeedbackManager.defaultPerformer.perform(.alignment, performanceTime: .now)
                    store.onCopyOtp?(otp)
                    store.onDismissTapped?()
                }
                .buttonStyle(.plain)
                .font(.system(size: 10, weight: .bold, design: .monospaced))
                .foregroundStyle(accentColor)
                .padding(.horizontal, 8)
                .padding(.vertical, 4)
                .background(
                    Capsule()
                        .fill(accentColor.opacity(store.isHoveringActionButton ? 0.26 : 0.16))
                        .overlay(Capsule().stroke(accentColor.opacity(0.36), lineWidth: 0.65))
                )
                .onHover { store.isHoveringActionButton = $0 }
                .accessibilityLabel("Copy 2FA code")
            } else {
                Button("Open") {
                    NSHapticFeedbackManager.defaultPerformer.perform(.alignment, performanceTime: .now)
                    store.onOpenHub?()
                    store.onDismissTapped?()
                }
                .buttonStyle(.plain)
                .font(.system(size: 10.5, weight: .bold))
                .foregroundStyle(accentColor)
                .padding(.horizontal, 9)
                .padding(.vertical, 4)
                .background(
                    Capsule()
                        .fill(accentColor.opacity(store.isHoveringActionButton ? 0.25 : 0.16))
                        .overlay(Capsule().stroke(accentColor.opacity(0.34), lineWidth: 0.65))
                )
                .scaleEffect(store.isHoveringActionButton && !reduceMotion ? 1.04 : 1.0)
                .onHover { store.isHoveringActionButton = $0 }
                .accessibilityLabel("Open Continuity notifications")
            }
        } else if item.isOngoing && !reduceMotion {
            NotchStreamChevrons(color: accentColor)
        } else if isOtp(item) || isClipboardFromPhone(item) {
            Text("⌘V")
                .font(.system(size: 10, weight: .bold, design: .monospaced))
                .foregroundStyle(accentColor)
                .padding(.horizontal, 7.5)
                .padding(.vertical, 3.5)
                .background(
                    Capsule()
                        .fill(accentColor.opacity(0.16))
                        .overlay(Capsule().stroke(accentColor.opacity(0.32), lineWidth: 0.65))
                )
        } else if case .hotspotBeaming = item.kind {
            HStack(spacing: 4) {
                Circle()
                    .fill(accentColor)
                    .frame(width: 5.5, height: 5.5)
                Text("LIVE")
                    .font(.system(size: 9, weight: .bold, design: .monospaced))
                    .tracking(0.6)
                    .foregroundStyle(accentColor)
            }
            .padding(.horizontal, 7)
            .padding(.vertical, 3.5)
            .background(accentColor.opacity(0.15), in: Capsule())
        }
    }

    private func isOtp(_ item: NotchPillItem) -> Bool {
        if case .otpCopied = item.kind { return true }
        return false
    }

    private func isClipboard(_ item: NotchPillItem) -> Bool {
        switch item.kind {
        case .clipboardFromPhone, .clipboardToPhone: return true
        default: return false
        }
    }

    private func isClipboardFromPhone(_ item: NotchPillItem) -> Bool {
        if case .clipboardFromPhone = item.kind { return true }
        return false
    }

    private func isSavedOrBeaming(_ item: NotchPillItem) -> Bool {
        switch item.kind {
        case .fileSaved, .hotspotBeaming: return true
        default: return false
        }
    }
}

private struct NotchSweepingEdge: View {
    let topRadius: CGFloat
    let bottomRadius: CGFloat
    let accent: Color
    let fadeTopEdge: Bool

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
                        Color.white.opacity(0.82),
                        accent.opacity(0.08)
                    ]),
                    center: .center,
                    angle: .degrees(angle)
                ),
                lineWidth: 1.5
            )
            .mask(
                LinearGradient(
                    stops: fadeTopEdge
                        ? [
                            .init(color: .clear, location: 0.0),
                            .init(color: .clear, location: 0.12),
                            .init(color: .black, location: 0.32),
                            .init(color: .black, location: 1.0)
                        ]
                        : [
                            .init(color: .black, location: 0.0),
                            .init(color: .black, location: 1.0)
                        ],
                    startPoint: .top,
                    endPoint: .bottom
                )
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
                    let opacity = max(0.22, 1.0 - dist * 0.65)
                    Image(systemName: "chevron.right")
                        .font(.system(size: 8.5, weight: .bold))
                        .foregroundStyle(color.opacity(opacity))
                }
            }
        }
    }
}
