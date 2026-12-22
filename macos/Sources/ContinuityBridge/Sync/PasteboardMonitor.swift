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
        startTimer()
    }

    public func stop() {
        timer?.invalidate()
        timer = nil
        if let s = sleepObserver { NSWorkspace.shared.notificationCenter.removeObserver(s) }
        if let w = wakeObserver { NSWorkspace.shared.notificationCenter.removeObserver(w) }
    }

    public func setPaused(_ paused: Bool) {
        isPaused = paused
        if paused {
            timer?.invalidate()
            timer = nil
        } else {
            lastChangeCount = pasteboard.changeCount
            startTimer()
        }
    }

    public func applyRemoteText(_ text: String, sourceId: String?, sha256: Data?) {
        let digest = sha256 ?? CryptoBox.sha256(text: text)
        let hashHex = CryptoBox.toHex(digest)
        guard !dedupeCache.shouldIgnore(hashHex: hashHex, sourceDeviceId: sourceId, localDeviceId: localDeviceId) else {
            return
        }
        dedupeCache.record(hashHex: hashHex)
        DispatchQueue.main.async { [weak self] in
            guard let self else { return }
            self.pasteboard.clearContents()
            self.pasteboard.setString(text, forType: .string)
            self.lastChangeCount = self.pasteboard.changeCount
        }
    }

    private func startTimer() {
        guard !isPaused, timer == nil else { return }
        timer = Timer.scheduledTimer(withTimeInterval: 0.5, repeats: true) { [weak self] _ in
            self?.checkPasteboard()
        }
    }

    private func checkPasteboard() {
        let current = pasteboard.changeCount
        guard current != lastChangeCount else { return }
        lastChangeCount = current
        guard let text = pasteboard.string(forType: .string), !text.isEmpty else { return }

        let hash = CryptoBox.sha256(text: text)
        let hashHex = CryptoBox.toHex(hash)
        guard !dedupeCache.isRecentlySeen(hashHex: hashHex) else { return }
        dedupeCache.record(hashHex: hashHex)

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
        }
        wakeObserver = nc.addObserver(forName: NSWorkspace.screensDidWakeNotification, object: nil, queue: .main) { [weak self] _ in
            self?.lastChangeCount = self?.pasteboard.changeCount ?? 0
            self?.startTimer()
        }
    }
}
