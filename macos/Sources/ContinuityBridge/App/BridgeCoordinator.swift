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
    @Published public var batteryPct: Int = 100
    @Published public var isCharging = false
    @Published public var macBatteryPct: Int?
    @Published public var macIsCharging = false
    @Published public var rssiDbm: Int = -58
    @Published public var shizukuReady = false
    @Published public var appleIeActive = false
    @Published public var hotspotState: HotspotStateMachine.State = .idle
    @Published public var hotspotSSID: String?
    @Published public var clipboardSyncEnabled = true
    @Published public var autoHotspotEnabled = true
    @Published public var launchAtLogin = false
    @Published public var showPreferences = false
    @Published public var showActivity = false
    @Published public var hotspotDragProgress: CGFloat = 0
    @Published public var isDraggingHotspot = false
    @Published public var lastDragDetent: Int = 0
    @Published public var rewardRingScale: CGFloat = 0.65
    @Published public var rewardRingOpacity: Double = 0
    @Published public var isHoveringSettings = false
    @Published public var isHoveringActivity = false
    @Published public var isHoveringRefresh = false
    @Published public var activities: [BridgeActivity] = []
    @Published public var activeTransferFileName: String?
    @Published public var activeTransferCompleted = false
    @Published public var rewardPulseToken: Int = 0
    @Published public var lastError: String?
    @Published public var toastMessage: String?
    @Published public var toastIsError = false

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

    private var centralManager: CentralManager!
    private var wifiLinkClient: WifiLinkClient!
    private var wifiMonitor: WiFiMonitor!
    private let hotspotConnector = HotspotAutoConnector()
    private let notifications = NotificationPresenter()
    private let notchPill = NotchPillController()
    private let launchManager = LaunchAgentManager()
    private var macBatteryMonitor: MacBatteryMonitor!
    private var pasteboardMonitor: PasteboardMonitor!
    private var otpInjector: OtpInjector!
    private let lanClient = LanTransferClient()

    public init() {
        let key = "dev.continuitybridge.device_id"
        if let saved = UserDefaults.standard.string(forKey: key) {
            self.localDeviceId = saved
        } else {
            let fresh = UUID().uuidString
            UserDefaults.standard.set(fresh, forKey: key)
            self.localDeviceId = fresh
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
        self.notchPill.onRevealFile = { [weak self] url in
            self?.revealFile(url)
        }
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

        pasteboardMonitor.start()
        wifiMonitor.start()
        wifiLinkClient.start()
        macBatteryMonitor.start()
        startIpcServer()
    }

    public var isHotspotActive: Bool {
        if case .connectedToHotspot = hotspotState { return true }
        return false
    }

    public func toggleActivityPanel() {
        showActivity.toggle()
        if showActivity { showPreferences = false }
    }

    public func togglePreferencesPanel() {
        showPreferences.toggle()
        if showPreferences { showActivity = false }
    }

    public func clearActivities() {
        activities.removeAll()
        showToast("Activity cleared")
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
            showToast("Galaxy not linked yet — check Bluetooth or Wi-Fi", isError: true)
            return
        }
        applyStateMachineEvent(.manualToggleOn)
    }

    public func rescanNow() {
        wifiLinkClient.rescanNow()
        if bluetoothState == .poweredOn {
            centralManager.startScanning()
        }
        showToast("Looking for Galaxy…")
    }

    public func requestStatus() {
        sendControlCommand(msgType: .cmdRequestStatus)
        sendMacStatusToPhone()
    }

    private func sendMacStatusToPhone(snapshot: MacBatteryMonitor.Snapshot? = nil) {
        let snap = snapshot ?? macBatteryMonitor.currentSnapshot()
        var enc = TlvCodec.Encoder()
        enc.putString(.deviceName, snap.deviceName)
        if let pct = snap.percentage {
            enc.putByte(.batteryPct, UInt8(clamping: pct))
        }
        enc.putBool(.isCharging, snap.isCharging)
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
        pasteboardMonitor.setPaused(!enabled)
        showToast(enabled ? "Universal Clipboard on" : "Universal Clipboard paused")
    }

    public func setAutoHotspotEnabled(_ enabled: Bool) {
        autoHotspotEnabled = enabled
        UserDefaults.standard.set(enabled, forKey: "dev.continuitybridge.auto_hotspot")
        if enabled {
            if !wifiMonitor.isLocationAuthorized {
                if wifiMonitor.locationAuthorizationStatus == .notDetermined {
                    wifiMonitor.requestLocationPermission()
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

    public func requestLocationOrOpenSettings() {
        let status = wifiMonitor.locationAuthorizationStatus
        if status == .notDetermined {
            wifiMonitor.requestLocationPermission()
            showToast("Approve Location prompt for Wi-Fi SSID")
        } else {
            if let url = URL(string: "x-apple.systempreferences:com.apple.preference.security?Privacy_LocationServices") {
                NSWorkspace.shared.open(url)
            }
            showToast("Enable ContinuityBridge in Location Services")
        }
    }

    public func copyToPasteboard(_ text: String) {
        NSPasteboard.general.clearContents()
        NSPasteboard.general.setString(text, forType: .string)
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
            try? await Task.sleep(nanoseconds: isError ? 3_200_000_000 : 2_200_000_000)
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
            "battery": batteryPct,
            "charging": isCharging,
            "mac_battery": macBatteryPct ?? -1,
            "mac_charging": macIsCharging,
            "rssi": rssiDbm,
            "shizuku": shizukuReady,
            "apple_ie": appleIeActive,
            "hotspot": hsLabel,
            "ssid": hotspotSSID ?? "",
            "clipboard_enabled": clipboardSyncEnabled,
            "auto_hotspot": autoHotspotEnabled,
            "last_error": lastError ?? ""
        ]
        guard let data = try? JSONSerialization.data(withJSONObject: dict),
              let str = String(data: data, encoding: .utf8) else {
            return "{}"
        }
        return str
    }

    // MARK: - Unified Transport Send (BLE-First, Apple Continuity Style)

    private func sendControlCommand(msgType: ProtocolConstants.MsgType, payload: Data = Data()) {
        // BLE stays continuously alive across Wi-Fi <-> Hotspot network transitions (zero zombie TCP risk).
        // If BLE is mid-rediscovery (e.g. Samsung mcfserver Service Changed), fail over to Wi-Fi immediately if up,
        // otherwise queue on BLE for automatic flush (~150ms).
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
        // If both links are momentarily down during a subnet switch, queue Hotspot ON/OFF for immediate flush on reconnect.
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

    private func sendSyncPayload(msgType: ProtocolConstants.MsgType, payload: Data) {
        if bleConnected && payload.count <= ProtocolConstants.maxBLEPayloadBytes &&
            centralManager.sendSyncPayload(
                msgType: msgType,
                payload: payload,
                queueIfRediscovering: !wifiConnected
            ) {
            return
        }
        if wifiConnected {
            _ = wifiLinkClient.sendSyncPayload(msgType: msgType, payload: payload)
        }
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
            shizukuReady = false
            debounceTask?.cancel()
            switch hotspotState {
            case .debouncing:
                stateMachine = HotspotStateMachine(debounceInterval: 5.0)
                hotspotState = .idle
                hotspotDragProgress = 0
            case .joiningHotspot, .connectedToHotspot:
                // Switching from Home Wi-Fi to Galaxy Hotspot intentionally drops the old Wi-Fi TCP socket
                // for ~1-2s while CoreWLAN associates to swlan0. NEVER cancel HotspotAutoConnector mid-join!
                break
            default:
                break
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
            sendMacStatusToPhone()
            appendActivity(.system, title: "Connected over Wi-Fi", subtitle: "\(peerName) · \(host)")
            showToast("Connected to \(peerName)")
        case .disconnected:
            wifiConnected = false
            recomputeLinkState()
        case .controlEvent(let msg):
            handleControlEvent(msg)
        case .syncMessage(let msg):
            handleSyncMessage(msg)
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
            if !wifiConnected { showToast("Connected to \(name)") }
        case .disconnected:
            bleConnected = false
            recomputeLinkState()
        case .sessionEvent(let sEvent):
            switch sEvent {
            case .ready(let mtu):
                flushPendingControlCommandIfAny()
                sendMacStatusToPhone()
                appendActivity(.system, title: "Bluetooth ready", subtitle: "MTU \(mtu)")
            case .rssiUpdated(let value):
                rssiDbm = value
            case .controlEvent(let msg):
                handleControlEvent(msg)
            case .syncMessage(let msg):
                handleSyncMessage(msg)
            case .writeFailed(let isControl, let msgType, let payload):
                // Seamless failover to Wi-Fi if BLE GATT handles were invalidated mid-write
                if wifiConnected {
                    if isControl {
                        _ = wifiLinkClient.sendControlCommand(msgType: msgType, payload: payload)
                    } else {
                        _ = wifiLinkClient.sendSyncPayload(msgType: msgType, payload: payload)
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
            hotspotSSID = ssid
            appleIeActive = TlvCodec.bool(tlvs, .appleIeOk) ?? appleIeActive
            guard !ssid.isEmpty else {
                showToast("Hotspot is on — save SSID & password in Phone Settings to auto-join")
                return
            }
            applyStateMachineEvent(.hotspotReady(ssid: ssid, passphrase: pass))
            showToast("Joining \(ssid)…")

        case .evtHotspotStopped:
            hotspotTimeoutTask?.cancel()
            hotspotConnector.cancel()
            applyStateMachineEvent(.hotspotStopped)
            hotspotDragProgress = 0
            appendActivity(.hotspot, title: "Hotspot off", subtitle: "Power saved")
            notchPill.present(.hotspotStopped)
            showToast("Hotspot off")

        case .evtHotspotError:
            hotspotTimeoutTask?.cancel()
            let reason = TlvCodec.string(tlvs, .errorMsg) ?? "Check your Galaxy phone"
            lastError = reason
            applyStateMachineEvent(.hotspotError(message: reason))
            hotspotDragProgress = 0
            appendActivity(.hotspot, title: "Hotspot", subtitle: reason)
            showToast(reason, isError: false)

        default:
            break
        }
    }

    private func handleSyncMessage(_ msg: ReassembledMessage) {
        guard let tlvs = try? TlvCodec.decode(msg.payload),
              let type = ProtocolConstants.MsgType(rawValue: msg.msgType) else { return }

        switch type {
        case .clipboardText, .handoffURL:
            guard clipboardSyncEnabled,
                  let text = TlvCodec.string(tlvs, .text) else { return }
            pasteboardMonitor.applyRemoteText(
                text,
                sourceId: TlvCodec.string(tlvs, .sourceId),
                sha256: tlvs[ProtocolConstants.TlvTag.sha256.rawValue]
            )
            appendActivity(
                .clipboard,
                title: type == .handoffURL ? "URL from Phone" : "Copied from Phone",
                subtitle: String(text.prefix(80)),
                copyableText: text
            )
            notchPill.present(.clipboardFromPhone(preview: text, isUrl: type == .handoffURL))
            showToast(type == .handoffURL ? "URL copied from Phone" : "Copied from Phone")

        case .otpEvent:
            guard let code = TlvCodec.string(tlvs, .otpCode) else { return }
            let sender = TlvCodec.string(tlvs, .otpSender) ?? "Messages"
            otpInjector.handleOtpEvent(
                code: code,
                sender: sender,
                sourceId: TlvCodec.string(tlvs, .sourceId),
                sha256: tlvs[ProtocolConstants.TlvTag.sha256.rawValue]
            )
            appendActivity(.otp, title: "OTP \(code) copied", subtitle: "From \(sender) · Cmd+V", copyableText: code)
            notchPill.present(.otpCopied(code: code, sender: sender))
            showToast("OTP \(code) copied · Cmd+V")

        case .lanHandoffReq:
            guard let ip = TlvCodec.string(tlvs, .lanIp),
                  let port = TlvCodec.uint16(tlvs, .lanPort),
                  let token = TlvCodec.string(tlvs, .oneTimeToken) else { return }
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
            activeTransferFileName = offer.fileName
            activeTransferCompleted = false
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
                    self.activeTransferCompleted = true
                    self.rewardPulseToken &+= 1
                    self.notchPill.present(.fileSaved(fileName: saved.lastPathComponent, filePath: saved.path))
                    self.showToast("Saved \(saved.lastPathComponent)")
                    self.transferClearTask = Task { @MainActor [weak self] in
                        try? await Task.sleep(nanoseconds: 2_600_000_000)
                        guard !Task.isCancelled else { return }
                        self?.activeTransferFileName = nil
                        self?.activeTransferCompleted = false
                    }
                } catch {
                    self.activeTransferFileName = nil
                    self.activeTransferCompleted = false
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

        wifiPowerOn = snapshot.isPowerOn
        locationAuthorized = snapshot.locationAuthorized
        currentWifiSSID = snapshot.ssid

        if !snapshot.isPowerOn {
            previousHomeWifiSSID = nil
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
                // SSID is nil when macOS Location Services is not yet authorized.
                // Never clobber an active/joining hotspot state with a synthetic "Wi-Fi" SSID!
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
                showToast("Turning on Mac Wi-Fi & Hotspot…")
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
            sendControlCommand(msgType: .cmdHotspotOff)
            if let home = previousHomeWifiSSID, !home.isEmpty {
                Task { @MainActor [weak self] in
                    // Wait briefly for SoftAP teardown + CMD_HOTSPOT_OFF flush, then nudge back to Home Wi-Fi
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
                        self?.showToast("Connected · \(joined)")
                    case .failure(let error):
                        self?.applyStateMachineEvent(.associationFailed(reason: error.localizedDescription))
                        self?.lastError = error.localizedDescription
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
                self.applyStateMachineEvent(.hotspotError(message: "Galaxy didn't respond"))
                self.showToast("Galaxy didn't respond — check Bluetooth link", isError: true)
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
        if activities.count > 20 {
            activities.removeLast(activities.count - 20)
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
