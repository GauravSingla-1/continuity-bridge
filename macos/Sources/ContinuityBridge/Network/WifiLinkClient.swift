import ContinuityBridgeCore
import Darwin
import Foundation
@preconcurrency import Network

/// Zero-config local Wi-Fi link client using Apple Bonjour (`NWBrowser` for `_continuitybridge._tcp`)
/// plus an instant UDP broadcast discovery fallback (port 51822).
/// Connects over persistent TCP carrying the exact same MsgType + TLV frames as BLE.
public final class WifiLinkClient: @unchecked Sendable {
    public enum Event: Sendable {
        case connected(name: String, host: String)
        case disconnected
        case controlEvent(ReassembledMessage)
        case syncMessage(ReassembledMessage)
    }

    private let queue = DispatchQueue(label: "dev.continuitybridge.wifi.link")
    private let onEvent: @Sendable (Event) -> Void

    private var browser: NWBrowser?
    private var connection: NWConnection?
    private var isConnected = false
    private var isConnecting = false
    private var isEnabled = true
    private var currentPeerName = "Android Phone"
    private var currentHost = ""
    private var probeTimer: DispatchSourceTimer?
    private var keepaliveTimer: DispatchSourceTimer?
    private var connectTimeoutWorkItem: DispatchWorkItem?
    private var lastInboundAt = Date()
    private var receiveBuffer = Data()

    public init(onEvent: @escaping @Sendable (Event) -> Void) {
        self.onEvent = onEvent
    }

    public func start() {
        queue.async { [weak self] in
            guard let self else { return }
            self.isEnabled = true
            self.startBonjourBrowser()
            self.startUdpProbeLoop()
            self.startKeepaliveLoop()
            self.sendUdpDiscoveryProbe()
        }
    }

    public func stop() {
        queue.async { [weak self] in
            self?.isEnabled = false
            self?.probeTimer?.cancel()
            self?.probeTimer = nil
            self?.keepaliveTimer?.cancel()
            self?.keepaliveTimer = nil
            self?.browser?.cancel()
            self?.browser = nil
            self?.tearDownConnection(notify: true)
        }
    }

    /// Called when macOS switches Wi-Fi networks (e.g., Home Wi-Fi <-> Galaxy Hotspot) so stale
    /// half-open TCP sockets are torn down immediately and discovery probes the new subnet.
    public func handleNetworkChange() {
        queue.async { [weak self] in
            guard let self, self.isEnabled else { return }
            if self.isConnected || self.isConnecting {
                self.tearDownConnection(notify: true)
            }
            self.sendUdpDiscoveryProbe()
            // Follow-up probes catch newly assigned DHCP leases on the new Wi-Fi/Hotspot subnet
            for delay in [1.2, 2.8] {
                self.queue.asyncAfter(deadline: .now() + delay) { [weak self] in
                    guard let self, self.isEnabled, !self.isConnected, !self.isConnecting else { return }
                    self.sendUdpDiscoveryProbe()
                }
            }
        }
    }

    /// Immediately tears down an active or in-flight Wi-Fi TCP connection (e.g. when BLE reports peer Wi-Fi off
    /// or local Mac Wi-Fi powers off) without waiting for TCP keepalive timeout (`[S4-01]`).
    public func disconnectCurrentLink() {
        queue.async { [weak self] in
            guard let self else { return }
            if self.isConnected || self.isConnecting {
                self.tearDownConnection(notify: true)
            }
        }
    }

    public func rescanNow() {
        queue.async { [weak self] in
            guard let self, self.isEnabled else { return }
            if self.isConnecting {
                self.tearDownConnection(notify: false)
            }
            if !self.isConnected {
                self.startBonjourBrowser()
                self.sendUdpDiscoveryProbe()
            }
        }
    }

    public func sendControlCommand(msgType: ProtocolConstants.MsgType, payload: Data = Data()) -> Bool {
        sendFrame(channel: .control, msgType: msgType.rawValue, payload: payload)
    }

    public func sendSyncPayload(msgType: ProtocolConstants.MsgType, payload: Data) -> Bool {
        sendFrame(channel: .sync, msgType: msgType.rawValue, payload: payload)
    }

