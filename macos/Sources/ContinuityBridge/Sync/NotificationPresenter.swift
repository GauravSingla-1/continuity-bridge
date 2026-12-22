import Foundation
@preconcurrency import UserNotifications

/// Presents native macOS `UNUserNotificationCenter` banners for OTPs and file handoffs.
public final class NotificationPresenter: @unchecked Sendable {
    private var isBundledApp: Bool { Bundle.main.bundleIdentifier != nil }

    public init() {
        guard isBundledApp else { return }
        UNUserNotificationCenter.current().requestAuthorization(options: [.alert, .sound]) { _, _ in }
    }

    public func showOtpBanner(code: String, sender: String) {
        guard isBundledApp else { return }
        let content = UNMutableNotificationContent()
        content.title = "OTP \(code) copied — Cmd+V to paste"
        content.body = "From \(sender) via ContinuityBridge"
        content.sound = .default
        let req = UNNotificationRequest(identifier: "otp-\(code)-\(Date().timeIntervalSince1970)", content: content, trigger: nil)
        UNUserNotificationCenter.current().add(req)
    }

    public func showFileSavedBanner(fileName: String) {
        guard isBundledApp else { return }
        let content = UNMutableNotificationContent()
        content.title = "Received \(fileName)"
        content.body = "Saved to Downloads via ephemeral LAN link"
        content.sound = .default
        let req = UNNotificationRequest(identifier: "file-\(Date().timeIntervalSince1970)", content: content, trigger: nil)
        UNUserNotificationCenter.current().add(req)
    }
}
