@preconcurrency import CoreLocation
@preconcurrency import CoreWLAN
import Darwin
import Foundation
@preconcurrency import Network

/// Event-driven CoreWLAN + NWPathMonitor Wi-Fi monitor paired with `CLLocationManager`.
/// Tracks `localIPv4` and `channelNumber` in addition to `ssid` so subnet switches
/// (e.g., Home Wi-Fi <-> Galaxy Instant Hotspot) are detected immediately even if
/// macOS Location Services has not yet been granted for SSID visibility.
public final class WiFiMonitor: NSObject, CWEventDelegate, CLLocationManagerDelegate, @unchecked Sendable {
    public struct LinkSnapshot: Sendable {
        public let ssid: String?
        public let isPowerOn: Bool
        public let isAssociated: Bool
        public let locationAuthorized: Bool
        public let localIPv4: String?
        public let channelNumber: Int?
    }

    private let client = CWWiFiClient.shared()
    private let locationManager = CLLocationManager()
    private let pathMonitor = NWPathMonitor(requiredInterfaceType: .wifi)
    private let pathQueue = DispatchQueue(label: "dev.continuitybridge.wifi.path")
    private let onLinkChanged: @Sendable (LinkSnapshot) -> Void

    public init(onLinkChanged: @escaping @Sendable (LinkSnapshot) -> Void) {
        self.onLinkChanged = onLinkChanged
        super.init()
        locationManager.delegate = self
    }

    public func start() {
        client.delegate = self
        try? client.startMonitoringEvent(with: .linkDidChange)
        try? client.startMonitoringEvent(with: .powerDidChange)

        pathMonitor.pathUpdateHandler = { [weak self] _ in
            guard let self else { return }
            self.emitSnapshot(for: self.client.interface())
        }
        pathMonitor.start(queue: pathQueue)

        emitSnapshot(for: client.interface())
    }

    public func stop() {
        pathMonitor.cancel()
        try? client.stopMonitoringEvent(with: .linkDidChange)
        try? client.stopMonitoringEvent(with: .powerDidChange)
        client.delegate = nil
    }

    public var locationAuthorizationStatus: CLAuthorizationStatus {
        locationManager.authorizationStatus
    }

    public var isLocationAuthorized: Bool {
        let s = locationManager.authorizationStatus
        return s == .authorizedAlways || s == .authorized
    }

    public func requestLocationPermission() {
        DispatchQueue.main.async { [weak self] in
            guard let self else { return }
            self.locationManager.requestWhenInUseAuthorization()
            self.locationManager.startUpdatingLocation()
            DispatchQueue.main.asyncAfter(deadline: .now() + 0.4) { [weak self] in
                self?.locationManager.stopUpdatingLocation()
            }
        }
    }

    private func requestLocationPermissionIfNotDetermined() {
        if locationManager.authorizationStatus == .notDetermined {
            requestLocationPermission()
        }
    }

    public func currentSSID() -> String? {
        client.interface()?.ssid()
    }

    public func hasKnownPreferredNetworkInRange() -> Bool {
        guard isLocationAuthorized,
              let interface = client.interface(),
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
        emitSnapshot(for: client.interface(withName: interfaceName))
    }

    public func powerStateDidChangeForWiFiInterface(withName interfaceName: String) {
        emitSnapshot(for: client.interface(withName: interfaceName))
    }

    public func locationManagerDidChangeAuthorization(_ manager: CLLocationManager) {
        emitSnapshot(for: client.interface())
    }

    private func emitSnapshot(for interface: CWInterface?) {
        let ifName = interface?.interfaceName ?? "en0"
        let powerOn = interface?.powerOn() ?? false
        let ssid = powerOn ? interface?.ssid() : nil
        let channel = powerOn ? interface?.wlanChannel()?.channelNumber : nil
        let ipv4 = powerOn ? ipv4Address(forInterface: ifName) : nil
        let associated = powerOn && (
            (ssid != nil && !(ssid?.isEmpty ?? true))
            || channel != nil
            || (interface?.rssiValue() ?? 0) != 0
            || ipv4 != nil
        )
        onLinkChanged(
            LinkSnapshot(
                ssid: ssid,
                isPowerOn: powerOn,
                isAssociated: associated,
                locationAuthorized: isLocationAuthorized,
                localIPv4: ipv4,
                channelNumber: channel
            )
        )
    }

    private func ipv4Address(forInterface target: String) -> String? {
        var ifaddr: UnsafeMutablePointer<ifaddrs>?
        guard getifaddrs(&ifaddr) == 0, let first = ifaddr else { return nil }
        defer { freeifaddrs(ifaddr) }

        var ptr: UnsafeMutablePointer<ifaddrs>? = first
        while let current = ptr {
            if let namePtr = current.pointee.ifa_name,
               String(cString: namePtr) == target,
               let addr = current.pointee.ifa_addr,
               addr.pointee.sa_family == UInt8(AF_INET) {
                var hostBuf = [CChar](repeating: 0, count: Int(NI_MAXHOST))
                if getnameinfo(addr, socklen_t(addr.pointee.sa_len), &hostBuf, socklen_t(hostBuf.count), nil, 0, NI_NUMERICHOST) == 0 {
                    let ip = hostBuf.withUnsafeBufferPointer { buf -> String in
                        guard let base = buf.baseAddress else { return "" }
                        return String(cString: base)
                    }
                    if !ip.isEmpty && !ip.hasPrefix("169.254.") {
                        return ip
                    }
                }
            }
            ptr = current.pointee.ifa_next
        }
        return nil
    }
}