    private func sendFrame(channel: ProtocolConstants.WireChannel, msgType: UInt8, payload: Data) -> Bool {
        var frame = Data(capacity: 6 + payload.count)
        frame.append(channel.rawValue)
        frame.append(msgType)
        var lenBE = UInt32(payload.count).bigEndian
        withUnsafeBytes(of: &lenBE) { frame.append(contentsOf: $0) }
        frame.append(payload)

        var dispatched = false
        queue.sync {
            guard self.isConnected, let conn = self.connection else { return }
            dispatched = true
            conn.send(content: frame, completion: .contentProcessed { [weak self] error in
                if error != nil {
                    guard let strongSelf = self else { return }
                    strongSelf.queue.async {
                        strongSelf.tearDownConnection(notify: true)
                    }
                }
            })
        }
        return dispatched
    }

    private func startBonjourBrowser() {
        browser?.cancel()
        let descriptor = NWBrowser.Descriptor.bonjourWithTXTRecord(
            type: ProtocolConstants.wifiNsdServiceType,
            domain: "local."
        )
        let params = NWParameters()
        params.includePeerToPeer = true
        let b = NWBrowser(for: descriptor, using: params)
        b.browseResultsChangedHandler = { [weak self] results, _ in
            guard let self else { return }
            guard !self.isConnected && !self.isConnecting else { return }
            for result in results {
                var peerName = "Android Phone"
                if case .bonjour(let txt) = result.metadata,
                   let nameVal = txt.dictionary["name"], !nameVal.isEmpty {
                    peerName = nameVal
                }
                self.connect(endpoint: result.endpoint, peerName: peerName, hostLabel: "Wi-Fi")
                break
            }
        }
        b.start(queue: queue)
        browser = b
    }

    private func startUdpProbeLoop() {
        probeTimer?.cancel()
        let timer = DispatchSource.makeTimerSource(queue: queue)
        timer.schedule(deadline: .now() + 1.0, repeating: 4.0)
        timer.setEventHandler { [weak self] in
            guard let self, self.isEnabled else { return }
            if !self.isConnected && !self.isConnecting {
                self.sendUdpDiscoveryProbe()
            }
        }
        timer.resume()
        probeTimer = timer
    }

    private func startKeepaliveLoop() {
        keepaliveTimer?.cancel()
        let timer = DispatchSource.makeTimerSource(queue: queue)
        // Tight 2.5s heartbeat / 6.0s silence timeout so simultaneous Wi-Fi+BT drop clears quickly (`[S4-01]`).
        timer.schedule(deadline: .now() + 2.5, repeating: 2.5)
        timer.setEventHandler { [weak self] in
            guard let self, self.isEnabled, self.isConnected, let conn = self.connection else { return }
            if Date().timeIntervalSince(self.lastInboundAt) > 6.0 {
                self.tearDownConnection(notify: true)
                self.sendUdpDiscoveryProbe()
                return
            }
            var enc = TlvCodec.Encoder()
            enc.putUInt64(.timestampMs, UInt64(Date().timeIntervalSince1970 * 1000))
            let payload = enc.build()
            var frame = Data(capacity: 6 + payload.count)
            frame.append(ProtocolConstants.WireChannel.control.rawValue)
            frame.append(ProtocolConstants.MsgType.cmdPing.rawValue)
            var lenBE = UInt32(payload.count).bigEndian
            withUnsafeBytes(of: &lenBE) { frame.append(contentsOf: $0) }
            frame.append(payload)
            conn.send(content: frame, completion: .contentProcessed { [weak self] error in
                if error != nil {
                    guard let strongSelf = self else { return }
                    strongSelf.queue.async {
                        strongSelf.tearDownConnection(notify: true)
                    }
                }
            })
        }
        timer.resume()
        keepaliveTimer = timer
    }

