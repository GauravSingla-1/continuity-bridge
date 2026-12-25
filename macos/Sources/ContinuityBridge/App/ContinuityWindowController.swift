import AppKit
import Combine
import ContinuityBridgeCore
import SwiftUI

/// Primary workspace tabs inside the openable macOS Continuity Hub Window.
public enum HubTab: String, CaseIterable, Identifiable, Equatable, Hashable, Sendable {
    case notifications
    case clipboard
    case transfers

    public var id: String { rawValue }

    public var title: String {
        switch self {
        case .notifications: return "Notifications"
        case .clipboard: return "Clipboard"
        case .transfers: return "Transfers"
        }
    }

    public var symbolName: String {
        switch self {
        case .notifications: return "bell.fill"
        case .clipboard: return "doc.on.clipboard.fill"
        case .transfers: return "arrow.down.circle.fill"
        }
    }
}

/// Observable UI state backing `ContinuityHubView`.
/// Keeps 100% of mutable view state on `ObservableObject` (strict CLT Swift 6 parity, zero view-local state macros).
@MainActor
public final class ContinuityHubViewModel: ObservableObject {
    @Published public var selectedTab: HubTab = .notifications
    @Published public var clipboardSearchQuery: String = ""
    @Published public var transfersSearchQuery: String = ""
    @Published public var phoneNotificationAccessGranted: Bool = true
    @Published public var phoneNotificationSyncEnabled: Bool = true
    @Published public var isHubActive: Bool = true

    // Micro-reward & tactile interaction state
    @Published public var recentlyCopiedId: String?
    @Published public var hubToastMessage: String?
    @Published public var hubToastIsError: Bool = false

    // Hover states
    @Published public var hoveredNavTab: HubTab?
    @Published public var hoveredFilter: NotificationFilter?
    @Published public var hoveredCardId: String?
    @Published public var hoveredCopyId: String?
    @Published public var hoveredDismissId: String?
    @Published public var hoveredActionId: String?

    // Direct-manipulation swipe-to-dismiss state on notification cards
    @Published public var swipingCardId: String?
    @Published public var swipingCardOffset: CGFloat = 0
    @Published public var swipeCrossedDetent: Bool = false

    private var copiedClearTask: Task<Void, Never>?
    private var toastTask: Task<Void, Never>?

    public init(initialTab: HubTab = .notifications) {
        self.selectedTab = initialTab
    }

    public func flashCopied(id: String, feedbackText: String = "Copied to clipboard") {
        copiedClearTask?.cancel()
        recentlyCopiedId = id
        showHubToast(feedbackText, isError: false)
        copiedClearTask = Task { @MainActor [weak self] in
            try? await Task.sleep(nanoseconds: 1_500_000_000)
            guard !Task.isCancelled, let self else { return }
            if self.recentlyCopiedId == id {
                self.recentlyCopiedId = nil
            }
        }
    }

    public func showHubToast(_ message: String, isError: Bool = false) {
        toastTask?.cancel()
        hubToastMessage = message
        hubToastIsError = isError
        toastTask = Task { @MainActor [weak self] in
            try? await Task.sleep(nanoseconds: isError ? 3_200_000_000 : 2_100_000_000)
            guard !Task.isCancelled, let self else { return }
            if self.hubToastMessage == message {
                self.hubToastMessage = nil
                self.hubToastIsError = false
            }
        }
    }

    public func resetTransientInteractionState() {
        hoveredNavTab = nil
        hoveredFilter = nil
        hoveredCardId = nil
        hoveredCopyId = nil
        hoveredDismissId = nil
        hoveredActionId = nil
        swipingCardId = nil
        swipingCardOffset = 0
        swipeCrossedDetent = false
    }
}

