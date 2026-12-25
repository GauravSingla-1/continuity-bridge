import Foundation

/// Pure, testable state machine and copy formatter for the MacBook Notch Pill ("Continuity Island").
public struct NotchPillItem: Equatable, Sendable {
    public enum Kind: Equatable, Sendable {
        case clipboardFromPhone(preview: String, isUrl: Bool)
        case clipboardToPhone(preview: String, isUrl: Bool)
        case otpCopied(code: String, sender: String)
        case fileReceiving(fileName: String)
        case fileSaved(fileName: String, filePath: String)
        case hotspotWakingWifi
        case hotspotBeaming(ssid: String)
        case hotspotStopped
        case phoneNotification(appName: String, title: String, preview: String, isMessage: Bool, otpCode: String?)
    }

    public let kind: Kind
    public let title: String
    public let subtitle: String
    public let autoDismissSeconds: TimeInterval?
    public let priority: Int
    public let isOngoing: Bool

    public init(kind: Kind) {
        self.kind = kind
        switch kind {
        case .clipboardFromPhone(let raw, let isUrl):
            self.title = isUrl ? "Link from phone" : "Copied from phone"
            self.subtitle = NotchPillFormatter.sanitizePreview(raw, isUrl: isUrl)
            self.autoDismissSeconds = 3.0
            self.priority = 2
            self.isOngoing = false

        case .clipboardToPhone(let raw, let isUrl):
            self.title = isUrl ? "Sent link to phone" : "Sent to phone"
            self.subtitle = NotchPillFormatter.sanitizePreview(raw, isUrl: isUrl)
            self.autoDismissSeconds = 2.4
            self.priority = 1
            self.isOngoing = false

        case .otpCopied(let code, let sender):
            self.title = NotchPillFormatter.formatOtp(code)
            self.subtitle = "\(sender) · Cmd+V"
            self.autoDismissSeconds = 4.2
            self.priority = 4
            self.isOngoing = false

        case .fileReceiving(let fileName):
            self.title = NotchPillFormatter.sanitizeFileName(fileName)
            self.subtitle = "Beaming from phone…"
            self.autoDismissSeconds = nil
            self.priority = 5
            self.isOngoing = true

        case .fileSaved(let fileName, _):
            self.title = NotchPillFormatter.sanitizeFileName(fileName)
            self.subtitle = "Saved to Downloads"
            self.autoDismissSeconds = 3.6
            self.priority = 5
            self.isOngoing = false

        case .hotspotWakingWifi:
            self.title = "Waking Mac Wi-Fi"
            self.subtitle = "Starting Instant Hotspot…"
            self.autoDismissSeconds = nil
            self.priority = 3
            self.isOngoing = true

        case .hotspotBeaming(let ssid):
            self.title = "Beaming"
            self.subtitle = ssid.isEmpty ? "Instant Hotspot active" : ssid
            self.autoDismissSeconds = 2.8
            self.priority = 4
            self.isOngoing = false

        case .hotspotStopped:
            self.title = "Hotspot off"
            self.subtitle = "Power saved"
            self.autoDismissSeconds = 2.0
            self.priority = 2
            self.isOngoing = false

        case .phoneNotification(let appName, let rawTitle, let rawPreview, _, let otpCode):
            let cleanApp = NotchPillFormatter.sanitizePreview(appName, maxChars: 20)
            let trimmedTitle = rawTitle.trimmingCharacters(in: .whitespacesAndNewlines)
            self.title = NotchPillFormatter.sanitizePreview(trimmedTitle.isEmpty ? cleanApp : trimmedTitle, maxChars: 26)
            let trimmedPreview = rawPreview.trimmingCharacters(in: .whitespacesAndNewlines)
            self.subtitle = NotchPillFormatter.sanitizePreview(trimmedPreview.isEmpty ? cleanApp : trimmedPreview, maxChars: 34)
            self.autoDismissSeconds = (otpCode != nil && !(otpCode?.isEmpty ?? true)) ? 4.2 : 3.8
            self.priority = (otpCode != nil && !(otpCode?.isEmpty ?? true)) ? 4 : 3
            self.isOngoing = false
        }
    }

    public var revealFilePath: String? {
        if case .fileSaved(_, let path) = kind { return path }
        return nil
    }

    public var notificationAppName: String? {
        if case .phoneNotification(let appName, _, _, _, _) = kind {
            return NotchPillFormatter.sanitizePreview(appName, maxChars: 20)
        }
        return nil
    }

