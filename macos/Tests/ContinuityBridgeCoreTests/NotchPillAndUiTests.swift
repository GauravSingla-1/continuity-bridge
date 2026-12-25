import ContinuityBridgeCore
import Foundation
import Testing

/// UI/UX test suite covering Notch Pill formatting, priority coalescing, hover retention,
/// Wi-Fi wake transitions, and live MacBook battery TLV telemetry.
struct NotchPillAndUiTests {
    // UX Case 1: Multiline, tabbed, and long URL clipboard previews stay compact inside the MacBook notch.
    @Test
    func notchPillSanitizesMultilineAndLongClipboardPreviews() {
        let multiline = "   line one \n\t  line two    line three that exceeds the thirty four character notch budget   "
        let clean = NotchPillFormatter.sanitizePreview(multiline)
        #expect(!clean.contains("\n"))
        #expect(!clean.contains("\t"))
        #expect(clean.count <= 34)
        #expect(clean.hasSuffix("…"))

        let urlPreview = NotchPillFormatter.sanitizePreview("https://www.github.com/GauravSingla-1/continuity-bridge", isUrl: true)
        #expect(urlPreview.hasPrefix("github.com/"))
        #expect(urlPreview.count <= 34)

        let emptyPreview = NotchPillFormatter.sanitizePreview("   \n\t  ")
        #expect(emptyPreview == "Clipboard synced")
    }

    // UX Case 2: 6-digit 2FA OTP codes split cleanly into readable 3+3 tabular groups.
    @Test
    func notchPillFormatsSixDigitOtpIntoReadableGroups() {
        #expect(NotchPillFormatter.formatOtp("842916") == "842 916")
        #expect(NotchPillFormatter.formatOtp(" 123456 ") == "123 456")
        #expect(NotchPillFormatter.formatOtp("4821") == "4821")
        #expect(NotchPillFormatter.formatOtp("G-9910") == "G-9910")

        let item = NotchPillItem(kind: .otpCopied(code: "842916", sender: "Chase"))
        #expect(item.title == "842 916")
        #expect(item.subtitle == "Chase · Cmd+V")
        #expect(item.autoDismissSeconds != nil)
    }

    // UX Case 3: Ongoing file beam stays persistent (no premature timeout) then morphs to clickable Saved state.
    @Test
    func notchPillFileReceivingTransitionsCleanlyToFileSaved() {
        var sm = NotchPillStateMachine()
        let receiving = NotchPillItem(kind: .fileReceiving(fileName: "IMG_4821.heic"))
        let a1 = sm.present(receiving)
        #expect(a1 == .show(receiving, dismissAfter: nil))
        #expect(sm.currentItem?.isOngoing == true)

        // Timer firing during active transfer must NOT hide the pill
        #expect(sm.dismissTimerFired() == .none)
        #expect(sm.currentItem == receiving)

        let saved = NotchPillItem(kind: .fileSaved(fileName: "IMG_4821.heic", filePath: "/tmp/IMG_4821.heic"))
        let a2 = sm.present(saved)
        #expect(a2 == .show(saved, dismissAfter: 3.6))
        #expect(sm.currentItem?.revealFilePath == "/tmp/IMG_4821.heic")
    }

    // UX Case 4: Hovering the MacBook notch pill pauses auto-retraction so users can read copied text or click Show.
    @Test
    func notchPillHoverPausesDismissAndUnhoverResumes() {
        var sm = NotchPillStateMachine()
        let clip = NotchPillItem(kind: .clipboardFromPhone(preview: "hello from android", isUrl: false))
        _ = sm.present(clip)

        #expect(sm.setHovered(true) == .cancelDismiss)
        #expect(sm.dismissTimerFired() == .none)
        #expect(sm.currentItem == clip)

        #expect(sm.setHovered(false) == .scheduleDismiss(after: 1.2))
        #expect(sm.dismissTimerFired() == .hide)
        #expect(sm.currentItem == nil)
    }

    // UX Case 5: Low-priority clipboard ping never clobbers an active file transfer in the notch pill.
    @Test
    func notchPillActiveTransferIsNotClobberedByLowPriorityClipboard() {
        var sm = NotchPillStateMachine()
        let transfer = NotchPillItem(kind: .fileReceiving(fileName: "demo_video.mp4"))
        _ = sm.present(transfer)

        let clip = NotchPillItem(kind: .clipboardToPhone(preview: "small note", isUrl: false))
        #expect(sm.present(clip) == .none)
        #expect(sm.currentItem == transfer)
    }

    // UX Case 6: Hotspot Wi-Fi wake pill morphs smoothly to Beaming and dismisses cleanly on tap.
    @Test
    func notchPillHotspotWakingWifiMorphsToBeamingAndRetracts() {
        var sm = NotchPillStateMachine()
        let waking = NotchPillItem(kind: .hotspotWakingWifi)
        #expect(sm.present(waking) == .show(waking, dismissAfter: nil))
        #expect(sm.currentItem?.title == "Waking Mac Wi-Fi")

        let beaming = NotchPillItem(kind: .hotspotBeaming(ssid: "Android Hotspot"))
        #expect(sm.present(beaming) == .show(beaming, dismissAfter: 2.8))
        #expect(sm.currentItem?.subtitle == "Android Hotspot")

        #expect(sm.dismissNow() == .hide)
        #expect(sm.currentItem == nil)
    }

    // UX Case 7: MacBook battery status TLV round-trips cleanly so Android displays real MacBook battery.
    @Test
    func macBatteryStatusTlvRoundTripForAndroidDisplay() throws {
        var enc = TlvCodec.Encoder()
        enc.putString(.deviceName, "MacBook Air")
        enc.putByte(.batteryPct, 74)
        enc.putBool(.isCharging, true)

        let decoded = try TlvCodec.decode(enc.build())
        #expect(TlvCodec.string(decoded, .deviceName) == "MacBook Air")
        #expect(TlvCodec.byte(decoded, .batteryPct) == 74)
        #expect(TlvCodec.bool(decoded, .isCharging) == true)
        #expect(ProtocolConstants.MsgType.cmdPeerStatus.rawValue == 0x06)
    }
}