/// Manages the openable macOS **Continuity** Hub Window (`760 × 520pt`, min `640 × 440pt`):
/// - Switches `NSApp.setActivationPolicy(.regular)` when open so Continuity appears properly in Dock & Cmd+Tab,
///   and cleanly restores `.accessory` on `windowWillClose` so the app stays quietly in the menu bar.
/// - Tracks true active-space visibility (`isVisible && !isMiniaturized && isOnActiveSpace && occlusionState.contains(.visible)`)
///   across close, miniaturize/deminiaturize, occlusion, and Space switches so Notch Pill suppression is 100% truthful.
@MainActor
public final class ContinuityWindowController: NSObject, NSWindowDelegate {
    private static let defaultSize = NSSize(width: 760, height: 520)
    private static let minSize = NSSize(width: 640, height: 440)

    public private(set) var isWindowVisible: Bool = false
    public var onVisibilityChanged: ((Bool) -> Void)?
    public var onReadinessAction: ((ReadinessAction) -> Void)?

    public let viewModel: ContinuityHubViewModel

    private let coordinator: BridgeCoordinator
    private let notificationStore: PhoneNotificationStore
    private var window: NSWindow?
    private var cancellables: Set<AnyCancellable> = []

    public init(
        coordinator: BridgeCoordinator,
        notificationStore: PhoneNotificationStore,
        onReadinessAction: ((ReadinessAction) -> Void)? = nil
    ) {
        self.coordinator = coordinator
        self.notificationStore = notificationStore
        self.onReadinessAction = onReadinessAction
        self.viewModel = ContinuityHubViewModel()
        super.init()

        // Mark mirrored notifications read whenever the user switches to the Notifications tab while visible.
        viewModel.$selectedTab
            .removeDuplicates()
            .sink { [weak self] tab in
                guard let self else { return }
                self.viewModel.resetTransientInteractionState()
                if tab == .notifications && self.isWindowVisible {
                    self.notificationStore.markAllRead()
                }
            }
            .store(in: &cancellables)

        // When new phone notifications arrive while the user is actively looking at the Notifications tab,
        // keep the unread badge synchronized without mutating state during a SwiftUI view update.
        notificationStore.$notifications
            .dropFirst()
            .sink { [weak self] _ in
                Task { @MainActor [weak self] in
                    guard let self,
                          self.isWindowVisible,
                          self.viewModel.selectedTab == .notifications,
                          self.window?.isKeyWindow == true else { return }
                    self.notificationStore.markAllRead()
                }
            }
            .store(in: &cancellables)

        NSWorkspace.shared.notificationCenter
            .publisher(for: NSWorkspace.activeSpaceDidChangeNotification)
            .receive(on: RunLoop.main)
            .sink { [weak self] _ in
                self?.recomputeVisibility()
            }
            .store(in: &cancellables)

        NotificationCenter.default
            .publisher(for: NSApplication.didChangeScreenParametersNotification)
            .receive(on: RunLoop.main)
            .sink { [weak self] _ in
                self?.ensureWindowOnValidScreenIfOpen()
            }
            .store(in: &cancellables)
    }

    /// Updates live phone Notification Access & sync preference status reflected in the Hub banners & empty states.
    public func updatePhoneNotificationStatus(accessGranted: Bool, syncEnabled: Bool = true) {
        viewModel.phoneNotificationAccessGranted = accessGranted
        viewModel.phoneNotificationSyncEnabled = syncEnabled
    }

    /// Opens (or focuses & deminiaturizes) the Continuity Hub Window on the requested tab.
    public func showWindow(initialTab: HubTab = .notifications) {
        viewModel.selectedTab = initialTab
        if initialTab == .notifications {
            notificationStore.markAllRead()
        }

        let targetWindow = ensureWindow()
        let wasHidden = !targetWindow.isVisible

        // Notify suppression BEFORE activation so no Notch Pill races the Popover -> Hub transition.
        viewModel.isHubActive = true
        updateVisibility(true)

        if NSApp.activationPolicy() != .regular {
            NSApp.setActivationPolicy(.regular)
        }

        if targetWindow.isMiniaturized {
            targetWindow.deminiaturize(nil)
        }

        // Prevent multi-monitor stranding when reopening on another screen or after unplugging an external display.
        if wasHidden {
            repositionIfNeededForActiveScreen(targetWindow)
        }

        targetWindow.makeKeyAndOrderFront(nil)
        NSApp.activate(ignoringOtherApps: true)
    }

