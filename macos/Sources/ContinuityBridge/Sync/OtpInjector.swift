import AppKit
import ContinuityBridgeCore
import Foundation

/// Copies incoming 2FA OTP codes straight to the Mac pasteboard with dedupe protection
/// and triggers a native macOS banner notification.
public final class OtpInjector: @unchecked Sendable {
    private let pasteboardMonitor: PasteboardMonitor
    private let notifications: NotificationPresenter

    public init(pasteboardMonitor: PasteboardMonitor, notifications: NotificationPresenter) {
        self.pasteboardMonitor = pasteboardMonitor
        self.notifications = notifications
    }

    @discardableResult
    public func handleOtpEvent(code: String, sender: String, sourceId: String?, sha256: Data?) -> Bool {
        let applied = pasteboardMonitor.applyRemoteText(code, sourceId: sourceId, sha256: sha256)
        guard applied else { return false }
        notifications.showOtpBanner(code: code, sender: sender)
        return true
    }
}
