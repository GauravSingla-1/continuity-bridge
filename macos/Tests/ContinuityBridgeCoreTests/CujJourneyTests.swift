import ContinuityBridgeCore
import Foundation
import Testing

/// End-to-end Critical User Journey (CUJ 1–6) verification across ContinuityBridgeCore:
/// validates complete multi-step user flows spanning BLE chunking, TLV framing, crypto,
/// echo suppression, Hotspot Wi-Fi wake, and MacBook Notch Pill state transitions.
struct CujJourneyTests {

    // CUJ 1: Offline Mac (Wi-Fi OFF) -> Manual Instant Hotspot -> Wi-Fi auto-join noise -> Connected -> Manual OFF
    @Test
    func cuj01_offlineMacWifiOffToInstantHotspotAndSafeTeardown() {
        var hs = HotspotStateMachine(debounceInterval: 5.0)
        var notch = NotchPillStateMachine()

        // 1. User slides Instant Hotspot ON while Mac Wi-Fi is OFF
        #expect(hs.handle(.manualToggleOn) == .sendCommandHotspotOn)
        #expect(notch.present(NotchPillItem(kind: .hotspotWakingWifi)) == .show(NotchPillItem(kind: .hotspotWakingWifi), dismissAfter: nil))

        // 2. Mac Wi-Fi powers on and transiently grabs Home-5G before phone SoftAP finishes booting
        #expect(hs.handle(.wifiLinkChanged(ssid: "Home-5G", now: Date())) == .none)
        #expect(hs.state == .requestingHotspot)

        // 3. Phone responds with EVT_HOTSPOT_READY over BLE -> Mac joins hotspot
        #expect(hs.handle(.hotspotReady(ssid: "Android Hotspot", passphrase: "pass")) == .associateToHotspot(ssid: "Android Hotspot", passphrase: "pass"))
        #expect(hs.handle(.associationSucceeded(ssid: "Android Hotspot")) == .none)
        #expect(hs.state == .connectedToHotspot(ssid: "Android Hotspot"))
        #expect(notch.present(NotchPillItem(kind: .hotspotBeaming(ssid: "Android Hotspot"))) == .show(NotchPillItem(kind: .hotspotBeaming(ssid: "Android Hotspot")), dismissAfter: 2.8))

        // 4. User slides OFF -> auto-hotspot suppressed during SoftAP disconnect until Home Wi-Fi returns
        #expect(hs.handle(.manualToggleOff) == .sendCommandHotspotOff)
        #expect(hs.handle(.wifiLinkChanged(ssid: nil, now: Date())) == .none)
        #expect(hs.state == .idle)
    }

    // CUJ 2: Two-way Universal Clipboard over BLE chunks + Echo-Loop Suppression + Notch Pill preview
    @Test
    func cuj02_twoWayClipboardOverBleWithEchoSuppressionAndNotchPreview() throws {
        let url = "https://www.github.com/GauravSingla-1/continuity-bridge"
        let rawBytes = Data(url.utf8)
        let hash = CryptoBox.sha256(rawBytes)
        let hashHex = CryptoBox.toHex(hash)

        var enc = TlvCodec.Encoder()
        enc.putString(.sourceId, "android-device-1")
        enc.putBytes(.sha256, hash)
        enc.putString(.text, url)
        let payload = enc.build()

        // Chunk at fallback BLE MTU 185 and reassemble on Mac
        let chunker = PacketChunker()
        let frames = try chunker.chunk(
            msgType: ProtocolConstants.MsgType.handoffURL.rawValue,
            payload: payload,
            negotiatedMTU: 185,
            msgId: 42
        )
        var reassembled: ReassembledMessage?
        for f in frames { reassembled = chunker.onFrameReceived(f) }
        let msg = try #require(reassembled)
        let tlvs = try TlvCodec.decode(msg.payload)
        let receivedText = try #require(TlvCodec.string(tlvs, .text))
        #expect(receivedText == url)

        // Record in dedupe cache before writing Mac pasteboard -> Mac local bounce-back is suppressed
        let now = Date(timeIntervalSince1970: 10_000)
        let cache = DedupeCache(ttl: 5.0, clock: { now })
        #expect(!cache.shouldIgnore(hashHex: hashHex, sourceDeviceId: "android-device-1", localDeviceId: "mac-1"))
        cache.record(hashHex: hashHex)
        #expect(cache.isRecentlySeen(hashHex: hashHex))

        // Notch Pill shows clean domain preview without https://www.
        var notch = NotchPillStateMachine()
        let item = NotchPillItem(kind: .clipboardFromPhone(preview: receivedText, isUrl: true))
        _ = notch.present(item)
        #expect(item.title == "Link from phone")
        #expect(item.subtitle.hasPrefix("github.com/"))
        #expect(item.subtitle.count <= 34)
    }

