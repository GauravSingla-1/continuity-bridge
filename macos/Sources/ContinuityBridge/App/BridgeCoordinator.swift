import AppKit
import Combine
import ContinuityBridgeCore
@preconcurrency import CoreBluetooth
import Darwin
import Foundation
import SwiftUI

public struct BridgeActivity: Identifiable, Sendable {
    public enum Kind: Sendable { case hotspot, clipboard, otp, file, system }
    public let id = UUID()
    public let kind: Kind
    public let title: String
    public let subtitle: String
    public let copyableText: String?
    public let fileURL: URL?
    public let timestamp = Date()

    public init(
        kind: Kind,
        title: String,
        subtitle: String,
        copyableText: String? = nil,
        fileURL: URL? = nil
    ) {
        self.kind = kind
        self.title = title
        self.subtitle = subtitle
        self.copyableText = copyableText
        self.fileURL = fileURL
    }
}

@MainActor
public final class BridgeCoordinator: ObservableObject {
    @Published public var isConnected = false
    @Published public var wifiConnected = false
    @Published public var bleConnected = false
    @Published public var transportLabel = "Standby"
    @Published public var isScanning = false
    @Published public var bluetoothState: CBManagerState = .unknown
    @Published public var wifiPowerOn = true
    @Published public var locationAuthorized = false
    @Published public var currentWifiSSID: String?
    @Published public var peerName = "No Phone Linked"
    @Published public var batteryPct: Int?
    @Published public var isCharging = false
    @Published public var macBatteryPct: Int?
    @Published public var macIsCharging = false
    @Published public var rssiDbm: Int = -58
    @Published public var shizukuReady = false
    @Published public var appleIeActive = false
    @Published public var phoneNotificationAccessGranted = true
    @Published public var phoneNotificationSyncEnabled = true
    @Published public var unreadNotificationCount: Int = 0
    @Published public var hotspotState: HotspotStateMachine.State = .idle
    @Published public var hotspotSSID: String?
    @Published public var clipboardSyncEnabled = true
    @Published public var autoHotspotEnabled = true
    @Published public var launchAtLogin = false
    @Published public var activePage: MenuBarPage = .home
    @Published public var isPopoverOpen = false
    @Published public var isHubWindowOpen = false
    @Published public var hotspotDragProgress: CGFloat = 0
    @Published public var isDraggingHotspot = false
    @Published public var lastDragDetent: Int = 0
    @Published public var rewardRingScale: CGFloat = 0.65
    @Published public var rewardRingOpacity: Double = 0
    @Published public var isHoveringSettings = false
    @Published public var isHoveringActivity = false
    @Published public var isHoveringHub = false
    @Published public var isHoveringRefresh = false
    @Published public var isHoveringBack = false
    @Published public var isHoveringClear = false
    @Published public var isHoveringReconnect = false
    @Published public var isHoveringQuit = false
    @Published public var isHoveringLatch = false
    @Published public var hoveredActivityId: UUID?
    @Published public var activities: [BridgeActivity] = []
    @Published public var activeTransferFileName: String?
    @Published public var activeTransferCompleted = false
    @Published public var activeTransferSavedURL: URL?
    @Published public var rewardPulseToken: Int = 0
    @Published public var lastError: String?
    @Published public var toastMessage: String?
    @Published public var toastIsError = false

    /// Real-time mirrored phone notifications store backing the Continuity Mac Hub Window & Menu Bar unread badge.
    public let notificationStore = PhoneNotificationStore()

    private let localDeviceId: String
    private var stateMachine = HotspotStateMachine(debounceInterval: 5.0)
    private var debounceTask: Task<Void, Never>?
    private var hotspotTimeoutTask: Task<Void, Never>?
    private var transferClearTask: Task<Void, Never>?
    private var toastTask: Task<Void, Never>?
    private var lastWifiAssociated: Bool?
    private var lastWifiSSID: String?
    private var lastWifiIPv4: String?
    private var previousHomeWifiSSID: String?
    private var lastHotspotRequestAt: Date?
    private var pendingControlCommand: (msgType: ProtocolConstants.MsgType, payload: Data, queuedAt: Date)?
    private var ipcSource: DispatchSourceRead?
    private var ipcListenFd: Int32 = -1
    private var lastNotchSuppressed = false
    private var cancellables: Set<AnyCancellable> = []

    // Incoming sync dedupe & file transfer token tracking (`[S3-03]`, `[S3-12]`)
    private let incomingSyncDedupe = DedupeCache(ttl: 8.0)
    private var seenTransferTokens: Set<String> = []
    private var activeTransferToken: String?

    private var centralManager: CentralManager!
    private var wifiLinkClient: WifiLinkClient!
    private var wifiMonitor: WiFiMonitor!
    private let hotspotConnector = HotspotAutoConnector()
    private let notifications = NotificationPresenter()
    private let notchPill = NotchPillController()
    private var hubWindowController: ContinuityWindowController?
    private let launchManager = LaunchAgentManager()
    private var macBatteryMonitor: MacBatteryMonitor!
    private var pasteboardMonitor: PasteboardMonitor!
    private var otpInjector: OtpInjector!
    private let lanClient = LanTransferClient()

