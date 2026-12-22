@preconcurrency import CoreWLAN
import Foundation

/// Scans for the target SoftAP SSID with exponential backoff (up to 15s) and associates via CoreWLAN.
public final class HotspotAutoConnector: @unchecked Sendable {
    private let queue = DispatchQueue(label: "dev.continuitybridge.hotspot.connector")
    private let client = CWWiFiClient.shared()

    public init() {}

    public func connect(
        ssid: String,
        passphrase: String,
        maxWaitSeconds: TimeInterval = 15.0,
        completion: @escaping @Sendable (Result<String, Error>) -> Void
    ) {
        queue.async { [weak self] in
            guard let self else { return }
            guard let interface = self.client.interface() else {
                completion(.failure(ConnectorError.noWifiInterface))
                return
            }

            let deadline = Date().addingTimeInterval(maxWaitSeconds)
            let ssidData = ssid.data(using: .utf8)
            var delaySeconds: TimeInterval = 0.75

            while Date() < deadline {
                if let networks = try? interface.scanForNetworks(withSSID: ssidData),
                   let target = networks.first {
                    do {
                        try interface.associate(to: target, password: passphrase)
                        completion(.success(ssid))
                        return
                    } catch {
                        // Retry within deadline while AP beacon stabilizes
                    }
                }
                Thread.sleep(forTimeInterval: delaySeconds)
                delaySeconds = min(delaySeconds * 1.6, 3.0)
            }
            completion(.failure(ConnectorError.ssidNotFound(ssid)))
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