    // CUJ 3: 2FA OTP BLE Packet -> Mac Clipboard + Formatted Notch Pill ("842 916")
    @Test
    func cuj03_twoFactorOtpEndToEndFramingAndNotchDisplay() throws {
        var enc = TlvCodec.Encoder()
        enc.putString(.sourceId, "android-1")
        enc.putString(.otpCode, "842916")
        enc.putString(.otpSender, "HDFC Bank")
        let chunker = PacketChunker()
        let frames = try chunker.chunk(
            msgType: ProtocolConstants.MsgType.otpEvent.rawValue,
            payload: enc.build(),
            negotiatedMTU: 512,
            msgId: 7
        )
        let msg = try #require(chunker.onFrameReceived(frames[0]))
        let tlvs = try TlvCodec.decode(msg.payload)

        let code = try #require(TlvCodec.string(tlvs, .otpCode))
        let sender = try #require(TlvCodec.string(tlvs, .otpSender))
        let pill = NotchPillItem(kind: .otpCopied(code: code, sender: sender))
        #expect(pill.title == "842 916")
        #expect(pill.subtitle == "HDFC Bank · Cmd+V")
    }

    // CUJ 4: Encrypted Large File Beam -> AES-256-GCM Verify -> Notch Pill Morph (Immune to Clipboard Noise)
    @Test
    func cuj04_encryptedLargeFileDropAndNotchStateProtection() throws {
        let key = Data((0..<32).map { UInt8(($0 * 7 + 3) & 0xFF) })
        let token = "9f8e7d6c5b4a32109f8e7d6c5b4a3210"
        let photoBytes = Data((0..<24_576).map { UInt8($0 & 0xFF) })
        let sha = CryptoBox.sha256(photoBytes)

        let encrypted = try CryptoBox.encryptAesGcm(key: key, plaintext: photoBytes, aad: Data(token.utf8))
        let decrypted = try CryptoBox.decryptAesGcm(key: key, packet: encrypted, aad: Data(token.utf8))
        #expect(decrypted == photoBytes)
        #expect(CryptoBox.sha256(decrypted) == sha)

        var notch = NotchPillStateMachine()
        let beaming = NotchPillItem(kind: .fileReceiving(fileName: "IMG_9012.heic"))
        #expect(notch.present(beaming) == .show(beaming, dismissAfter: nil))
        // Concurrent clipboard event cannot clobber active file beam
        #expect(notch.present(NotchPillItem(kind: .clipboardFromPhone(preview: "noise", isUrl: false))) == .none)
        // Transfer completes -> morphs to Saved with Finder reveal path
        let saved = NotchPillItem(kind: .fileSaved(fileName: "IMG_9012.heic", filePath: "/Users/demo/Downloads/IMG_9012.heic"))
        #expect(notch.present(saved) == .show(saved, dismissAfter: 3.6))
        #expect(notch.currentItem?.revealFilePath == "/Users/demo/Downloads/IMG_9012.heic")
    }

    // CUJ 5: Out-of-Order Low-MTU (23B) Multi-Chunk BLE Delivery & Stalled Buffer Eviction
    @Test
    func cuj05_outOfOrderMinimumMtuBleReassemblyAndTimeoutEviction() throws {
        let bigNote = String(repeating: "ContinuityBridge-BLE-Test-", count: 45)
        let payload = Data(bigNote.utf8)
        let chunker = PacketChunker()
        let frames = try chunker.chunk(
            msgType: ProtocolConstants.MsgType.clipboardText.rawValue,
            payload: payload,
            negotiatedMTU: 23,
            msgId: 99
        )
        #expect(frames.count > 50)

        var out: ReassembledMessage?
        for f in frames.reversed() {
            if let done = chunker.onFrameReceived(f) { out = done }
        }
        #expect(out?.payload == payload)

        // Incomplete message expires after 5s timeout cleanly
        var t: Int64 = 1000
        let expiringChunker = PacketChunker(reassemblyTimeoutMs: 5_000, clockMs: { t })
        #expect(expiringChunker.onFrameReceived(frames[0]) == nil)
        #expect(expiringChunker.inFlightCount() == 1)
        t += 6_000
        #expect(expiringChunker.inFlightCount() == 0)
        #expect(expiringChunker.onFrameReceived(frames[1]) == nil)
    }

    // CUJ 6: Auto-Join Debounce Cancelled by Home Wi-Fi Roaming + Hover-to-Read Notch Pill
    @Test
    func cuj06_roamingDebounceCancellationAndNotchHoverRetention() {
        var hs = HotspotStateMachine(debounceInterval: 5.0)
        #expect(hs.handle(.wifiLinkChanged(ssid: nil, now: Date())) == .startDebounce(seconds: 5.0))
        // User walks into living room -> Home Wi-Fi reconnects within 2s -> cancel debounce, never wake phone hotspot
        #expect(hs.handle(.wifiLinkChanged(ssid: "Home-5G", now: Date())) == .cancelDebounce)
        #expect(hs.state == .connectedToWifi(ssid: "Home-5G"))

        // User hovers over copied text in Notch Pill -> reading never interrupted
        var notch = NotchPillStateMachine()
        let clip = NotchPillItem(kind: .clipboardFromPhone(preview: "long snippet copied on phone", isUrl: false))
        _ = notch.present(clip)
        #expect(notch.setHovered(true) == .cancelDismiss)
        #expect(notch.dismissTimerFired() == .none)
        #expect(notch.setHovered(false) == .scheduleDismiss(after: 1.2))
        #expect(notch.dismissTimerFired() == .hide)
    }
}