    public var notificationOtpCode: String? {
        if case .phoneNotification(_, _, _, _, let otp) = kind, let otp, !otp.isEmpty {
            return otp
        }
        return nil
    }
}

public enum NotchPillFormatter {
    public static func sanitizePreview(_ raw: String, isUrl: Bool = false, maxChars: Int = 34) -> String {
        let collapsed = raw
            .replacingOccurrences(of: "\r", with: " ")
            .replacingOccurrences(of: "\n", with: " ")
            .replacingOccurrences(of: "\t", with: " ")
            .split(whereSeparator: { $0.isWhitespace })
            .joined(separator: " ")

        var cleaned = collapsed
        if isUrl || cleaned.hasPrefix("https://") || cleaned.hasPrefix("http://") {
            if cleaned.hasPrefix("https://www.") {
                cleaned = String(cleaned.dropFirst("https://www.".count))
            } else if cleaned.hasPrefix("https://") {
                cleaned = String(cleaned.dropFirst("https://".count))
            } else if cleaned.hasPrefix("http://www.") {
                cleaned = String(cleaned.dropFirst("http://www.".count))
            } else if cleaned.hasPrefix("http://") {
                cleaned = String(cleaned.dropFirst("http://".count))
            }
        }

        guard !cleaned.isEmpty else { return "Clipboard synced" }
        guard cleaned.count > maxChars else { return cleaned }
        let cutoff = max(1, maxChars - 1)
        return String(cleaned.prefix(cutoff)).trimmingCharacters(in: .whitespaces) + "…"
    }

    public static func sanitizeFileName(_ raw: String, maxChars: Int = 26) -> String {
        let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else { return "File" }
        guard trimmed.count > maxChars else { return trimmed }
        let cutoff = max(1, maxChars - 1)
        return String(trimmed.prefix(cutoff)) + "…"
    }

    public static func formatOtp(_ raw: String) -> String {
        let digits = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        if digits.count == 6 && digits.allSatisfy(\.isNumber) {
            return "\(digits.prefix(3)) \(digits.suffix(3))"
        }
        return digits
    }
}

/// Manages Notch Pill visibility, priority coalescing, and hover pause/resume cleanly.
public struct NotchPillStateMachine: Equatable, Sendable {
    public enum Action: Equatable, Sendable {
        case none
        case show(NotchPillItem, dismissAfter: TimeInterval?)
        case scheduleDismiss(after: TimeInterval)
        case cancelDismiss
        case hide
    }

    public private(set) var currentItem: NotchPillItem?
    public private(set) var isHovered: Bool = false
    public private(set) var isSuppressed: Bool = false

    public init() {}

    @discardableResult
    public mutating func setSuppressed(_ suppressed: Bool) -> Action {
        isSuppressed = suppressed
        guard suppressed else { return .none }
        isHovered = false
        guard currentItem != nil else { return .none }
        currentItem = nil
        return .hide
    }

    @discardableResult
    public mutating func present(_ item: NotchPillItem) -> Action {
        // Suppress Notch Pill completely while the menu bar popover is open —
        // the popover itself displays live status, and stale pills must not queue.
        guard !isSuppressed else { return .none }
        // Never allow a lower-priority transient toast (e.g. clipboard ping) to clobber an active file transfer.
        if let active = currentItem, active.isOngoing, item.priority < active.priority {
            return .none
        }
        currentItem = item
        let delay = isHovered ? nil : item.autoDismissSeconds
        return .show(item, dismissAfter: delay)
    }

    @discardableResult
    public mutating func setHovered(_ hovered: Bool) -> Action {
        guard !isSuppressed, let item = currentItem else {
            isHovered = false
            return .none
        }
        isHovered = hovered
        if hovered {
            return .cancelDismiss
        }
        guard !item.isOngoing else { return .none }
        return .scheduleDismiss(after: 1.2)
    }

    @discardableResult
    public mutating func dismissTimerFired() -> Action {
        guard !isHovered, let item = currentItem, !item.isOngoing else { return .none }
        currentItem = nil
        return .hide
    }

    @discardableResult
    public mutating func dismissNow() -> Action {
        isHovered = false
        guard currentItem != nil else { return .none }
        currentItem = nil
        return .hide
    }
}

/// Active in-place navigation page inside the macOS Control Center-style menu bar popover.
public enum MenuBarPage: String, Equatable, Sendable {
    case home
    case settings
    case activity
}