    /// Closes the Continuity Hub Window cleanly and restores menu-bar accessory policy.
    public func closeWindow() {
        guard let window else {
            viewModel.isHubActive = false
            updateVisibility(false)
            return
        }
        window.close()
    }

    // MARK: - Window Construction

    private func ensureWindow() -> NSWindow {
        if let existing = window {
            return existing
        }

        let contentRect = NSRect(origin: .zero, size: Self.defaultSize)
        let style: NSWindow.StyleMask = [
            .titled,
            .closable,
            .miniaturizable,
            .resizable,
            .fullSizeContentView
        ]

        let newWindow = NSWindow(
            contentRect: contentRect,
            styleMask: style,
            backing: .buffered,
            defer: false
        )
        newWindow.title = "Continuity"
        newWindow.titleVisibility = .hidden
        newWindow.titlebarAppearsTransparent = true
        // Keep false so SwiftUI DragGestures (swipe-to-dismiss on notification cards) are never hijacked by window drag;
        // the transparent `.titled` + `.fullSizeContentView` top titlebar remains natively draggable.
        newWindow.isMovableByWindowBackground = false
        newWindow.isReleasedWhenClosed = false
        newWindow.appearance = NSAppearance(named: .darkAqua)
        newWindow.backgroundColor = NSColor(red: 0.078, green: 0.059, blue: 0.075, alpha: 1.0)
        newWindow.minSize = Self.minSize
        newWindow.setContentSize(Self.defaultSize)
        newWindow.collectionBehavior = [.moveToActiveSpace, .fullScreenAuxiliary]
        newWindow.delegate = self

        let rootView = ContinuityHubView(
            coordinator: coordinator,
            notificationStore: notificationStore,
            viewModel: viewModel,
            onReadinessAction: { [weak self] action in
                self?.handleReadinessAction(action)
            }
        )
        let hostingView = NSHostingView(rootView: rootView)
        // Never allow SwiftUI intrinsic sizing to override manual user resize or minSize bounds.
        hostingView.sizingOptions = []
        newWindow.contentView = hostingView

        centerWindowOnActiveScreen(newWindow)
        self.window = newWindow
        return newWindow
    }

    private func activeCursorScreen() -> NSScreen? {
        let mouseLocation = NSEvent.mouseLocation
        return NSScreen.screens.first(where: { $0.frame.contains(mouseLocation) })
            ?? NSScreen.main
            ?? NSScreen.screens.first
    }

    private func repositionIfNeededForActiveScreen(_ targetWindow: NSWindow) {
        guard let targetScreen = activeCursorScreen() else { return }
        let frame = targetWindow.frame
        let visible = targetScreen.visibleFrame
        let isOnTargetScreen = targetWindow.screen == targetScreen
        let titleBarVisible = visible.contains(NSPoint(x: frame.midX, y: frame.maxY - 12))
        if !isOnTargetScreen || !visible.intersects(frame) || !titleBarVisible {
            centerWindowOnActiveScreen(targetWindow)
        }
    }

    private func ensureWindowOnValidScreenIfOpen() {
        guard let targetWindow = window, targetWindow.isVisible else { return }
        let frame = targetWindow.frame
        let onAnyValidScreen = NSScreen.screens.contains { screen in
            let visible = screen.visibleFrame
            return visible.intersects(frame) && visible.contains(NSPoint(x: frame.midX, y: frame.maxY - 12))
        }
        if !onAnyValidScreen {
            centerWindowOnActiveScreen(targetWindow)
        }
    }