    public init(startServices: Bool = true) {
        let key = "dev.continuitybridge.device_id"
        let isFreshInstall: Bool
        if let saved = UserDefaults.standard.string(forKey: key) {
            self.localDeviceId = saved
            isFreshInstall = false
        } else {
            let fresh = UUID().uuidString
            UserDefaults.standard.set(fresh, forKey: key)
            self.localDeviceId = fresh
            isFreshInstall = true
        }

        // Mirror PhoneNotificationStore unreadCount so MenuBarView refreshes immediately.
        notificationStore.$unreadCount
            .receive(on: RunLoop.main)
            .sink { [weak self] count in
                self?.unreadNotificationCount = count
            }
            .store(in: &cancellables)

        notificationStore.sendRemoteDismiss = { [weak self] id in
            self?.sendNotificationDismiss(id: id) ?? false
        }

        notchPill.onRevealFile = { [weak self] url in
            self?.revealFile(url)
        }
        notchPill.onOpenHub = { [weak self] in
            self?.openContinuityHub(tab: .notifications)
        }
        notchPill.onCopyOtp = { [weak self] code in
            self?.copyToPasteboard(code, suppressBounce: true)
        }
        notchPill.isPopoverVisibleProvider = { [weak self] in
            guard let self else { return false }
            return self.isPopoverOpen || self.isHubWindowOpen
        }

        if !startServices {
            return
        }

        self.launchAtLogin = launchManager.isEnabled

        self.pasteboardMonitor = PasteboardMonitor(localDeviceId: localDeviceId) { [weak self] msgType, payload, preview in
            Task { @MainActor in
                guard let self, self.clipboardSyncEnabled, self.isConnected else { return }
                self.sendSyncPayload(msgType: msgType, payload: payload)
                self.appendActivity(.clipboard, title: "Sent to Phone", subtitle: preview, copyableText: preview)
                self.notchPill.present(.clipboardToPhone(preview: preview, isUrl: msgType == .handoffURL))
            }
        }
        self.otpInjector = OtpInjector(pasteboardMonitor: pasteboardMonitor, notifications: notifications)

        self.macBatteryMonitor = MacBatteryMonitor { [weak self] snapshot in
            Task { @MainActor in
                guard let self else { return }
                self.macBatteryPct = snapshot.percentage
                self.macIsCharging = snapshot.isCharging
                if self.isConnected {
                    self.sendMacStatusToPhone(snapshot: snapshot)
                }
            }
        }

        self.centralManager = CentralManager { [weak self] event in
            Task { @MainActor in self?.handleBleEvent(event) }
        }

        self.wifiLinkClient = WifiLinkClient { [weak self] event in
            Task { @MainActor in self?.handleWifiLinkEvent(event) }
        }

        self.wifiMonitor = WiFiMonitor { [weak self] snapshot in
            Task { @MainActor in self?.handleWifiSnapshot(snapshot) }
        }

        let autoKey = "dev.continuitybridge.auto_hotspot"
        if UserDefaults.standard.object(forKey: autoKey) != nil {
            self.autoHotspotEnabled = UserDefaults.standard.bool(forKey: autoKey)
        } else {
            // Default off on a fresh install so macOS never prompts for Location unless opted in.
            self.autoHotspotEnabled = wifiMonitor.isLocationAuthorized
        }

        observeMacSleepWake()

        pasteboardMonitor.start()
        wifiMonitor.start()
        wifiLinkClient.start()
        macBatteryMonitor.start()
        startIpcServer()

        // First-run polish (#30): open the Continuity Hub once on a true fresh bundled install
        // so new users immediately see Continuity launched instead of hunting behind the MacBook notch.
        let hubWelcomeKey = "dev.continuitybridge.has_launched_hub_once"
        if isFreshInstall,
           Bundle.main.bundleIdentifier != nil,
           !UserDefaults.standard.bool(forKey: hubWelcomeKey) {
            UserDefaults.standard.set(true, forKey: hubWelcomeKey)
            Task { @MainActor [weak self] in
                try? await Task.sleep(nanoseconds: 600_000_000)
                self?.openContinuityHub(tab: .notifications)
            }
        }
    }

    // MARK: - Truthful Radio & Permission Readiness (`ConnectionReadinessValidator`)

    public var isBluetoothWarming: Bool {
        bluetoothState == .unknown || bluetoothState == .resetting
    }

    public var readiness: ConnectionReadiness {
        let btPermissionGranted = bluetoothState != .unauthorized
        // Treat cold-start `.unknown` and sleep/wake `.resetting` as warming rather than a false off alert (`#25 #6`, `#31`).
        let btPoweredOn = bluetoothState != .poweredOff && bluetoothState != .unsupported
        let input = ConnectionReadinessInput(
            platform: .macOS,
            bluetoothOn: btPoweredOn,
            wifiOn: wifiPowerOn,
            bluetoothPermissionGranted: btPermissionGranted,
            locationPermissionGranted: locationAuthorized,
            notificationAccessGranted: phoneNotificationAccessGranted,
            isConnected: isConnected,
            bleConnected: bleConnected,
            wifiConnected: wifiConnected,
            hotspotState: ReadinessHotspotState(from: hotspotState),
            peerName: isConnected ? peerName : nil,
            hotspotSsid: hotspotSSID,
            hotspotFailureReason: lastError
        )
        return ConnectionReadinessValidator.evaluate(input)
    }

    public func handleReadinessAction(_ action: ReadinessAction) {
        switch action {
        case .none:
            break
        case .openAppSettings:
            // Deep-link directly to macOS Bluetooth Privacy pane for `.unauthorized` (`[S1-06]`, `#30`).
            if let privacyUrl = URL(string: "x-apple.systempreferences:com.apple.preference.security?Privacy_Bluetooth") {
                NSWorkspace.shared.open(privacyUrl)
            } else {
                openBluetoothSettings()
            }
        case .enableBluetooth:
            openBluetoothSettings()
        case .openConnectivitySettings:
            if !wifiPowerOn {
                hotspotConnector.ensureWifiPowerOnAsync()
            }
            openBluetoothSettings()
        case .enableWifi:
            hotspotConnector.ensureWifiPowerOnAsync()
            Task { @MainActor [weak self] in
                try? await Task.sleep(nanoseconds: 700_000_000)
                guard let self, !self.wifiPowerOn else { return }
                self.openWifiSettings()
            }
        case .openNotificationAccess:
            let tip = "On your phone: Continuity → Settings → Notification Access"
            hubWindowController?.viewModel.showHubToast(tip, isError: false)
            showToast(tip)
        case .rescan:
            rescanNow()
        }
    }

    // MARK: - Continuity Hub Window & Centralized Notch Pill Suppression (`#25 #7`, `[S2-01]`)

    private func ensureHubWindowController() -> ContinuityWindowController {
        if let existing = hubWindowController {
            return existing
        }
        let controller = ContinuityWindowController(
            coordinator: self,
            notificationStore: notificationStore,
            onReadinessAction: { [weak self] action in
                self?.handleReadinessAction(action)
            }
        )
        controller.updatePhoneNotificationStatus(
            accessGranted: phoneNotificationAccessGranted,
            syncEnabled: phoneNotificationSyncEnabled
        )
        controller.onVisibilityChanged = { [weak self] visible in
            self?.setHubWindowOpen(visible)
        }
        hubWindowController = controller
        return controller
    }

    public func openContinuityHub(tab: HubTab = .notifications) {
        let controller = ensureHubWindowController()
        controller.updatePhoneNotificationStatus(
            accessGranted: phoneNotificationAccessGranted,
            syncEnabled: phoneNotificationSyncEnabled
        )
        // Suppress Notch Pill BEFORE popover closes so Popover -> Hub transition has zero race gap (`#25 #7`).
        setHubWindowOpen(true)
        controller.showWindow(initialTab: tab)
    }

    public func setPopoverOpen(_ open: Bool) {
        if isPopoverOpen != open {
            isPopoverOpen = open
        }
        if !open {
            resetTransientPopoverState()
        }
        syncNotchPillSuppression()
    }

    public func setHubWindowOpen(_ open: Bool) {
        if isHubWindowOpen != open {
            isHubWindowOpen = open
        }
        syncNotchPillSuppression()
    }

