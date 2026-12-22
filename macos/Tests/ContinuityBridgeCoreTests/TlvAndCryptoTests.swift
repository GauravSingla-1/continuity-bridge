import ContinuityBridgeCore
import Foundation
import Testing

struct TlvAndCryptoTests {
    @Test
    func tlvRoundTrip() throws {
        var enc = TlvCodec.Encoder()
        enc.putByte(.hotspotState, ProtocolConstants.HotspotStateCode.active.rawValue)
        enc.putBool(.appleIeOk, true)
        enc.putString(.ssid, "Pixel 9")
        enc.putUInt16(.lanPort, 51234)
        enc.putUInt64(.timeoutMs, 180_000)
        let decoded = try TlvCodec.decode(enc.build())

        #expect(TlvCodec.byte(decoded, .hotspotState) == 2)
        #expect(TlvCodec.bool(decoded, .appleIeOk) == true)
        #expect(TlvCodec.string(decoded, .ssid) == "Pixel 9")
        #expect(TlvCodec.uint16(decoded, .lanPort) == 51234)
        #expect(TlvCodec.uint64(decoded, .timeoutMs) == 180_000)
    }

    @Test
    func aesGcmAndDedupeCache() throws {
        let key = Data((0..<32).map { UInt8($0) })
        let aad = Data("one-time-token".utf8)
        let plain = Data("hello mac".utf8)

        let encrypted = try CryptoBox.encryptAesGcm(key: key, plaintext: plain, aad: aad)
        let decrypted = try CryptoBox.decryptAesGcm(key: key, packet: encrypted, aad: aad)
        #expect(decrypted == plain)

        var now = Date(timeIntervalSince1970: 1000)
        let cache = DedupeCache(ttl: 5.0, clock: { now })
        let hash = CryptoBox.toHex(CryptoBox.sha256(plain))
        #expect(!cache.shouldIgnore(hashHex: hash, sourceDeviceId: "android", localDeviceId: "mac"))
        #expect(cache.shouldIgnore(hashHex: hash, sourceDeviceId: "mac", localDeviceId: "mac"))
        cache.record(hashHex: hash)
        #expect(cache.isRecentlySeen(hashHex: hash))
        now = now.addingTimeInterval(5.1)
        #expect(!cache.isRecentlySeen(hashHex: hash))
    }

    @Test
    func lanKeyTlvAnd200CycleCryptoStress() throws {
        for i in 0..<200 {
            let key = Data((0..<32).map { UInt8(($0 &+ i) & 0xFF) })
            let payload = Data("ContinuityStress_\(i)_🚀_日本語_\(String(repeating: "x", count: i % 64))".utf8)
            let token = "tok_\(i)_\(UUID().uuidString)"
            let cipher = try CryptoBox.encryptAesGcm(key: key, plaintext: payload, aad: Data(token.utf8))
            let plain = try CryptoBox.decryptAesGcm(key: key, packet: cipher, aad: Data(token.utf8))
            #expect(plain == payload)

            var enc = TlvCodec.Encoder()
            enc.putString(.lanIp, "10.119.192.231,192.168.1.20")
            enc.putUInt16(.lanPort, UInt16(40000 + i))
            enc.putString(.oneTimeToken, token)
            enc.putBytes(.lanKey, key)
            enc.putBytes(.sha256, CryptoBox.sha256(payload))
            let decoded = try TlvCodec.decode(enc.build())
            #expect(decoded[ProtocolConstants.TlvTag.lanKey.rawValue] == key)
            #expect(TlvCodec.string(decoded, .lanIp) == "10.119.192.231,192.168.1.20")
            #expect(TlvCodec.uint16(decoded, .lanPort) == UInt16(40000 + i))
        }
    }
}
