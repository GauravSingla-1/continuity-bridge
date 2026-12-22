@preconcurrency import CoreWLAN
import Foundation
import os

/// Cancellable SoftAP joiner using CoreWLAN with fast beacon retries and `networksetup` fallback.
/// Uses a generation token so turning Hotspot OFF mid-join never emits a stale failure callback.
public final class HotspotAutoConnector: @unchecked Sendable {
    private let logger = Logger(subsystem: "dev.continuitybridge.macos", category: "HotspotAutoConnector")
    private let queue = DispatchQueue(label: "dev.continuitybridge.hotspot.connector")
    private let client = CWWiFiClient.shared()
    private let stateLock = NSLock()
    private var generation: UInt64 = 0

    public init() {}

    /// Immediately invalidates any in-flight scan/join attempt so it stops quietly with no callback.
    public func cancel() {
        stateLock.withLock {
            generation &+= 1
        }
    }

    /// Gently nudges macOS back onto the previously connected home Wi-Fi (when known) so
    /// switching off Instant Hotspot returns to Home Wi-Fi in ~2s. Never calls bare `disassociate()`,
    /// so macOS auto-join always takes over seamlessly when `previousSSID` is unknown.
    public func preferHomeNetworkIfKnown(previousSSID: String?) {
        guard let prev = previousSSID, !prev.isEmpty else { return }
        queue.async { [weak self] in
            guard let self, let interface = self.client.interface() else { return }
            if interface.ssid() == prev { return }
            let ifName = interface.interfaceName ?? "en0"
            let proc = Process()
            proc.executableURL = URL(fileURLWithPath: "/usr/sbin/networksetup")
            proc.arguments = ["-setairportnetwork", ifName, prev]
            proc.standardOutput = Pipe()
            proc.standardError = Pipe()
            if (try? proc.run()) != nil {
                proc.waitUntilExit()
                if proc.terminationStatus == 0 {
                    self.logger.info("Rejoined previous Wi-Fi \(prev, privacy: .public)")
                }
            }
        }
    }

    private func nextGeneration() -> UInt64 {
        stateLock.withLock {
            generation &+= 1
            return generation
        }
    }

    private func isCurrent(_ gen: UInt64) -> Bool {
        stateLock.withLock { generation == gen }
    }

    public func connect(
        ssid: String,
        passphrase: String,
        maxWaitSeconds: TimeInterval = 18.0,
        completion: @escaping @Sendable (Result<String, Error>) -> Void
    ) {
        let gen = nextGeneration()
        queue.async { [weak self] in
            guard let self, self.isCurrent(gen) else { return }
            guard let interface = self.client.interface() else {
                if self.isCurrent(gen) { completion(.failure(ConnectorError.noWifiInterface)) }
                return
            }

            if interface.ssid() == ssid {
                self.logger.info("Already associated with hotspot \(ssid, privacy: .public)")
                if self.isCurrent(gen) { completion(.success(ssid)) }
                return
            }

            let ifName = interface.interfaceName ?? "en0"
            let deadline = Date().addingTimeInterval(maxWaitSeconds)
            let ssidData = ssid.data(using: .utf8)
            var delaySeconds: TimeInterval = 0.35
            var attempt = 0

            while Date() < deadline && self.isCurrent(gen) {
                attempt += 1
                var targetNetwork: CWNetwork?

                if let bySsid = try? interface.scanForNetworks(withSSID: ssidData), let first = bySsid.first {
                    targetNetwork = first
                } else if let all = try? interface.scanForNetworks(withName: nil),
                          let matched = all.first(where: { $0.ssid == ssid }) {
                    targetNetwork = matched
                }

                guard self.isCurrent(gen) else { return }

                if let target = targetNetwork {
                    do {
                        try interface.associate(to: target, password: passphrase)
                        self.logger.info("CoreWLAN associated with \(ssid, privacy: .public) on attempt \(attempt)")
                        if self.isCurrent(gen) { completion(.success(ssid)) }
                        return
                    } catch {
                        self.logger.warning("CoreWLAN associate attempt \(attempt) failed: \(error.localizedDescription, privacy: .public)")
                    }
                }

                guard self.isCurrent(gen) else { return }

                if attempt >= 2, self.associateViaNetworkSetup(interfaceName: ifName, ssid: ssid, passphrase: passphrase) {
                    self.logger.info("networksetup associated with \(ssid, privacy: .public) on attempt \(attempt)")
                    if self.isCurrent(gen) { completion(.success(ssid)) }
                    return
                }

                // Sleep in short slices so cancel() exits promptly
                let sliceEnd = Date().addingTimeInterval(delaySeconds)
                while Date() < sliceEnd && self.isCurrent(gen) {
                    Thread.sleep(forTimeInterval: 0.1)
                }
                delaySeconds = min(delaySeconds * 1.45, 1.8)
            }

            guard self.isCurrent(gen) else { return }
            self.logger.error("Timed out joining hotspot \(ssid, privacy: .public) after \(attempt) attempts")
            completion(.failure(ConnectorError.ssidNotFound(ssid)))
        }
    }

    private func associateViaNetworkSetup(interfaceName: String, ssid: String, passphrase: String) -> Bool {
        let proc = Process()
        proc.executableURL = URL(fileURLWithPath: "/usr/sbin/networksetup")
        proc.arguments = passphrase.isEmpty
            ? ["-setairportnetwork", interfaceName, ssid]
            : ["-setairportnetwork", interfaceName, ssid, passphrase]
        let pipe = Pipe()
        proc.standardOutput = pipe
        proc.standardError = pipe
        do {
            try proc.run()
            proc.waitUntilExit()
            let output = String(data: pipe.fileHandleForReading.readDataToEndOfFile(), encoding: .utf8) ?? ""
            let ok = proc.terminationStatus == 0
                && !output.localizedCaseInsensitiveContains("failed")
                && !output.localizedCaseInsensitiveContains("could not find")
                && !output.localizedCaseInsensitiveContains("error")
            if !ok && !output.isEmpty {
                logger.debug("networksetup fallback rc=\(proc.terminationStatus): \(output.trimmingCharacters(in: .whitespacesAndNewlines), privacy: .public)")
            }
            return ok
        } catch {
            return false
        }
    }

    public enum ConnectorError: LocalizedError {
        case noWifiInterface
        case ssidNotFound(String)

        public var errorDescription: String? {
            switch self {
            case .noWifiInterface:
                return "No Wi-Fi interface available"
            case .ssidNotFound(let ssid):
                return "Could not find hotspot '\(ssid)' within timeout"
            }
        }
    }
}
