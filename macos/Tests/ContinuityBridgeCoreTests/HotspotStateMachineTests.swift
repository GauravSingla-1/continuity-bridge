import ContinuityBridgeCore
import XCTest

final class HotspotStateMachineTests: XCTestCase {
    func testWifiDisconnectDebouncesAndRequestsHotspotWhenNoKnownNetwork() {
        var sm = HotspotStateMachine(debounceInterval: 5.0)
        let start = Date()

        let a1 = sm.handle(.wifiLinkChanged(ssid: nil, now: start))
        XCTAssertEqual(a1, .startDebounce(seconds: 5.0))
        XCTAssertTrue(sm.isDebouncing)

        let a2 = sm.handle(.debounceTimerFired(knownNetworkFound: false))
        XCTAssertEqual(a2, .sendCommandHotspotOn)
        XCTAssertEqual(sm.state, .requestingHotspot)

        let a3 = sm.handle(.hotspotReady(ssid: "Pixel 9 Pro", passphrase: "secret"))
        XCTAssertEqual(a3, .associateToHotspot(ssid: "Pixel 9 Pro", passphrase: "secret"))

        let a4 = sm.handle(.associationSucceeded(ssid: "Pixel 9 Pro"))
        XCTAssertEqual(a4, .none)
        XCTAssertEqual(sm.state, .connectedToHotspot(ssid: "Pixel 9 Pro"))
    }

    func testRoamingCancelsDebounce() {
        var sm = HotspotStateMachine(debounceInterval: 5.0)
        _ = sm.handle(.wifiLinkChanged(ssid: nil, now: Date()))
        let action = sm.handle(.wifiLinkChanged(ssid: "Office-5G", now: Date()))
        XCTAssertEqual(action, .cancelDebounce)
        XCTAssertEqual(sm.state, .connectedToWifi(ssid: "Office-5G"))
    }

    func testKnownNetworkInScanSkipsHotspot() {
        var sm = HotspotStateMachine(debounceInterval: 5.0)
        _ = sm.handle(.wifiLinkChanged(ssid: nil, now: Date()))
        let action = sm.handle(.debounceTimerFired(knownNetworkFound: true))
        XCTAssertEqual(action, .none)
        XCTAssertEqual(sm.state, .idle)
    }

    func testManualToggleAndErrorState() {
        var sm = HotspotStateMachine()
        XCTAssertEqual(sm.handle(.manualToggleOn), .sendCommandHotspotOn)
        XCTAssertEqual(sm.handle(.hotspotError(message: "Shizuku down")), .none)
        XCTAssertEqual(sm.state, .failed(reason: "Shizuku down"))
        XCTAssertEqual(sm.handle(.manualToggleOff), .sendCommandHotspotOff)
        XCTAssertEqual(sm.state, .idle)
    }
}