    private func syncNotchPillSuppression() {
        let suppressed = isPopoverOpen || isHubWindowOpen
        guard suppressed != lastNotchSuppressed else { return }
        lastNotchSuppressed = suppressed
        notchPill.setSuppressed(suppressed)
    }

    public func resetTransientPopoverState() {
        activePage = .home
        isDraggingHotspot = false
        syncDragPositionFromState()
        isHoveringSettings = false
        isHoveringActivity = false
        isHoveringHub = false
        isHoveringRefresh = false
        isHoveringBack = false
        isHoveringClear = false
        isHoveringReconnect = false
        isHoveringQuit = false
        isHoveringLatch = false
        hoveredActivityId = nil
    }

    // MARK: - Navigation & Status Accessors

    public var isHotspotActive: Bool {
        if case .connectedToHotspot = hotspotState { return true }
        return false
    }

    public var showPreferences: Bool {
        activePage == .settings
    }

    public var showActivity: Bool {
        activePage == .activity
    }

    public func navigate(to page: MenuBarPage) {
        guard activePage != page else { return }
        activePage = page
    }

    public func navigateBack() {
        guard activePage != .home else { return }
        activePage = .home
    }

    public func toggleActivityPanel() {
        activePage = (activePage == .activity) ? .home : .activity
    }

    public func togglePreferencesPanel() {
        activePage = (activePage == .settings) ? .home : .settings
    }

    public func clearActivities() {
        activities.removeAll()
        showToast("Activity cleared")
    }

    /// Clears only clipboard & OTP entries without wiping saved Transfers (`[S3-17]`, `[S1-11]`).
    public func clearClipboardActivities() {
        activities.removeAll { $0.kind == .clipboard || $0.kind == .otp }
    }

    public func clearTransferActivities() {
        activities.removeAll { $0.kind == .file }
    }

    public func sendTestNotification() {
        notifications.showTestBanner()
        showToast("Sent test notification")
    }

    public var bluetoothStateLabel: String {
        switch bluetoothState {
        case .poweredOn: return "on"
        case .poweredOff: return "off"
        case .unauthorized: return "unauthorized"
        case .unsupported: return "unsupported"
        case .resetting: return "resetting"
        default: return "unknown"
        }
    }

    public func toggleHotspot() {
        if case .connectedToHotspot = hotspotState {
            applyStateMachineEvent(.manualToggleOff)
            return
        }
        if case .joiningHotspot = hotspotState {
            applyStateMachineEvent(.manualToggleOff)
            return
        }
        if case .requestingHotspot = hotspotState {
            applyStateMachineEvent(.manualToggleOff)
            return
        }

        guard isConnected else {
            let current = readiness
            if current.isBlocked {
                handleReadinessAction(current.action)
            } else {
                showToast("Phone not linked yet — check Bluetooth or Wi-Fi", isError: true)
            }
            return
        }
        applyStateMachineEvent(.manualToggleOn)
    }

    public func rescanNow() {
        let current = readiness
        if current.isBlocked && !isConnected {
            handleReadinessAction(current.action)
            return
        }
        wifiLinkClient?.rescanNow()
        if bluetoothState == .poweredOn {
            centralManager?.startScanning()
        }
        showToast("Looking for your phone…")
    }

    public func requestStatus() {
        sendControlCommand(msgType: .cmdRequestStatus)
        sendMacStatusToPhone()
    }

    private func sendMacStatusToPhone(snapshot: MacBatteryMonitor.Snapshot? = nil) {
        guard let monitor = macBatteryMonitor else { return }
        let snap = snapshot ?? monitor.currentSnapshot()
        var enc = TlvCodec.Encoder()
        enc.putString(.deviceName, snap.deviceName)
        if let pct = snap.percentage {
            enc.putByte(.batteryPct, UInt8(clamping: pct))
        }
        enc.putBool(.isCharging, snap.isCharging)
        enc.putBool(.peerWifiOn, wifiPowerOn)
        enc.putBool(.peerBluetoothOn, bluetoothState == .poweredOn)
        sendControlCommand(msgType: .cmdPeerStatus, payload: enc.build())
    }

    public func toggleLaunchAtLogin(_ enabled: Bool) {
        do {
            try launchManager.setEnabled(enabled)
            launchAtLogin = enabled
            showToast(enabled ? "Will open at login" : "Removed from login items")
        } catch {
            lastError = error.localizedDescription
            showToast(error.localizedDescription, isError: true)
        }
    }

    public func setClipboardSync(_ enabled: Bool) {
        clipboardSyncEnabled = enabled
        pasteboardMonitor?.setPaused(!enabled)
        showToast(enabled ? "Universal Clipboard on" : "Universal Clipboard paused")
    }

    public func setAutoHotspotEnabled(_ enabled: Bool) {
        autoHotspotEnabled = enabled
        UserDefaults.standard.set(enabled, forKey: "dev.continuitybridge.auto_hotspot")
        if enabled {
            if let monitor = wifiMonitor, !monitor.isLocationAuthorized {
                if monitor.locationAuthorizationStatus == .notDetermined {
                    monitor.requestLocationPermission()
                    showToast("Approve Location once for Auto-Join")
                } else {
                    showToast("Allow Location in Settings for Auto-Join")
                }
            } else {
                showToast("Auto-Join Hotspot on")
            }
        } else {
            showToast("Auto-Join off (manual slide still works)")
        }
    }

    public func openBluetoothSettings() {
        if let url = URL(string: "x-apple.systempreferences:com.apple.BluetoothSettings") {
            NSWorkspace.shared.open(url)
        }
    }

    public func openWifiSettings() {
        if let url = URL(string: "x-apple.systempreferences:com.apple.wifi-settings-extension") {
            NSWorkspace.shared.open(url)
        } else if let fallback = URL(string: "x-apple.systempreferences:com.apple.preference.network") {
            NSWorkspace.shared.open(fallback)
        }
    }

    public func requestLocationOrOpenSettings() {
        let status = wifiMonitor?.locationAuthorizationStatus ?? .denied
        if status == .notDetermined {
            wifiMonitor?.requestLocationPermission()
            showToast("Approve Location prompt for Wi-Fi SSID")
        } else {
            if let url = URL(string: "x-apple.systempreferences:com.apple.preference.security?Privacy_LocationServices") {
                NSWorkspace.shared.open(url)
            }
            showToast("Enable Continuity in Location Services")
        }
    }

    /// Copies text to the Mac pasteboard, suppressing echo bounce back to Android by default (`[S3-03]`, `#36`).
    public func copyToPasteboard(_ text: String, suppressBounce: Bool = true) {
        if suppressBounce, let monitor = pasteboardMonitor {
            monitor.copyLocallyWithoutBounce(text)
        } else {
            NSPasteboard.general.clearContents()
            NSPasteboard.general.setString(text, forType: .string)
        }
        showToast("Copied to clipboard")
    }

