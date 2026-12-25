import AppKit
import ContinuityBridgeCore
import Foundation

/// Adaptive `NSPasteboard.general` monitor (500ms while awake, paused on display sleep).
public final class PasteboardMonitor: @unchecked Sendable {
    private let pasteboard = NSPasteboard.general
    private let dedupeCache: DedupeCache
    private let localDeviceId: String
    private let onOutgoingClip: @Sendable (ProtocolConstants.MsgType, Data, String) -> Void

    private var lastChangeCount: Int
    private var timer: Timer?
    private var sleepObserver: NSObjectProtocol?
    private var wakeObserver: NSObjectProtocol?
    private var activityToken: NSObjectProtocol?
    private var isPaused = false

    public init(
        localDeviceId: String,
        dedupeCache: DedupeCache = DedupeCache(),
        onOutgoingClip: @escaping @Sendable (ProtocolConstants.MsgType, Data, String) -> Void
    ) {
        self.localDeviceId = localDeviceId
        self.dedupeCache = dedupeCache
        self.onOutgoingClip = onOutgoingClip
        self.lastChangeCount = pasteboard.changeCount
    }

    public func start() {
        registerPowerNotifications()
        beginAwakeActivity()
        startTimer()
    }

    public func stop() {
        timer?.invalidate()
        timer = nil
        endAwakeActivity()
        if let s = sleepObserver { NSWorkspace.shared.notificationCenter.removeObserver(s) }
        if let w = wakeObserver { NSWorkspace.shared.notificationCenter.removeObserver(w) }
    }

    public func setPaused(_ paused: Bool) {
        isPaused = paused
        if paused {
            timer?.invalidate()
            timer = nil
            endAwakeActivity()
        } else {
            lastChangeCount = pasteboard.changeCount
            beginAwakeActivity()
            startTimer()
        }
    }

    @discardableResult
    public func applyRemoteText(_ text: String, sourceId: String?, sha256: Data?) -> Bool {
        guard !text.isEmpty else { return false }
        let actualHash = CryptoBox.sha256(text: text)
        let actualHex = CryptoBox.toHex(actualHash)
        guard !dedupeCache.shouldIgnore(hashHex: actualHex, sourceDeviceId: sourceId, localDeviceId: localDeviceId) else {
            return false
        }
        if let sha256, !sha256.isEmpty {
            let remoteHex = CryptoBox.toHex(sha256)
            if remoteHex != actualHex,
               dedupeCache.shouldIgnore(hashHex: remoteHex, sourceDeviceId: sourceId, localDeviceId: localDeviceId) {
                return false
            }
            dedupeCache.record(hashHex: remoteHex)
        }
        dedupeCache.record(hashHex: actualHex)
        DispatchQueue.main.async { [weak self] in
            guard let self else { return }
            self.pasteboard.clearContents()
            self.pasteboard.setString(text, forType: .string)
            self.lastChangeCount = self.pasteboard.changeCount
        }
        return true
    }

    /// Writes `text` to the local Mac pasteboard while suppressing echo back to the paired phone.
    public func copyLocallyWithoutBounce(_ text: String) {
        let actualHex = CryptoBox.toHex(CryptoBox.sha256(text: text))
        dedupeCache.record(hashHex: actualHex)
        pasteboard.clearContents()
        pasteboard.setString(text, forType: .string)
        lastChangeCount = pasteboard.changeCount
    }

    private func beginAwakeActivity() {
        guard activityToken == nil else { return }
        // Prevent macOS App Nap from throttling LSUIElement menu-bar clipboard sync to 5-10s while display is awake,
        // while still allowing full idle system sleep.
        activityToken = ProcessInfo.processInfo.beginActivity(
            options: [.userInitiatedAllowingIdleSystemSleep],
            reason: "ContinuityBridge background clipboard and hotspot link"
        )
    }

    private func endAwakeActivity() {
        if let token = activityToken {
            ProcessInfo.processInfo.endActivity(token)
            activityToken = nil
        }
    }

    private func startTimer() {
        guard !isPaused, timer == nil else { return }
        let t = Timer(timeInterval: 0.12, repeats: true) { [weak self] _ in
            self?.checkPasteboard()
        }
        t.tolerance = 0.02
        RunLoop.main.add(t, forMode: .common)
        timer = t
    }

    private func checkPasteboard() {
        let current = pasteboard.changeCount
        guard current != lastChangeCount else { return }
        lastChangeCount = current
        guard let text = pasteboard.string(forType: .string), !text.isEmpty else { return }

        // Check UTF-8 byte budget BEFORE TLV encoding so >64KB clipboard items never trip TlvCodec's 0xFFFF precondition.
        guard text.utf8.count <= 3_400 else { return }

        let hash = CryptoBox.sha256(text: text)
        let hashHex = CryptoBox.toHex(hash)
        guard dedupeCache.recordIfAbsent(hashHex: hashHex) else { return }

        let trimmed = text.trimmingCharacters(in: .whitespacesAndNewlines)
        let isURL = (trimmed.hasPrefix("https://") || trimmed.hasPrefix("http://")) && !trimmed.contains("\n")
        let msgType: ProtocolConstants.MsgType = isURL ? .handoffURL : .clipboardText

        var encoder = TlvCodec.Encoder()
        encoder.putString(.sourceId, localDeviceId)
        encoder.putBytes(.sha256, hash)
        encoder.putString(.text, text)
        encoder.putUInt64(.timestampMs, UInt64(Date().timeIntervalSince1970 * 1000))
        let payload = encoder.build()
        guard payload.count <= ProtocolConstants.maxBLEPayloadBytes else { return }

        onOutgoingClip(msgType, payload, String(text.prefix(80)))
    }

    private func registerPowerNotifications() {
        let nc = NSWorkspace.shared.notificationCenter
        sleepObserver = nc.addObserver(forName: NSWorkspace.screensDidSleepNotification, object: nil, queue: .main) { [weak self] _ in
            self?.timer?.invalidate()
            self?.timer = nil
            self?.endAwakeActivity()
        }
        wakeObserver = nc.addObserver(forName: NSWorkspace.screensDidWakeNotification, object: nil, queue: .main) { [weak self] _ in
            self?.lastChangeCount = self?.pasteboard.changeCount ?? 0
            self?.beginAwakeActivity()
            self?.startTimer()
        }
    }
}
