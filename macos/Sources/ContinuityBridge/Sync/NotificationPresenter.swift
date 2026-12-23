import Foundation
@preconcurrency import UserNotifications

/// Presents native macOS `UNUserNotificationCenter` banners for OTPs and file handoffs.
/// Requests Notification permission lazily on the first real banner instead of nagging on first launch.
public final class NotificationPresenter: @unchecked Sendable {
    private var isBundledApp: Bool { Bundle.main.bundleIdentifier != nil }

    public init() {}

    public func showOtpBanner(code: String, sender: String) {
        guard isBundledApp else { return }
        let content = UNMutableNotificationContent()
        content.title = "OTP \(code) copied"
        content.body = "From \(sender) · Press Cmd+V to paste"
        content.sound = .default
        let req = UNNotificationRequest(identifier: "otp-\(code)-\(Date().timeIntervalSince1970)", content: content, trigger: nil)
        deliver(req)
    }

    public func showFileSavedBanner(fileName: String) {
        guard isBundledApp else { return }
        let content = UNMutableNotificationContent()
        content.title = "Saved \(fileName)"
        content.body = "Ready in Downloads"
        content.sound = .default
        let req = UNNotificationRequest(identifier: "file-\(Date().timeIntervalSince1970)", content: content, trigger: nil)
        deliver(req)
    }

    public func showTestBanner() {
        guard isBundledApp else { return }
        let content = UNMutableNotificationContent()
        content.title = "ContinuityBridge is ready"
        content.body = "2FA codes and file transfers will appear here."
        content.sound = .default
        let req = UNNotificationRequest(identifier: "test-\(Date().timeIntervalSince1970)", content: content, trigger: nil)
        deliver(req)
    }

    private func deliver(_ request: UNNotificationRequest) {
        let center = UNUserNotificationCenter.current()
        center.getNotificationSettings { settings in
            switch settings.authorizationStatus {
            case .authorized, .provisional, .ephemeral:
                center.add(request)
            case .notDetermined:
                center.requestAuthorization(options: [.alert, .sound]) { granted, _ in
                    if granted {
                        center.add(request)
                    }
                }
            default:
                break
            }
        }
    }
}
