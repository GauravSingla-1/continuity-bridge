import ContinuityBridgeCore
import XCTest

final class TlvAndCryptoTests: XCTestCase {
    func testTlvRoundTrip() throws {
        var enc = TlvCodec.Encoder()
        enc.putByte(.hotspotState, ProtocolConstants.HotspotStateCode.active.rawValue)
        enc.putBool(.appleIeOk, true)
        enc.putString(.ssid, "Pixel 9")
        enc.putUInt16(.lanPort, 51234)
        enc.putUInt64(.timeoutMs, 180_000)
        let decoded = try TlvCodec.decode(enc.build())

        XCTAssertEqual(TlvCodec.byte(decoded, .hotspotState), 2)
        XCTAssertEqual(TlvCodec.bool(decoded, .appleIeOk), true)
        XCTAssertEqual(TlvCodec.string(decoded, .ssid), "Pixel 9")
        XCTAssertEqual(TlvCodec.uint16(decoded, .lanPort), 51234)
        XCTAssertEqual(TlvCodec.uint64(decoded, .timeoutMs), 180_000)
    }

    func testAesGcmAndDedupeCache() throws {
        let key = Data((0..<32).map { UInt8($0) })
        let aad = Data("one-time-token".utf8)
        let plain = Data("hello mac".utf8)

        let encrypted = try CryptoBox.encryptAesGcm(key: key, plaintext: plain, aad: aad)
        let decrypted = try CryptoBox.decryptAesGcm(key: key, packet: encrypted, aad: aad)
        XCTAssertEqual(decrypted, plain)

        var now = Date(timeIntervalSince1970: 1000)
        let cache = DedupeCache(ttl: 5.0, clock: { now })
        let hash = CryptoBox.toHex(CryptoBox.sha256(plain))
        XCTAssertFalse(cache.shouldIgnore(hashHex: hash, sourceDeviceId: "android", localDeviceId: "mac"))
        XCTAssertTrue(cache.shouldIgnore(hashHex: hash, sourceDeviceId: "mac", localDeviceId: "mac"))
        cache.record(hashHex: hash)
        XCTAssertTrue(cache.isRecentlySeen(hashHex: hash))
        now = now.addingTimeInterval(5.1)
        XCTAssertFalse(cache.isRecentlySeen(hashHex: hash))
    }
}