    public func revealFile(_ url: URL) {
        NSWorkspace.shared.activateFileViewerSelecting([url])
    }

    public func showToast(_ message: String, isError: Bool = false) {
        toastTask?.cancel()
        toastMessage = message
        toastIsError = isError
        toastTask = Task { @MainActor in
            try? await Task.sleep(nanoseconds: isError ? 3_200_000_000 : 2_100_000_000)
            guard !Task.isCancelled else { return }
            if self.toastMessage == message {
                self.toastMessage = nil
                self.toastIsError = false
            }
        }
    }

    public func statusJSON() -> String {
        let hsLabel: String
        switch hotspotState {
        case .connectedToHotspot: hsLabel = "active"
        case .joiningHotspot, .requestingHotspot: hsLabel = "starting"
        case .debouncing: hsLabel = "debouncing"
        case .failed: hsLabel = "error"
        default: hsLabel = "off"
        }
        let dict: [String: Any] = [
            "connected": isConnected,
            "transport": transportLabel,
            "wifi_link": wifiConnected,
            "ble_link": bleConnected,
            "bluetooth": bluetoothStateLabel,
            "wifi_power": wifiPowerOn,
            "location_authorized": locationAuthorized,
            "current_wifi_ssid": currentWifiSSID ?? "",
            "peer": peerName,
            "battery": batteryPct ?? -1,
            "charging": isCharging,
            "mac_battery": macBatteryPct ?? -1,
            "mac_charging": macIsCharging,
            "rssi": rssiDbm,
            "shizuku": shizukuReady,
            "apple_ie": appleIeActive,
            "notification_access": phoneNotificationAccessGranted,
            "notification_sync": phoneNotificationSyncEnabled,
            "mirrored_notifications": notificationStore.notifications.count,
            "unread_notifications": unreadNotificationCount,
            "hotspot": hsLabel,
            "ssid": hotspotSSID ?? "",
            "clipboard_enabled": clipboardSyncEnabled,
            "auto_hotspot": autoHotspotEnabled,
            "readiness_badge": readiness.badge,
            "readiness_title": readiness.title,
            "last_error": lastError ?? ""
        ]
        guard let data = try? JSONSerialization.data(withJSONObject: dict),
              let str = String(data: data, encoding: .utf8) else {
            return "{}"
        }
        return str
    }

    // MARK: - Sleep / Wake Lifecycle (`[S1-07]`)

    private func observeMacSleepWake() {
        let nc = NSWorkspace.shared.notificationCenter
        nc.publisher(for: NSWorkspace.willSleepNotification)
            .receive(on: RunLoop.main)
            .sink { [weak self] _ in
                self?.handleMacWillSleep()
            }
            .store(in: &cancellables)

        nc.publisher(for: NSWorkspace.didWakeNotification)
            .receive(on: RunLoop.main)
            .sink { [weak self] _ in
                self?.handleMacDidWake()
            }
            .store(in: &cancellables)
    }

    private func handleMacWillSleep() {
        debounceTask?.cancel()
        debounceTask = nil
        hotspotTimeoutTask?.cancel()
        hotspotTimeoutTask = nil
        hotspotConnector.cancel()
        isDraggingHotspot = false
        notchPill.dismissNow()
        if case .requestingHotspot = hotspotState {
            stateMachine = HotspotStateMachine(debounceInterval: 5.0)
            hotspotState = .idle
            syncDragPositionFromState()
        }
    }

    private func handleMacDidWake() {
        wifiLinkClient?.handleNetworkChange()
        if let snap = macBatteryMonitor?.currentSnapshot() {
            macBatteryPct = snap.percentage
            macIsCharging = snap.isCharging
        }
        if bluetoothState == .poweredOn && !bleConnected {
            centralManager?.startScanning()
        }
    }

    // MARK: - Unified Transport Send (BLE-First, Apple Continuity Style)

    private func sendControlCommand(msgType: ProtocolConstants.MsgType, payload: Data = Data()) {
        if bleConnected && centralManager.sendControlCommand(
            msgType: msgType,
            payload: payload,
            queueIfRediscovering: !wifiConnected
        ) {
            return
        }
        if wifiConnected && wifiLinkClient.sendControlCommand(msgType: msgType, payload: payload) {
            return
        }
        if msgType == .cmdHotspotOn || msgType == .cmdHotspotOff {
            pendingControlCommand = (msgType, payload, Date())
        }
    }

    private func flushPendingControlCommandIfAny() {
        guard let pending = pendingControlCommand else { return }
        pendingControlCommand = nil
        guard Date().timeIntervalSince(pending.queuedAt) < 8.0 else { return }
        sendControlCommand(msgType: pending.msgType, payload: pending.payload)
    }

    @discardableResult
    private func sendSyncPayload(msgType: ProtocolConstants.MsgType, payload: Data) -> Bool {
        if bleConnected && payload.count <= ProtocolConstants.maxBLEPayloadBytes &&
            centralManager.sendSyncPayload(
                msgType: msgType,
                payload: payload,
                queueIfRediscovering: !wifiConnected
            ) {
            return true
        }
        if wifiConnected {
            return wifiLinkClient.sendSyncPayload(msgType: msgType, payload: payload)
        }
        return false
    }

    /// Sends `CMD_NOTIFICATION_DISMISS` (`0x42`) to Android, returning `true` only when dispatched over an active link (`[S3-06]`).
    private func sendNotificationDismiss(id: String) -> Bool {
        guard isConnected else { return false }
        let payload = PhoneNotificationCodec.encodeKey(id)
        guard !payload.isEmpty else { return false }
        return sendSyncPayload(msgType: .cmdNotificationDismiss, payload: payload)
    }

    private func recomputeLinkState() {
        let wasConnected = isConnected
        isConnected = wifiConnected || bleConnected
        if wifiConnected && bleConnected {
            transportLabel = "Wi-Fi + BT"
        } else if wifiConnected {
            transportLabel = "Wi-Fi"
        } else if bleConnected {
            transportLabel = "Bluetooth"
        } else {
            transportLabel = "Standby"
        }

        if wasConnected && !isConnected {
            // Clear stale peer telemetry so reconnecting never displays old battery or phone name (`[S1-08]`).
            batteryPct = nil
            isCharging = false
            appleIeActive = false
            shizukuReady = false
            peerName = "No Phone Linked"
            debounceTask?.cancel()
            debounceTask = nil

            switch hotspotState {
            case .debouncing, .requestingHotspot:
                hotspotTimeoutTask?.cancel()
                hotspotTimeoutTask = nil
                stateMachine = HotspotStateMachine(debounceInterval: 5.0)
                hotspotState = .idle
                hotspotDragProgress = 0
                notchPill.dismissNow()
            case .joiningHotspot, .connectedToHotspot:
                // Switching from Home Wi-Fi to Phone Hotspot intentionally drops the old Wi-Fi TCP socket
                // for ~1-2s while CoreWLAN associates to swlan0. NEVER cancel HotspotAutoConnector mid-join!
                break
            default:
                hotspotSSID = nil
            }
        }
    }

