@preconcurrency import CoreWLAN
import Foundation

/// Event-driven CoreWLAN Wi-Fi monitor using `CWWiFiClient.shared().delegate` (`linkDidChangeForWiFiInterfaceWithName:`).
/// Zero polling loops.
public final class WiFiMonitor: NSObject, CWEventDelegate, @unchecked Sendable {
    private let client = CWWiFiClient.shared()
    private let onLinkChanged: @Sendable (_ ssid: String?) -> Void

    public init(onLinkChanged: @escaping @Sendable (_ ssid: String?) -> Void) {
        self.onLinkChanged = onLinkChanged
        super.init()
    }

    public func start() {
        client.delegate = self
        try? client.startMonitoringEvent(with: .linkDidChange)
        let current = client.interface()?.ssid()
        onLinkChanged(current)
    }

    public func stop() {
        try? client.stopMonitoringEvent(with: .linkDidChange)
        client.delegate = nil
    }

    public func currentSSID() -> String? {
        client.interface()?.ssid()
    }

    public func hasKnownPreferredNetworkInRange() -> Bool {
        guard let interface = client.interface(),
              let profiles = interface.configuration()?.networkProfiles else {
            return false
        }
        let knownSSIDs = Set(profiles.compactMap { ($0 as? CWNetworkProfile)?.ssid })
        guard !knownSSIDs.isEmpty,
              let scanResults = try? interface.scanForNetworks(withName: nil) else {
            return false
        }
        return scanResults.contains { network in
            guard let ssid = network.ssid else { return false }
            return knownSSIDs.contains(ssid)
        }
    }

    public func linkDidChangeForWiFiInterface(withName interfaceName: String) {
        let ssid = client.interface(withName: interfaceName)?.ssid()
        onLinkChanged(ssid)
    }
}
