import ContinuityBridgeCore
import Foundation
import Testing

struct HotspotStateMachineTests {
    @Test
    func wifiDisconnectDebouncesAndRequestsHotspotWhenNoKnownNetwork() {
        var sm = HotspotStateMachine(debounceInterval: 5.0)
        let start = Date()

        let a1 = sm.handle(.wifiLinkChanged(ssid: nil, now: start))
        #expect(a1 == .startDebounce(seconds: 5.0))
        #expect(sm.isDebouncing)

        let a2 = sm.handle(.debounceTimerFired(knownNetworkFound: false))
        #expect(a2 == .sendCommandHotspotOn)
        #expect(sm.state == .requestingHotspot)

        let a3 = sm.handle(.hotspotReady(ssid: "Pixel 9 Pro", passphrase: "secret"))
        #expect(a3 == .associateToHotspot(ssid: "Pixel 9 Pro", passphrase: "secret"))

        let a4 = sm.handle(.associationSucceeded(ssid: "Pixel 9 Pro"))
        #expect(a4 == .none)
        #expect(sm.state == .connectedToHotspot(ssid: "Pixel 9 Pro"))
    }

    @Test
    func roamingCancelsDebounce() {
        var sm = HotspotStateMachine(debounceInterval: 5.0)
        _ = sm.handle(.wifiLinkChanged(ssid: nil, now: Date()))
        let action = sm.handle(.wifiLinkChanged(ssid: "Office-5G", now: Date()))
        #expect(action == .cancelDebounce)
        #expect(sm.state == .connectedToWifi(ssid: "Office-5G"))
    }

    @Test
    func knownNetworkInScanSkipsHotspot() {
        var sm = HotspotStateMachine(debounceInterval: 5.0)
        _ = sm.handle(.wifiLinkChanged(ssid: nil, now: Date()))
        let action = sm.handle(.debounceTimerFired(knownNetworkFound: true))
        #expect(action == .none)
        #expect(sm.state == .idle)
    }

    @Test
    func manualToggleAndErrorState() {
        var sm = HotspotStateMachine()
        #expect(sm.handle(.manualToggleOn) == .sendCommandHotspotOn)
        #expect(sm.handle(.hotspotError(message: "Shizuku down")) == .none)
        #expect(sm.state == .failed(reason: "Shizuku down"))
        #expect(sm.handle(.manualToggleOff) == .sendCommandHotspotOff)
        #expect(sm.state == .idle)
    }

    @Test
    func manualOffSuppressesImmediateAutoHotspotReTriggerUntilWifiReturns() {
        var sm = HotspotStateMachine(debounceInterval: 5.0)
        _ = sm.handle(.manualToggleOn)
        _ = sm.handle(.hotspotReady(ssid: "Galaxy S25 Ultra 58CE", passphrase: "pass"))
        _ = sm.handle(.associationSucceeded(ssid: "Galaxy S25 Ultra 58CE"))

        // User explicitly clicks Hotspot OFF
        #expect(sm.handle(.manualToggleOff) == .sendCommandHotspotOff)
        #expect(sm.autoHotspotSuppressed == true)

        // Mac temporarily loses Wi-Fi while disassociating from SoftAP: MUST NOT bounce hotspot back ON!
        #expect(sm.handle(.wifiLinkChanged(ssid: nil, now: Date())) == .none)
        #expect(sm.state == .idle)

        // Once Mac joins Home Wi-Fi, auto-hotspot suppression clears cleanly
        #expect(sm.handle(.wifiLinkChanged(ssid: "Home-5G", now: Date())) == .none)
        #expect(sm.autoHotspotSuppressed == false)
        #expect(sm.handle(.wifiLinkChanged(ssid: nil, now: Date())) == .startDebounce(seconds: 5.0))
    }

    @Test
    func staleAssociationFailureAfterManualOffIsIgnored() {
        var sm = HotspotStateMachine()
        _ = sm.handle(.manualToggleOn)
        _ = sm.handle(.hotspotReady(ssid: "Galaxy S25 Ultra 58CE", passphrase: "pass"))
        #expect(sm.handle(.manualToggleOff) == .sendCommandHotspotOff)
        #expect(sm.state == .idle)

        // Delayed failure callback from a cancelled join must NOT overwrite .idle with .failed
        #expect(sm.handle(.associationFailed(reason: "timed out")) == .none)
        #expect(sm.state == .idle)
    }

    @Test
    func duplicateHotspotReadyWhileAlreadyConnectedIsNoOp() {
        var sm = HotspotStateMachine()
        _ = sm.handle(.manualToggleOn)
        #expect(sm.handle(.hotspotReady(ssid: "Galaxy S25 Ultra 58CE", passphrase: "p")) == .associateToHotspot(ssid: "Galaxy S25 Ultra 58CE", passphrase: "p"))
        _ = sm.handle(.associationSucceeded(ssid: "Galaxy S25 Ultra 58CE"))
        #expect(sm.handle(.hotspotReady(ssid: "Galaxy S25 Ultra 58CE", passphrase: "p")) == .none)
        #expect(sm.state == .connectedToHotspot(ssid: "Galaxy S25 Ultra 58CE"))
    }
}
