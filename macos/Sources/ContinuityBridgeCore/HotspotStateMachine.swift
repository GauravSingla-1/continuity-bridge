import Foundation

/// Pure state machine driving macOS Instant Hotspot auto-connect behavior.
///
/// Flow:
/// 1. Wi-Fi disconnects (`ssid == nil`) -> enter `debouncing` (5s).
/// 2. Debounce expires & no known preferred Wi-Fi network in scan -> `requestingHotspot` (`CMD_HOTSPOT_ON`).
/// 3. `EVT_HOTSPOT_READY` arrives with `{ssid, passphrase}` -> `joiningHotspot`.
/// 4. CoreWLAN associates -> `connectedToHotspot`.
public struct HotspotStateMachine: Sendable, Equatable {
    public enum State: Equatable, Sendable {
        case idle
        case connectedToWifi(ssid: String)
        case debouncing(startedAt: Date)
        case checkingKnownNetworks
        case requestingHotspot
        case joiningHotspot(ssid: String, passphrase: String)
        case connectedToHotspot(ssid: String)
        case failed(reason: String)
    }

    public enum Event: Equatable, Sendable {
        case wifiLinkChanged(ssid: String?, now: Date)
        case debounceTimerFired(knownNetworkFound: Bool)
        case manualToggleOn
        case manualToggleOff
        case hotspotReady(ssid: String, passphrase: String)
        case hotspotStopped
        case hotspotError(message: String)
        case associationSucceeded(ssid: String)
        case associationFailed(reason: String)
    }

    public enum Action: Equatable, Sendable {
        case none
        case startDebounce(seconds: TimeInterval)
        case cancelDebounce
        case scanKnownNetworks
        case sendCommandHotspotOn
        case sendCommandHotspotOff
        case associateToHotspot(ssid: String, passphrase: String)
    }

    public let debounceInterval: TimeInterval
    public private(set) var state: State
    public private(set) var autoHotspotSuppressed: Bool = false

    public init(debounceInterval: TimeInterval = 5.0, initialState: State = .idle) {
        self.debounceInterval = debounceInterval
        self.state = initialState
    }

    @discardableResult
    public mutating func handle(_ event: Event) -> Action {
        switch event {
        case .wifiLinkChanged(let ssid, let now):
            if let ssid = ssid, !ssid.isEmpty {
                switch state {
                case .joiningHotspot(let target, _) where target == ssid:
                    autoHotspotSuppressed = false
                    state = .connectedToHotspot(ssid: ssid)
                    return .none
                case .requestingHotspot, .joiningHotspot:
                    // Mac Wi-Fi may temporarily associate with a preferred network right after
                    // powering on while Instant Hotspot is actively starting or joining.
                    return .none
                case .connectedToHotspot(let current) where current == ssid:
                    return .none
                default:
                    let wasDebouncing = isDebouncing
                    autoHotspotSuppressed = false
                    state = .connectedToWifi(ssid: ssid)
                    return wasDebouncing ? .cancelDebounce : .none
                }
            } else {
                if autoHotspotSuppressed {
                    state = .idle
                    return .none
                }
                switch state {
                case .debouncing, .requestingHotspot, .joiningHotspot:
                    return .none
                default:
                    state = .debouncing(startedAt: now)
                    return .startDebounce(seconds: debounceInterval)
                }
            }

        case .debounceTimerFired(let knownNetworkFound):
            guard case .debouncing = state else { return .none }
            if knownNetworkFound || autoHotspotSuppressed {
                state = .idle
                return .none
            }
            state = .requestingHotspot
            return .sendCommandHotspotOn

        case .manualToggleOn:
            autoHotspotSuppressed = false
            state = .requestingHotspot
            return .sendCommandHotspotOn

        case .manualToggleOff:
            autoHotspotSuppressed = true
            state = .idle
            return .sendCommandHotspotOff

        case .hotspotReady(let ssid, let passphrase):
            if case .connectedToHotspot(let current) = state, current == ssid {
                return .none
            }
            state = .joiningHotspot(ssid: ssid, passphrase: passphrase)
            return .associateToHotspot(ssid: ssid, passphrase: passphrase)

        case .hotspotStopped:
            state = .idle
            return .none

        case .hotspotError(let message):
            state = .failed(reason: message)
            return .none

        case .associationSucceeded(let ssid):
            autoHotspotSuppressed = false
            state = .connectedToHotspot(ssid: ssid)
            return .none

        case .associationFailed(let reason):
            guard case .joiningHotspot = state else { return .none }
            state = .failed(reason: reason)
            return .none
        }
    }

    public var isDebouncing: Bool {
        if case .debouncing = state { return true }
        return false
    }
}
