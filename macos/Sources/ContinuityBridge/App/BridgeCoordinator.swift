import Combine
import ContinuityBridgeCore
import Darwin
import Foundation
import SwiftUI

public struct BridgeActivity: Identifiable, Sendable {
    public enum Kind: Sendable { case hotspot, clipboard, otp, file, system }
    public let id = UUID()
    public let kind: Kind
    public let title: String
    public let subtitle: String
    public let timestamp = Date()
}

@MainActor
public final class BridgeCoordinator: ObservableObject {
    @Published public var isConnected = false
    @Published public var isScanning = false
    @Published public var peerName = "No Phone Linked"
    @Published public var batteryPct: Int = 100
    @Published public var isCharging = false
    @Published public var rssiDbm: Int = -58
    @Published public var shizukuReady = false
    @Published public var appleIeActive = false
    @Published public var hotspotState: HotspotStateMachine.State = .idle
    @Published public var hotspotSSID: String?
    @Published public var clipboardSyncEnabled = true
    @Published public var autoHotspotEnabled = true
    @Published public var launchAtLogin = false
    @Published public var showPreferences = false
    @Published public var activities: [BridgeActivity] = []
    @Published public var lastError: String?

    private let localDeviceId: String
    private var stateMachine = HotspotStateMachine(debounceInterval: 5.0)
    private var debounceTask: Task<Void, Never>?
    private var ipcSource: DispatchSourceRead?
    private var ipcListenFd: Int32 = -1