    // MARK: - Event Handlers

    private func handleWifiLinkEvent(_ event: WifiLinkClient.Event) {
        switch event {
        case .connected(let name, let host):
            wifiConnected = true
            if !name.isEmpty { peerName = name }
            lastError = nil
            recomputeLinkState()
            flushPendingControlCommandIfAny()
            notificationStore.flushPendingRemoteDismisses()
            sendMacStatusToPhone()
            appendActivity(.system, title: "Connected over Wi-Fi", subtitle: "\(peerName) · \(host)")
        case .disconnected:
            wifiConnected = false
            recomputeLinkState()
        case .controlEvent(let msg):
            handleControlEvent(msg)
        case .syncMessage(let msg):
            handleSyncMessage(msg, viaBle: false)
        }
    }

    private func handleBleEvent(_ event: CentralManager.LinkEvent) {
        switch event {
        case .bluetoothState(let state):
            bluetoothState = state
            if state != .poweredOn {
                isScanning = false
            }
        case .scanning:
            isScanning = true
        case .connected(let name, _):
            bleConnected = true
            isScanning = false
            if peerName == "No Phone Linked" || !name.isEmpty { peerName = name }
            lastError = nil
            recomputeLinkState()
            appendActivity(.system, title: "Linked via Bluetooth", subtitle: name)
        case .disconnected:
            bleConnected = false
            recomputeLinkState()
        case .sessionEvent(let sEvent):
            switch sEvent {
            case .ready(let mtu):
                flushPendingControlCommandIfAny()
                notificationStore.flushPendingRemoteDismisses()
                sendMacStatusToPhone()
                appendActivity(.system, title: "Bluetooth ready", subtitle: "MTU \(mtu)")
            case .rssiUpdated(let value):
                rssiDbm = value
            case .controlEvent(let msg):
                handleControlEvent(msg)
            case .syncMessage(let msg):
                handleSyncMessage(msg, viaBle: true)
            case .writeFailed(let isControl, let msgType, let payload):
                // Single-path failover: Wi-Fi if up, else re-queue ONCE on BLE for post-rediscovery flush (`[S3-04a]`).
                if wifiConnected {
                    if isControl {
                        _ = wifiLinkClient.sendControlCommand(msgType: msgType, payload: payload)
                    } else {
                        _ = wifiLinkClient.sendSyncPayload(msgType: msgType, payload: payload)
                    }
                } else if bleConnected {
                    if isControl {
                        _ = centralManager.sendControlCommand(msgType: msgType, payload: payload, queueIfRediscovering: true)
                    } else {
                        _ = centralManager.sendSyncPayload(msgType: msgType, payload: payload, queueIfRediscovering: true)
                    }
                }
            }
        }
    }

    private func handleControlEvent(_ msg: ReassembledMessage) {
        guard let tlvs = try? TlvCodec.decode(msg.payload),
              let type = ProtocolConstants.MsgType(rawValue: msg.msgType) else { return }

        switch type {
        case .evtStatus:
            if let pct = TlvCodec.byte(tlvs, .batteryPct) { batteryPct = Int(pct) }
            if let chg = TlvCodec.bool(tlvs, .isCharging) { isCharging = chg }
            if let sz = TlvCodec.byte(tlvs, .shizukuOk) { shizukuReady = sz == ProtocolConstants.ShizukuStatusCode.ready.rawValue }
            if let ie = TlvCodec.bool(tlvs, .appleIeOk) { appleIeActive = ie }
            if let name = TlvCodec.string(tlvs, .deviceName), !name.isEmpty { peerName = name }
            if let ssid = TlvCodec.string(tlvs, .ssid), !ssid.isEmpty { hotspotSSID = ssid }

            var notifStatusChanged = false
            if let accessOk = TlvCodec.bool(tlvs, .notificationAccessOk) {
                phoneNotificationAccessGranted = accessOk
                notifStatusChanged = true
            }
            if let syncOn = TlvCodec.bool(tlvs, .notificationSyncEnabled) {
                phoneNotificationSyncEnabled = syncOn
                notifStatusChanged = true
            }
            if notifStatusChanged {
                hubWindowController?.updatePhoneNotificationStatus(
                    accessGranted: phoneNotificationAccessGranted,
                    syncEnabled: phoneNotificationSyncEnabled
                )
            }

            // Fast half-open TCP teardown when Android reports its Wi-Fi turned OFF over BLE (`[S4-01]`).
            if let peerWifi = TlvCodec.bool(tlvs, .peerWifiOn),
               !peerWifi,
               wifiConnected,
               !isHotspotActive {
                wifiLinkClient.disconnectCurrentLink()
            }

            if let hsRaw = TlvCodec.byte(tlvs, .hotspotState),
               let hsCode = ProtocolConstants.HotspotStateCode(rawValue: hsRaw) {
                if hsCode == .off {
                    switch hotspotState {
                    case .failed, .connectedToHotspot:
                        hotspotConnector.cancel()
                        applyStateMachineEvent(.hotspotStopped)
                    case .requestingHotspot, .joiningHotspot:
                        if let reqAt = lastHotspotRequestAt, Date().timeIntervalSince(reqAt) > 6.0 {
                            hotspotConnector.cancel()
                            applyStateMachineEvent(.hotspotStopped)
                            notchPill.dismissNow()
                        }
                    default:
                        break
                    }
                } else if hsCode == .active {
                    let targetSsid = hotspotSSID ?? ""
                    let onHotspotNet = (!targetSsid.isEmpty && currentWifiSSID == targetSsid)
                        || (lastWifiIPv4?.hasPrefix("10.") == true)
                        || (lastWifiIPv4?.hasPrefix("192.168.43.") == true)
                    if onHotspotNet, !targetSsid.isEmpty {
                        hotspotConnector.cancel()
                        if case .connectedToHotspot = hotspotState {
                            // Already synced
                        } else {
                            applyStateMachineEvent(.associationSucceeded(ssid: targetSsid))
                        }
                    }
                }
            }

        case .evtHotspotReady:
            hotspotTimeoutTask?.cancel()
            let ssid = TlvCodec.string(tlvs, .ssid) ?? hotspotSSID ?? ""
            let pass = TlvCodec.string(tlvs, .passphrase) ?? ""
            hotspotSSID = ssid.isEmpty ? nil : ssid
            appleIeActive = TlvCodec.bool(tlvs, .appleIeOk) ?? appleIeActive
            guard !ssid.isEmpty else {
                // Transition cleanly out of `.requestingHotspot` so spinner/pill never freeze (`[S1-08]`).
                let msgText = "Save Hotspot SSID & password in Phone Settings"
                lastError = msgText
                applyStateMachineEvent(.hotspotError(message: msgText))
                hotspotDragProgress = 0
                notchPill.dismissNow()
                showToast(msgText, isError: true)
                return
            }
            applyStateMachineEvent(.hotspotReady(ssid: ssid, passphrase: pass))

        case .evtHotspotStopped:
            hotspotTimeoutTask?.cancel()
            hotspotConnector.cancel()
            applyStateMachineEvent(.hotspotStopped)
            hotspotDragProgress = 0
            appendActivity(.hotspot, title: "Hotspot off", subtitle: "Power saved")
            notchPill.present(.hotspotStopped)

        case .evtHotspotError:
            hotspotTimeoutTask?.cancel()
            let reason = TlvCodec.string(tlvs, .errorMsg) ?? "Check your phone"
            lastError = reason
            applyStateMachineEvent(.hotspotError(message: reason))
            hotspotDragProgress = 0
            notchPill.dismissNow()
            appendActivity(.hotspot, title: "Hotspot", subtitle: reason)
            showToast(reason, isError: true)

        default:
            break
        }
    }