    private func centerWindowOnActiveScreen(_ targetWindow: NSWindow) {
        guard let screen = activeCursorScreen() else {
            targetWindow.center()
            return
        }
        let visible = screen.visibleFrame
        let size = targetWindow.frame.size
        let x = visible.midX - size.width / 2.0
        let y = visible.midY - size.height / 2.0 + 18.0
        targetWindow.setFrameOrigin(NSPoint(x: round(x), y: round(y)))
    }

    // MARK: - Default Readiness Actions

    private func handleReadinessAction(_ action: ReadinessAction) {
        // Always surface inline Hub guidance for phone-side Notification Access even when a custom coordinator handler is attached.
        if action == .openNotificationAccess {
            viewModel.showHubToast("On your phone: Continuity → Settings → Notification Access", isError: false)
            onReadinessAction?(action)
            return
        }
        if let customHandler = onReadinessAction {
            customHandler(action)
            return
        }
        switch action {
        case .none:
            break
        case .openAppSettings:
            // Deep-link directly to macOS Bluetooth Privacy pane for unauthorized state.
            if let privacyUrl = URL(string: "x-apple.systempreferences:com.apple.preference.security?Privacy_Bluetooth") {
                NSWorkspace.shared.open(privacyUrl)
            } else {
                coordinator.openBluetoothSettings()
            }
        case .enableBluetooth:
            coordinator.openBluetoothSettings()
        case .enableWifi:
            if let wifiUrl = URL(string: "x-apple.systempreferences:com.apple.wifi-settings-extension") {
                NSWorkspace.shared.open(wifiUrl)
            } else if let networkUrl = URL(string: "x-apple.systempreferences:com.apple.preference.network") {
                NSWorkspace.shared.open(networkUrl)
            }
        case .openConnectivitySettings:
            coordinator.openBluetoothSettings()
        case .openNotificationAccess:
            viewModel.showHubToast("On your phone: Continuity → Settings → Notification Access", isError: false)
        case .rescan:
            coordinator.rescanNow()
        }
    }

    // MARK: - NSWindowDelegate & Truthful Visibility Lifecycle

    public func windowWillClose(_ notification: Notification) {
        viewModel.resetTransientInteractionState()
        viewModel.isHubActive = false
        updateVisibility(false)

        // Restore quiet menu-bar accessory policy once the Hub window closes.
        if NSApp.activationPolicy() != .accessory {
            NSApp.setActivationPolicy(.accessory)
        }
    }

    public func windowDidMiniaturize(_ notification: Notification) {
        viewModel.resetTransientInteractionState()
        viewModel.isHubActive = false
        // Keep .regular policy while minimized so the user can restore from Dock,
        // but mark window not visible so Notch Pill resumes delivering alerts!
        updateVisibility(false)
    }

    public func windowDidDeminiaturize(_ notification: Notification) {
        recomputeVisibility()
        if viewModel.selectedTab == .notifications {
            notificationStore.markAllRead()
        }
    }

    public func windowDidChangeOcclusionState(_ notification: Notification) {
        recomputeVisibility()
    }

    public func windowDidBecomeKey(_ notification: Notification) {
        recomputeVisibility()
        if viewModel.selectedTab == .notifications {
            notificationStore.markAllRead()
        }
    }

    public func windowDidResignKey(_ notification: Notification) {
        viewModel.resetTransientInteractionState()
        recomputeVisibility()
    }

    private func recomputeVisibility() {
        guard let window else {
            viewModel.isHubActive = false
            updateVisibility(false)
            return
        }
        let visibleNow = window.isVisible
            && !window.isMiniaturized
            && window.isOnActiveSpace
            && window.occlusionState.contains(.visible)
        viewModel.isHubActive = visibleNow
        updateVisibility(visibleNow)
    }

    private func updateVisibility(_ nextVisible: Bool) {
        guard nextVisible != isWindowVisible else { return }
        isWindowVisible = nextVisible
        onVisibilityChanged?(nextVisible)
    }
}