    private var centralManager: CentralManager!
    private var wifiMonitor: WiFiMonitor!
    private let hotspotConnector = HotspotAutoConnector()
    private let notifications = NotificationPresenter()
    private let launchManager = LaunchAgentManager()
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
                guard let self, self.clipboardSyncEnabled else { return }
                self.centralManager.sendSyncPayload(msgType: msgType, payload: payload)
                self.appendActivity(.clipboard, title: "Sent to Android", subtitle: preview)
            }
        }
        self.otpInjector = OtpInjector(pasteboardMonitor: pasteboardMonitor, notifications: notifications)

        self.centralManager = CentralManager { [weak self] event in
            Task { @MainActor in self?.handleBleEvent(event) }
        }

        self.wifiMonitor = WiFiMonitor { [weak self] ssid in
            Task { @MainActor in self?.handleWifiLinkChanged(ssid: ssid) }
        }

        pasteboardMonitor.start()
        wifiMonitor.start()
        startIpcServer()
    }

    public func toggleHotspot() {
        if case .connectedToHotspot = hotspotState {
            applyStateMachineEvent(.manualToggleOff)
        } else if case .joiningHotspot = hotspotState {
            applyStateMachineEvent(.manualToggleOff)
        } else {
            applyStateMachineEvent(.manualToggleOn)
        }
    }

    public func requestStatus() {
        centralManager.sendControlCommand(msgType: .cmdRequestStatus)
    }

    public func toggleLaunchAtLogin(_ enabled: Bool) {
        do {
            try launchManager.setEnabled(enabled)
            launchAtLogin = enabled
        } catch {
            lastError = error.localizedDescription
        }
    }

    public func setClipboardSync(_ enabled: Bool) {
        clipboardSyncEnabled = enabled
        pasteboardMonitor.setPaused(!enabled)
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
            "peer": peerName,
            "battery": batteryPct,
            "charging": isCharging,
            "rssi": rssiDbm,
            "shizuku": shizukuReady,
            "apple_ie": appleIeActive,
            "hotspot": hsLabel,
            "ssid": hotspotSSID ?? ""
        ]
        guard let data = try? JSONSerialization.data(withJSONObject: dict),
              let str = String(data: data, encoding: .utf8) else {
            return "{}"
        }
        return str
    }

    // MARK: - Event Handlers

    private func handleBleEvent(_ event: CentralManager.LinkEvent) {
        switch event {
        case .scanning:
            isScanning = true
        case .connected(let name, _):
            isConnected = true
            isScanning = false
            peerName = name
            appendActivity(.system, title: "Linked to \(name)", subtitle: "Encrypted BLE control plane")
        case .disconnected:
            isConnected = false
            appendActivity(.system, title: "Phone disconnected", subtitle: "Backoff reconnect scheduled")
        case .sessionEvent(let sEvent):
            switch sEvent {
            case .ready(let mtu):
                appendActivity(.system, title: "GATT ready", subtitle: "MTU \(mtu) negotiated")
            case .rssiUpdated(let value):
                rssiDbm = value
            case .controlEvent(let msg):
                handleControlEvent(msg)
            case .syncMessage(let msg):
                handleSyncMessage(msg)
            }
        case .bluetoothState:
            break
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
            if let ssid = TlvCodec.string(tlvs, .ssid) { hotspotSSID = ssid }

        case .evtHotspotReady:
            let ssid = TlvCodec.string(tlvs, .ssid) ?? hotspotSSID ?? ""
            let pass = TlvCodec.string(tlvs, .passphrase) ?? ""
            hotspotSSID = ssid
            appleIeActive = TlvCodec.bool(tlvs, .appleIeOk) ?? appleIeActive
            applyStateMachineEvent(.hotspotReady(ssid: ssid, passphrase: pass))

        case .evtHotspotStopped:
            applyStateMachineEvent(.hotspotStopped)
            appendActivity(.hotspot, title: "Hotspot stopped", subtitle: "Power saved")

        case .evtHotspotError:
            let reason = TlvCodec.string(tlvs, .errorMsg) ?? "Hotspot failed"
            lastError = reason
            applyStateMachineEvent(.hotspotError(message: reason))
            appendActivity(.hotspot, title: "Hotspot error", subtitle: reason)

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
                title: type == .handoffURL ? "URL from Android" : "Clipboard from Android",
                subtitle: String(text.prefix(80))
            )

        case .otpEvent:
            guard let code = TlvCodec.string(tlvs, .otpCode) else { return }
            let sender = TlvCodec.string(tlvs, .otpSender) ?? "Messages"
            otpInjector.handleOtpEvent(
                code: code,
                sender: sender,
                sourceId: TlvCodec.string(tlvs, .sourceId),
                sha256: tlvs[ProtocolConstants.TlvTag.sha256.rawValue]
            )
            appendActivity(.otp, title: "OTP \(code) copied", subtitle: "From \(sender) — Cmd+V to paste")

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
                expectedSha256: tlvs[ProtocolConstants.TlvTag.sha256.rawValue]
            )
            Task {
                do {
                    let saved = try await lanClient.fetch(offer: offer)
                    var enc = TlvCodec.Encoder()
                    enc.putString(.oneTimeToken, token)
                    enc.putBool(.statusOk, true)
                    centralManager.sendSyncPayload(msgType: .lanHandoffDone, payload: enc.build())
                    notifications.showFileSavedBanner(fileName: saved.lastPathComponent)
                    appendActivity(.file, title: "Saved \(saved.lastPathComponent)", subtitle: "Downloads · Ephemeral LAN closed")
                } catch {
                    lastError = error.localizedDescription
                }
            }

        default:
            break
        }
    }

    private func handleWifiLinkChanged(ssid: String?) {
        guard autoHotspotEnabled else { return }
        applyStateMachineEvent(.wifiLinkChanged(ssid: ssid, now: Date()))
    }

    private func applyStateMachineEvent(_ event: HotspotStateMachine.Event) {
        let action = stateMachine.handle(event)
        hotspotState = stateMachine.state

        switch action {
        case .startDebounce(let seconds):
            debounceTask?.cancel()
            debounceTask = Task { @MainActor in
                try? await Task.sleep(nanoseconds: UInt64(seconds * 1_000_000_000))
                guard !Task.isCancelled else { return }
                let knownFound = wifiMonitor.hasKnownPreferredNetworkInRange()
                self.applyStateMachineEvent(.debounceTimerFired(knownNetworkFound: knownFound))
            }

        case .cancelDebounce:
            debounceTask?.cancel()
            debounceTask = nil

        case .sendCommandHotspotOn:
            var enc = TlvCodec.Encoder()
            enc.putUInt64(.timeoutMs, ProtocolConstants.defaultHotspotTimeoutMs)
            centralManager.sendControlCommand(msgType: .cmdHotspotOn, payload: enc.build())
            appendActivity(.hotspot, title: "Requesting Instant Hotspot", subtitle: "Sent CMD_HOTSPOT_ON via BLE")

        case .sendCommandHotspotOff:
            centralManager.sendControlCommand(msgType: .cmdHotspotOff)

        case .associateToHotspot(let ssid, let passphrase):
            hotspotConnector.connect(ssid: ssid, passphrase: passphrase) { [weak self] result in
                Task { @MainActor in
                    switch result {
                    case .success(let joined):
                        self?.applyStateMachineEvent(.associationSucceeded(ssid: joined))
                        self?.appendActivity(.hotspot, title: "Joined \(joined)", subtitle: "Apple Vendor IE active")
                    case .failure(let error):
                        self?.applyStateMachineEvent(.associationFailed(reason: error.localizedDescription))
                        self?.lastError = error.localizedDescription
                    }
                }
            }

        case .scanKnownNetworks, .none:
            break
        }
    }

    private func appendActivity(_ kind: BridgeActivity.Kind, title: String, subtitle: String) {
        activities.insert(BridgeActivity(kind: kind, title: title, subtitle: subtitle), at: 0)
        if activities.count > 20 {
            activities.removeLast(activities.count - 20)
        }
    }

    // MARK: - Local Unix Domain Socket IPC for `continuity-bridge` CLI & SketchyBar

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
            guard let self else { return }
            let client = accept(fd, nil, nil)
            guard client >= 0 else { return }
            var buf = [UInt8](repeating: 0, count: 256)
            let n = read(client, &buf, buf.count)
            let cmd = n > 0 ? String(bytes: buf[0..<n], encoding: .utf8)?.trimmingCharacters(in: .whitespacesAndNewlines) ?? "" : ""
            Task { @MainActor in
                let response = self.handleIpcCommand(cmd)
                response.withCString { cStr in _ = write(client, cStr, strlen(cStr)) }
                close(client)
            }
        }
        source.resume()
        ipcSource = source
    }

    private func handleIpcCommand(_ cmd: String) -> String {
        switch cmd {
        case "hotspot on":
            applyStateMachineEvent(.manualToggleOn)
            return "ok: hotspot requested\n"
        case "hotspot off":
            applyStateMachineEvent(.manualToggleOff)
            return "ok: hotspot stop sent\n"
        case "ping":
            centralManager.sendControlCommand(msgType: .cmdPing)
            return "ok: ping sent\n"
        case "hotspot status", "status", "json":
            return statusJSON() + "\n"
        default:
            return "unknown command: \(cmd)\n"
        }
    }
}