    private func handleSyncMessage(_ msg: ReassembledMessage, viaBle: Bool) {
        guard let type = ProtocolConstants.MsgType(rawValue: msg.msgType) else { return }

        // JSON-framed Phone Notification Mirroring opcodes (`0x40`, `0x41`, `0x43`)
        switch type {
        case .cmdNotificationPosted:
            guard let notification = PhoneNotificationCodec.decodePosted(msg.payload) else { return }
            let outcome = notificationStore.ingestPosted(notification)
            switch outcome {
            case .inserted(let clean), .updated(let clean):
                // Avoid clobbering a freshly shown `.otpCopied` Notch Pill when Android emits OTP_EVENT + NOTIFICATION_POSTED back-to-back (`[S3-19]`).
                if let otp = clean.otpCode, !otp.isEmpty {
                    let otpHex = CryptoBox.toHex(CryptoBox.sha256(text: otp))
                    if incomingSyncDedupe.isRecentlySeen(hashHex: otpHex) {
                        return
                    }
                }
                // Suppressed automatically when popover OR Hub window is open; never auto-copies OTP here (OTP_EVENT owns auto-copy).
                notchPill.present(
                    .phoneNotification(
                        appName: clean.appName,
                        title: clean.title,
                        preview: clean.text,
                        isMessage: clean.isMessage,
                        otpCode: clean.otpCode
                    )
                )
            case .duplicate, .rejected:
                break
            }
            return

        case .cmdNotificationRemoved:
            guard let id = PhoneNotificationCodec.decodeKey(msg.payload) else { return }
            notificationStore.ingestRemoved(id: id)
            return

        case .cmdNotificationSnapshot:
            let items = PhoneNotificationCodec.decodeSnapshot(msg.payload)
            // Pass `isPartial: viaBle` so a BLE-capped snapshot merges instead of wiping full Wi-Fi notifications (`#33`, `[S3-05]`).
            notificationStore.ingestSnapshot(items, isPartial: viaBle)
            return

        default:
            break
        }

        // TLV-framed Sync messages
        guard let tlvs = try? TlvCodec.decode(msg.payload) else { return }

        switch type {
        case .clipboardText, .handoffURL:
            guard clipboardSyncEnabled,
                  let text = TlvCodec.string(tlvs, .text),
                  !text.isEmpty else { return }
            let sourceId = TlvCodec.string(tlvs, .sourceId)
            if sourceId == localDeviceId { return }
            let localHex = CryptoBox.toHex(CryptoBox.sha256(text: text))
            guard incomingSyncDedupe.recordIfAbsent(hashHex: localHex) else { return }

            let applied = pasteboardMonitor?.applyRemoteText(
                text,
                sourceId: sourceId,
                sha256: tlvs[ProtocolConstants.TlvTag.sha256.rawValue]
            ) ?? true
            guard applied else { return }

            appendActivity(
                .clipboard,
                title: type == .handoffURL ? "URL from Phone" : "Copied from Phone",
                subtitle: String(text.prefix(80)),
                copyableText: text
            )
            notchPill.present(.clipboardFromPhone(preview: text, isUrl: type == .handoffURL))

        case .otpEvent:
            guard let rawCode = TlvCodec.string(tlvs, .otpCode) else { return }
            let code = rawCode.trimmingCharacters(in: .whitespacesAndNewlines)
            guard code.count >= 4 && code.count <= 10 else { return }

            // Reject stale replayed OTP events older than 180 seconds (`[S3-09]`).
            if let tsMs = TlvCodec.uint64(tlvs, .timestampMs), tsMs > 0 {
                let nowMs = UInt64(Date().timeIntervalSince1970 * 1000)
                if nowMs > tsMs && (nowMs - tsMs) > 180_000 {
                    return
                }
            }

            let sourceId = TlvCodec.string(tlvs, .sourceId)
            let codeHex = CryptoBox.toHex(CryptoBox.sha256(text: code))
            let prefixedHex = CryptoBox.toHex(CryptoBox.sha256(text: "otp:\(code)"))
            guard incomingSyncDedupe.recordIfAbsent(hashHex: codeHex) else { return }
            incomingSyncDedupe.record(hashHex: prefixedHex)

            let sender = TlvCodec.string(tlvs, .otpSender) ?? "Messages"
            let applied = otpInjector?.handleOtpEvent(
                code: code,
                sender: sender,
                sourceId: sourceId,
                sha256: tlvs[ProtocolConstants.TlvTag.sha256.rawValue]
            ) ?? true
            guard applied else { return }

            appendActivity(.otp, title: "OTP \(NotchPillFormatter.formatOtp(code)) copied", subtitle: "From \(sender) · Cmd+V", copyableText: code)
            notchPill.present(.otpCopied(code: code, sender: sender))

        case .lanHandoffReq:
            guard let ip = TlvCodec.string(tlvs, .lanIp),
                  let port = TlvCodec.uint16(tlvs, .lanPort),
                  let token = TlvCodec.string(tlvs, .oneTimeToken),
                  !token.isEmpty else { return }

            // Deduplicate concurrent/retried LAN handoff offers by oneTimeToken (`[S3-12]`).
            guard !seenTransferTokens.contains(token) else { return }
            if seenTransferTokens.count >= 256 {
                seenTransferTokens.removeAll(keepingCapacity: true)
            }
            seenTransferTokens.insert(token)

            let offer = LanTransferClient.Offer(
                ip: ip,
                port: port,
                token: token,
                contentType: TlvCodec.string(tlvs, .contentType) ?? "application/octet-stream",
                byteSize: TlvCodec.uint64(tlvs, .byteSize) ?? 0,
                fileName: TlvCodec.string(tlvs, .fileName) ?? "transfer.bin",
                expectedSha256: tlvs[ProtocolConstants.TlvTag.sha256.rawValue],
                sessionKey: tlvs[ProtocolConstants.TlvTag.lanKey.rawValue]
            )
            transferClearTask?.cancel()
            activeTransferToken = token
            activeTransferFileName = offer.fileName
            activeTransferCompleted = false
            activeTransferSavedURL = nil
            notchPill.present(.fileReceiving(fileName: offer.fileName))
            Task { @MainActor [weak self] in
                guard let self else { return }
                do {
                    let saved = try await self.lanClient.fetch(offer: offer)
                    var enc = TlvCodec.Encoder()
                    enc.putString(.oneTimeToken, token)
                    enc.putBool(.statusOk, true)
                    self.sendSyncPayload(msgType: .lanHandoffDone, payload: enc.build())
                    self.notifications.showFileSavedBanner(fileName: saved.lastPathComponent)
                    self.appendActivity(
                        .file,
                        title: "Saved \(saved.lastPathComponent)",
                        subtitle: "Downloads · Click Show",
                        fileURL: saved
                    )
                    guard self.activeTransferToken == token else { return }
                    self.activeTransferSavedURL = saved
                    self.activeTransferCompleted = true
                    self.rewardPulseToken &+= 1
                    self.notchPill.present(.fileSaved(fileName: saved.lastPathComponent, filePath: saved.path))
                    self.transferClearTask = Task { @MainActor [weak self] in
                        try? await Task.sleep(nanoseconds: 3_200_000_000)
                        guard !Task.isCancelled, let self, self.activeTransferToken == token else { return }
                        self.activeTransferFileName = nil
                        self.activeTransferCompleted = false
                        self.activeTransferSavedURL = nil
                        self.activeTransferToken = nil
                    }
                } catch {
                    var enc = TlvCodec.Encoder()
                    enc.putString(.oneTimeToken, token)
                    enc.putBool(.statusOk, false)
                    self.sendSyncPayload(msgType: .lanHandoffDone, payload: enc.build())
                    // Gate UI error state by matching activeTransferToken so stale retries never clobber a newer/saved file (`[S3-12]`).
                    guard self.activeTransferToken == token else { return }
                    self.activeTransferFileName = nil
                    self.activeTransferCompleted = false
                    self.activeTransferSavedURL = nil
                    self.activeTransferToken = nil
                    self.notchPill.dismissNow()
                    self.lastError = error.localizedDescription
                    self.appendActivity(.file, title: "Transfer failed", subtitle: error.localizedDescription)
                    self.showToast("Transfer failed: \(error.localizedDescription)", isError: true)
                }
            }

        default:
            break
        }
    }