    private func sendUdpDiscoveryProbe() {
        let fd = socket(AF_INET, SOCK_DGRAM, IPPROTO_UDP)
        guard fd >= 0 else { return }
        defer { close(fd) }

        var yes: Int32 = 1
        setsockopt(fd, SOL_SOCKET, SO_BROADCAST, &yes, socklen_t(MemoryLayout<Int32>.size))
        var tv = timeval(tv_sec: 0, tv_usec: 350_000)
        setsockopt(fd, SOL_SOCKET, SO_RCVTIMEO, &tv, socklen_t(MemoryLayout<timeval>.size))

        let probeBytes = Array(ProtocolConstants.wifiDiscoveryProbe.utf8)
        let targets = broadcastAddresses()

        for ipStr in targets {
            var addr = sockaddr_in()
            addr.sin_len = UInt8(MemoryLayout<sockaddr_in>.size)
            addr.sin_family = sa_family_t(AF_INET)
            addr.sin_port = ProtocolConstants.wifiDiscoveryUdpPort.bigEndian
            if inet_pton(AF_INET, ipStr, &addr.sin_addr) == 1 {
                _ = probeBytes.withUnsafeBytes { buf in
                    withUnsafePointer(to: &addr) { ptr in
                        ptr.withMemoryRebound(to: sockaddr.self, capacity: 1) { sockPtr in
                            sendto(fd, buf.baseAddress, buf.count, 0, sockPtr, socklen_t(MemoryLayout<sockaddr_in>.size))
                        }
                    }
                }
            }
        }

        var recvBuf = [UInt8](repeating: 0, count: 512)
        let n = recv(fd, &recvBuf, recvBuf.count, 0)
        guard n > 0,
              let reply = String(bytes: recvBuf[0..<n], encoding: .utf8)?.trimmingCharacters(in: .whitespacesAndNewlines) else {
            return
        }
        // Format: CONTINUITY_BRIDGE_HERE|<ip>|<port>|<name>
        let parts = reply.split(separator: "|", maxSplits: 3, omittingEmptySubsequences: false)
        guard parts.count >= 4,
              parts[0] == "CONTINUITY_BRIDGE_HERE",
              let portNum = UInt16(parts[2]),
              let nwPort = NWEndpoint.Port(rawValue: portNum) else {
            return
        }
        let host = String(parts[1])
        let name = String(parts[3])
        if !isConnected && !isConnecting {
            connect(endpoint: .hostPort(host: NWEndpoint.Host(host), port: nwPort), peerName: name, hostLabel: host)
        }
    }

    private func broadcastAddresses() -> [String] {
        var result = Set<String>(["255.255.255.255"])
        var ifaddr: UnsafeMutablePointer<ifaddrs>?
        guard getifaddrs(&ifaddr) == 0, let first = ifaddr else { return Array(result) }
        defer { freeifaddrs(ifaddr) }

        var ptr: UnsafeMutablePointer<ifaddrs>? = first
        while let current = ptr {
            let flags = Int32(current.pointee.ifa_flags)
            if (flags & IFF_UP) != 0,
               (flags & IFF_BROADCAST) != 0,
               (flags & IFF_LOOPBACK) == 0,
               let dst = current.pointee.ifa_dstaddr,
               dst.pointee.sa_family == UInt8(AF_INET) {
                var hostBuf = [CChar](repeating: 0, count: Int(NI_MAXHOST))
                if getnameinfo(dst, socklen_t(dst.pointee.sa_len), &hostBuf, socklen_t(hostBuf.count), nil, 0, NI_NUMERICHOST) == 0 {
                    let ip = hostBuf.withUnsafeBufferPointer { buf -> String in
                        guard let base = buf.baseAddress else { return "" }
                        return String(cString: base)
                    }
                    if !ip.isEmpty { result.insert(ip) }
                }
            }
            ptr = current.pointee.ifa_next
        }
        return Array(result)
    }

