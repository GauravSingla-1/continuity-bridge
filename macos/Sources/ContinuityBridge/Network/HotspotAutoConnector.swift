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
            guard let self, let interface = self.client.interface(), interface.powerOn() else { return }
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

    /// Powers on Mac Wi-Fi asynchronously (if currently powered off) while the phone boots its SoftAP,
    /// overlapping Wi-Fi radio warm-up with Android SoftAP startup.
    public func ensureWifiPowerOnAsync() {
        let gen = nextGeneration()
        queue.async { [weak self] in
            guard let self, self.isCurrent(gen) else { return }
            guard let interface = self.client.interface() else { return }
            let ifName = interface.interfaceName ?? "en0"
            _ = self.ensureWifiPowerOn(interface: interface, interfaceName: ifName, gen: gen)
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

    private func sleepCancellable(_ duration: TimeInterval, gen: UInt64) {
        let end = Date().addingTimeInterval(duration)
        while Date() < end && isCurrent(gen) {
            Thread.sleep(forTimeInterval: 0.1)
        }
    }

    /// Ensures the Mac Wi-Fi radio is powered on before scanning or associating.
    /// Tries CoreWLAN `setPower(true)` first, falls back to `networksetup -setairportpower <if> on`,
    /// and waits briefly for the radio to come online.
    private func ensureWifiPowerOn(interface: CWInterface, interfaceName: String, gen: UInt64) -> Bool {
        if interface.powerOn() {
            return true
        }

        logger.info("Mac Wi-Fi (\(interfaceName, privacy: .public)) is off; powering on for Instant Hotspot")
        do {
            try interface.setPower(true)
        } catch {
            logger.warning("CoreWLAN setPower(true) failed: \(error.localizedDescription, privacy: .public)")
        }

        if !interface.powerOn() {
            _ = powerOnViaNetworkSetup(interfaceName: interfaceName)
        }

        let powerDeadline = Date().addingTimeInterval(5.0)
        while Date() < powerDeadline && isCurrent(gen) {
            if interface.powerOn() {
                // Allow brief firmware settle time after cold power-on before first beacon scan.
                sleepCancellable(0.6, gen: gen)
                logger.info("Mac Wi-Fi (\(interfaceName, privacy: .public)) powered on")
                return true
            }
            Thread.sleep(forTimeInterval: 0.1)
        }

        return interface.powerOn()
    }

    private func powerOnViaNetworkSetup(interfaceName: String) -> Bool {
        let proc = Process()
        proc.executableURL = URL(fileURLWithPath: "/usr/sbin/networksetup")
        proc.arguments = ["-setairportpower", interfaceName, "on"]
        let pipe = Pipe()
        proc.standardOutput = pipe
        proc.standardError = pipe
        do {
            try proc.run()
            proc.waitUntilExit()
            let output = String(data: pipe.fileHandleForReading.readDataToEndOfFile(), encoding: .utf8) ?? ""
            if proc.terminationStatus != 0 {
                logger.warning("networksetup -setairportpower on rc=\(proc.terminationStatus): \(output.trimmingCharacters(in: .whitespacesAndNewlines), privacy: .public)")
            }
            return proc.terminationStatus == 0
        } catch {
            logger.warning("Failed to invoke networksetup -setairportpower: \(error.localizedDescription, privacy: .public)")
            return false
        }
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

            let ifName = interface.interfaceName ?? "en0"
            guard self.ensureWifiPowerOn(interface: interface, interfaceName: ifName, gen: gen) else {
                if self.isCurrent(gen) { completion(.failure(ConnectorError.wifiPowerOnFailed)) }
                return
            }
            guard self.isCurrent(gen) else { return }

            if interface.ssid() == ssid {
                self.logger.info("Already associated with hotspot \(ssid, privacy: .public)")
                if self.isCurrent(gen) { completion(.success(ssid)) }
                return
            }

            let deadline = Date().addingTimeInterval(maxWaitSeconds)
            let ssidData = ssid.data(using: .utf8)
            var delaySeconds: TimeInterval = 0.35
            var attempt = 0

            while Date() < deadline && self.isCurrent(gen) {
                attempt += 1
                if !interface.powerOn() {
                    _ = self.ensureWifiPowerOn(interface: interface, interfaceName: ifName, gen: gen)
                    guard self.isCurrent(gen) else { return }
                }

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
                self.sleepCancellable(delaySeconds, gen: gen)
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
        case wifiPowerOnFailed
        case ssidNotFound(String)

        public var errorDescription: String? {
            switch self {
            case .noWifiInterface:
                return "No Wi-Fi interface available"
            case .wifiPowerOnFailed:
                return "Could not turn on Mac Wi-Fi"
            case .ssidNotFound(let ssid):
                return "Could not find hotspot '\(ssid)' within timeout"
            }
        }
    }
}