    private func handleWifiSnapshot(_ snapshot: WiFiMonitor.LinkSnapshot) {
        let networkChanged = lastWifiAssociated != nil &&
            (lastWifiAssociated != snapshot.isAssociated
                || lastWifiSSID != snapshot.ssid
                || lastWifiIPv4 != snapshot.localIPv4)
        lastWifiAssociated = snapshot.isAssociated
        lastWifiSSID = snapshot.ssid
        lastWifiIPv4 = snapshot.localIPv4

        let wifiPowerChanged = (wifiPowerOn != snapshot.isPowerOn)
        wifiPowerOn = snapshot.isPowerOn
        locationAuthorized = snapshot.locationAuthorized
        currentWifiSSID = snapshot.ssid

        if !snapshot.isPowerOn {
            previousHomeWifiSSID = nil
            if wifiConnected {
                wifiLinkClient.disconnectCurrentLink()
            }
        }

        if wifiPowerChanged && bleConnected {
            sendMacStatusToPhone()
        }

        if networkChanged {
            wifiLinkClient.handleNetworkChange()
        }

        if snapshot.isAssociated {
            if let realSSID = snapshot.ssid, !realSSID.isEmpty {
                if realSSID != hotspotSSID {
                    previousHomeWifiSSID = realSSID
                }
                applyStateMachineEvent(.wifiLinkChanged(ssid: realSSID, now: Date()))
            } else {
                switch hotspotState {
                case .requestingHotspot, .joiningHotspot, .connectedToHotspot:
                    break
                default:
                    applyStateMachineEvent(.wifiLinkChanged(ssid: "Wi-Fi", now: Date()))
                }
            }
            return
        }
        guard autoHotspotEnabled, bleConnected, snapshot.locationAuthorized, snapshot.isPowerOn else {
            return
        }
        applyStateMachineEvent(.wifiLinkChanged(ssid: nil, now: Date()))
    }