    private func connect(endpoint: NWEndpoint, peerName: String, hostLabel: String) {
        tearDownConnection(notify: false)
        isConnecting = true
        currentPeerName = peerName
        currentHost = hostLabel

        let tcpOptions = NWProtocolTCP.Options()
        tcpOptions.noDelay = true
        tcpOptions.enableKeepalive = true
        tcpOptions.keepaliveIdle = 10
        let params = NWParameters(tls: nil, tcp: tcpOptions)

        let conn = NWConnection(to: endpoint, using: params)
        connection = conn
        receiveBuffer.removeAll(keepingCapacity: true)

        connectTimeoutWorkItem?.cancel()
        let timeoutItem = DispatchWorkItem { [weak self] in
            guard let self, self.isConnecting, self.connection === conn else { return }
            self.tearDownConnection(notify: false)
        }
        connectTimeoutWorkItem = timeoutItem
        queue.asyncAfter(deadline: .now() + 6.0, execute: timeoutItem)

        conn.stateUpdateHandler = { [weak self] state in
            guard let self, self.connection === conn else { return }
            switch state {
            case .ready:
                self.connectTimeoutWorkItem?.cancel()
                self.connectTimeoutWorkItem = nil
                self.isConnecting = false
                self.isConnected = true
                self.lastInboundAt = Date()
                self.onEvent(.connected(name: self.currentPeerName, host: self.currentHost))
                self.sendMacHelloStatusRequest()
                self.receiveNextChunk(on: conn)
            case .waiting, .failed, .cancelled:
                self.tearDownConnection(notify: true)
            default:
                break
            }
        }
        conn.start(queue: queue)
    }

    private func sendMacHelloStatusRequest() {
        let macName = Host.current().localizedName ?? "Mac"
        var enc = TlvCodec.Encoder()
        enc.putString(.deviceName, macName)
        let payload = enc.build()
        var frame = Data(capacity: 6 + payload.count)
        frame.append(ProtocolConstants.WireChannel.control.rawValue)
        frame.append(ProtocolConstants.MsgType.cmdRequestStatus.rawValue)
        var lenBE = UInt32(payload.count).bigEndian
        withUnsafeBytes(of: &lenBE) { frame.append(contentsOf: $0) }
        frame.append(payload)
        connection?.send(content: frame, completion: .contentProcessed { _ in })
    }

    private func receiveNextChunk(on conn: NWConnection) {
        conn.receive(minimumIncompleteLength: 1, maximumLength: 16_384) { [weak self] data, _, isComplete, error in
            guard let self else { return }
            if let data, !data.isEmpty {
                self.lastInboundAt = Date()
                self.receiveBuffer.append(data)
                self.drainFrames()
            }
            if isComplete || error != nil {
                self.tearDownConnection(notify: true)
                return
            }
            if self.connection === conn && self.isConnected {
                self.receiveNextChunk(on: conn)
            }
        }
    }

    private func drainFrames() {
        while receiveBuffer.count >= 6 {
            let channel = receiveBuffer[receiveBuffer.startIndex]
            let msgType = receiveBuffer[receiveBuffer.startIndex + 1]
            let b0 = UInt32(receiveBuffer[receiveBuffer.startIndex + 2]) << 24
            let b1 = UInt32(receiveBuffer[receiveBuffer.startIndex + 3]) << 16
            let b2 = UInt32(receiveBuffer[receiveBuffer.startIndex + 4]) << 8
            let b3 = UInt32(receiveBuffer[receiveBuffer.startIndex + 5])
            let payloadLen = Int(b0 | b1 | b2 | b3)

            guard payloadLen >= 0 && payloadLen <= 65_536 else {
                tearDownConnection(notify: true)
                return
            }
            guard receiveBuffer.count >= 6 + payloadLen else {
                return
            }

            let payloadStart = receiveBuffer.startIndex + 6
            let payloadEnd = payloadStart + payloadLen
            let payload = Data(receiveBuffer[payloadStart..<payloadEnd])
            receiveBuffer.removeFirst(6 + payloadLen)

            let msg = ReassembledMessage(
                version: ProtocolConstants.protocolVersion,
                msgType: msgType,
                msgId: 0,
                payload: payload
            )
            if channel == ProtocolConstants.WireChannel.control.rawValue {
                onEvent(.controlEvent(msg))
            } else if channel == ProtocolConstants.WireChannel.sync.rawValue {
                onEvent(.syncMessage(msg))
            }
        }
    }

    private func tearDownConnection(notify: Bool) {
        connectTimeoutWorkItem?.cancel()
        connectTimeoutWorkItem = nil
        let wasConnected = isConnected
        isConnected = false
        isConnecting = false
        connection?.stateUpdateHandler = nil
        connection?.cancel()
        connection = nil
        receiveBuffer.removeAll(keepingCapacity: false)
        if notify && wasConnected {
            onEvent(.disconnected)
        }
    }
}