    private func applyStateMachineEvent(_ event: HotspotStateMachine.Event) {
        let action = stateMachine.handle(event)
        hotspotState = stateMachine.state
        syncDragPositionFromState()

        switch action {
        case .startDebounce(let seconds):
            debounceTask?.cancel()
            debounceTask = Task { @MainActor in
                try? await Task.sleep(nanoseconds: UInt64(seconds * 1_000_000_000))
                guard !Task.isCancelled else { return }
                guard self.isConnected else {
                    self.stateMachine = HotspotStateMachine(debounceInterval: 5.0)
                    self.hotspotState = .idle
                    self.syncDragPositionFromState()
                    return
                }
                let knownFound = wifiMonitor.hasKnownPreferredNetworkInRange()
                self.applyStateMachineEvent(.debounceTimerFired(knownNetworkFound: knownFound))
            }

        case .cancelDebounce:
            debounceTask?.cancel()
            debounceTask = nil

        case .sendCommandHotspotOn:
            lastHotspotRequestAt = Date()
            if !wifiPowerOn {
                hotspotConnector.ensureWifiPowerOnAsync()
                notchPill.present(.hotspotWakingWifi)
            }
            var enc = TlvCodec.Encoder()
            enc.putUInt64(.timeoutMs, ProtocolConstants.defaultHotspotTimeoutMs)
            sendControlCommand(msgType: .cmdHotspotOn, payload: enc.build())
            appendActivity(.hotspot, title: "Requested Hotspot", subtitle: "Sent to \(peerName)")
            scheduleHotspotRequestTimeout()

        case .sendCommandHotspotOff:
            debounceTask?.cancel()
            hotspotTimeoutTask?.cancel()
            hotspotConnector.cancel()
            notchPill.dismissNow()
            sendControlCommand(msgType: .cmdHotspotOff)
            if let home = previousHomeWifiSSID, !home.isEmpty {
                Task { @MainActor [weak self] in
                    try? await Task.sleep(nanoseconds: 1_200_000_000)
                    self?.hotspotConnector.preferHomeNetworkIfKnown(previousSSID: home)
                }
            }

        case .associateToHotspot(let ssid, let passphrase):
            hotspotConnector.connect(ssid: ssid, passphrase: passphrase) { [weak self] result in
                Task { @MainActor in
                    switch result {
                    case .success(let joined):
                        self?.applyStateMachineEvent(.associationSucceeded(ssid: joined))
                        if self?.wifiConnected == false {
                            self?.wifiLinkClient.handleNetworkChange()
                        }
                        self?.rewardPulseToken &+= 1
                        self?.notchPill.present(.hotspotBeaming(ssid: joined))
                        self?.appendActivity(.hotspot, title: "Joined \(joined)", subtitle: "Connected to Hotspot")
                    case .failure(let error):
                        self?.applyStateMachineEvent(.associationFailed(reason: error.localizedDescription))
                        self?.lastError = error.localizedDescription
                        self?.notchPill.dismissNow()
                        self?.showToast(error.localizedDescription, isError: true)
                    }
                }
            }

        case .scanKnownNetworks, .none:
            break
        }
    }

    private func scheduleHotspotRequestTimeout() {
        hotspotTimeoutTask?.cancel()
        hotspotTimeoutTask = Task { @MainActor in
            try? await Task.sleep(nanoseconds: 15_000_000_000)
            guard !Task.isCancelled else { return }
            if case .requestingHotspot = self.hotspotState {
                self.applyStateMachineEvent(.hotspotError(message: "Phone didn't respond"))
                self.notchPill.dismissNow()
                self.showToast("Phone didn't respond — check Bluetooth link", isError: true)
            }
        }
    }

    private func syncDragPositionFromState() {
        guard !isDraggingHotspot else { return }
        switch hotspotState {
        case .connectedToHotspot: hotspotDragProgress = 1.0
        case .requestingHotspot, .joiningHotspot: hotspotDragProgress = 0.78
        default: hotspotDragProgress = 0.0
        }
    }

    private func appendActivity(
        _ kind: BridgeActivity.Kind,
        title: String,
        subtitle: String,
        copyableText: String? = nil,
        fileURL: URL? = nil
    ) {
        activities.insert(
            BridgeActivity(kind: kind, title: title, subtitle: subtitle, copyableText: copyableText, fileURL: fileURL),
            at: 0
        )
        // Bound noisy `.system` logs to 12 so they never evict clipboard or file transfer history (`[S3-17]`).
        if kind == .system {
            var sysSeen = 0
            activities.removeAll { item in
                guard item.kind == .system else { return false }
                sysSeen += 1
                return sysSeen > 12
            }
        }
        if activities.count > 80 {
            activities.removeLast(activities.count - 80)
        }
    }

    // MARK: - Local Unix Domain Socket IPC for `continuity-bridge` CLI

    private func startIpcServer() {
        let path = ProtocolConstants.ipcSocketPath
        unlink(path)
        let fd = socket(AF_UNIX, SOCK_STREAM, 0)
        guard fd >= 0 else { return }

        var addr = sockaddr_un()
        addr.sun_family = sa_family_t(AF_UNIX)
        let maxPathLen = MemoryLayout.size(ofValue: addr.sun_path) - 1
        withUnsafeMutablePointer(to: &addr.sun_path.0) { ptr in
            _ = path.withCString { cStr in strncpy(ptr, cStr, maxPathLen) }
        }

        let bound = withUnsafePointer(to: &addr) {
            $0.withMemoryRebound(to: sockaddr.self, capacity: 1) {
                bind(fd, $0, socklen_t(MemoryLayout<sockaddr_un>.size))
            }
        }
        guard bound == 0, listen(fd, 4) == 0 else {
            close(fd)
            return
        }
        ipcListenFd = fd

        let source = DispatchSource.makeReadSource(fileDescriptor: fd, queue: DispatchQueue.global(qos: .utility))
        source.setEventHandler { [weak self] in
            let clientFd = accept(fd, nil, nil)
            guard clientFd >= 0 else { return }
            var buf = [UInt8](repeating: 0, count: 256)
            let count = read(clientFd, &buf, buf.count)
            let cmd = count > 0 ? String(bytes: buf[0..<count], encoding: .utf8)?.trimmingCharacters(in: .whitespacesAndNewlines) ?? "" : ""
            Task { @MainActor [weak self] in
                let response = self?.handleIpcCommand(cmd) ?? "{\"error\":\"unavailable\"}"
                let out = (response + "\n").data(using: .utf8) ?? Data()
                out.withUnsafeBytes { raw in
                    if let base = raw.baseAddress {
                        _ = write(clientFd, base, out.count)
                    }
                }
                close(clientFd)
            }
        }
        source.resume()
        ipcSource = source
    }

    private func handleIpcCommand(_ cmd: String) -> String {
        switch cmd {
        case "status", "json", "hotspot status":
            return statusJSON()
        case "hotspot on":
            applyStateMachineEvent(.manualToggleOn)
            return "{\"ok\":true,\"action\":\"hotspot_on\"}"
        case "hotspot off":
            applyStateMachineEvent(.manualToggleOff)
            return "{\"ok\":true,\"action\":\"hotspot_off\"}"
        case "open hub", "hub":
            openContinuityHub(tab: .notifications)
            return "{\"ok\":true,\"action\":\"open_hub\"}"
        case "rescan":
            rescanNow()
            return "{\"ok\":true,\"action\":\"rescan\"}"
        case "ping":
            var enc = TlvCodec.Encoder()
            enc.putUInt64(.timestampMs, UInt64(Date().timeIntervalSince1970 * 1000))
            sendControlCommand(msgType: .cmdPing, payload: enc.build())
            return "{\"ok\":true,\"connected\":\(isConnected),\"transport\":\"\(transportLabel)\"}"
        case "wifi-link off":
            wifiLinkClient.stop()
            wifiConnected = false
            recomputeLinkState()
            return "{\"ok\":true,\"wifi_link\":false,\"transport\":\"\(transportLabel)\"}"
        case "wifi-link on":
            wifiLinkClient.start()
            return "{\"ok\":true,\"wifi_link_started\":true}"
        default:
            return "{\"error\":\"unknown_command\"}"
        }
    }
}
