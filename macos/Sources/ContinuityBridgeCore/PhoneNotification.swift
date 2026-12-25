import Foundation

/// Filter tabs for the macOS Continuity Notification Hub.
public enum NotificationFilter: String, CaseIterable, Equatable, Hashable, Sendable {
    case all
    case messages
    case otp

    public var label: String {
        switch self {
        case .all: return "All"
        case .messages: return "Messages"
        case .otp: return "2FA"
        }
    }
}

/// Visual classification for mirrored phone notifications (Messages=Mint, OTP=Amber, General=Rose).
public enum PhoneNotificationKind: String, CaseIterable, Equatable, Hashable, Sendable {
    case message
    case otp
    case general
}

/// Wire-compatible mirrored Android phone notification model synchronized with Kotlin `PhoneNotification.kt`.
public struct PhoneNotification: Identifiable, Equatable, Hashable, Codable, Sendable {
    public let id: String
    public let packageName: String
    public let appName: String
    public let title: String
    public let text: String
    public let subText: String?
    public let category: String?
    public let timestampMs: Int64
    public let isMessage: Bool
    public let isOtp: Bool
    public let otpCode: String?
    public let canDismiss: Bool

    /// Convenience alias for `id` (Android `StatusBarNotification.key`).
    public var key: String { id }

    /// Derived visual/category classification.
    public var kind: PhoneNotificationKind {
        if isOtp { return .otp }
        if isMessage { return .message }
        return .general
    }

    /// Formatted 2FA code for display (e.g. "842916" -> "842 916").
    public var formattedOtpCode: String? {
        guard let code = otpCode, !code.isEmpty else { return nil }
        if code.count == 6, code.allSatisfy(\.isNumber) {
            let mid = code.index(code.startIndex, offsetBy: 3)
            return "\(code[..<mid]) \(code[mid...])"
        }
        return code
    }

    /// Best copyable string (OTP code first when present, otherwise message body or title).
    public var copyableText: String {
        if let otp = otpCode, !otp.isEmpty { return otp }
        if !text.isEmpty { return text }
        return title
    }

    /// Stable content fingerprint used to detect duplicate vs updated notifications with the same `id`.
    public var contentFingerprint: String {
        "\(id)|\(title)|\(text)|\(subText ?? "")|\(otpCode ?? "")|\(timestampMs)"
    }

    public init(
        id: String,
        packageName: String,
        appName: String,
        title: String,
        text: String,
        subText: String? = nil,
        category: String? = nil,
        timestampMs: Int64,
        isMessage: Bool = false,
        isOtp: Bool = false,
        otpCode: String? = nil,
        canDismiss: Bool = true
    ) {
        self.id = id
        self.packageName = packageName
        self.appName = appName
        self.title = title
        self.text = text
        self.subText = subText
        self.category = category
        self.timestampMs = timestampMs
        self.isMessage = isMessage
        self.isOtp = isOtp
        self.otpCode = otpCode
        self.canDismiss = canDismiss
    }

    private enum CodingKeys: String, CodingKey {
        case id
        case key
        case packageName
        case appName
        case title
        case text
        case subText
        case category
        case timestampMs
        case isMessage
        case isOtp
        case otpCode
        case canDismiss
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        let decodedId = try c.decodeIfPresent(String.self, forKey: .id)
            ?? c.decodeIfPresent(String.self, forKey: .key)
            ?? ""
        self.id = decodedId
        self.packageName = try c.decodeIfPresent(String.self, forKey: .packageName) ?? ""
        self.appName = try c.decodeIfPresent(String.self, forKey: .appName) ?? ""
        self.title = try c.decodeIfPresent(String.self, forKey: .title) ?? ""
        self.text = try c.decodeIfPresent(String.self, forKey: .text) ?? ""
        self.subText = try c.decodeIfPresent(String.self, forKey: .subText)
        self.category = try c.decodeIfPresent(String.self, forKey: .category)
        self.timestampMs = try c.decodeIfPresent(Int64.self, forKey: .timestampMs) ?? 0
        self.isMessage = try c.decodeIfPresent(Bool.self, forKey: .isMessage) ?? false
        self.isOtp = try c.decodeIfPresent(Bool.self, forKey: .isOtp) ?? false
        self.otpCode = try c.decodeIfPresent(String.self, forKey: .otpCode)
        self.canDismiss = try c.decodeIfPresent(Bool.self, forKey: .canDismiss) ?? true
    }

    public func encode(to encoder: Encoder) throws {
        var c = encoder.container(keyedBy: CodingKeys.self)
        try c.encode(id, forKey: .id)
        try c.encode(packageName, forKey: .packageName)
        try c.encode(appName, forKey: .appName)
        try c.encode(title, forKey: .title)
        try c.encode(text, forKey: .text)
        try c.encodeIfPresent(subText, forKey: .subText)
        try c.encodeIfPresent(category, forKey: .category)
        try c.encode(timestampMs, forKey: .timestampMs)
        try c.encode(isMessage, forKey: .isMessage)
        try c.encode(isOtp, forKey: .isOtp)
        try c.encodeIfPresent(otpCode, forKey: .otpCode)
        try c.encode(canDismiss, forKey: .canDismiss)
    }
}

/// Pure, deterministic notification sanitization, classification, filtering, deduplication, and ordering engine.
public enum PhoneNotificationProcessor {
    public static let defaultMaxItems = 200
    public static let maxIdLength = 256
    public static let maxPackageLength = 128
    public static let maxAppNameLength = 60
    public static let maxTitleLength = 140
    public static let maxTextLength = 480
    public static let maxSubTextLength = 120
    public static let maxCategoryLength = 48
    public static let maxOtpLength = 16

    // Android Notification bitmask constants mirrored for pure cross-platform unit testing
    public static let androidFlagOngoingEvent = 0x00000002
    public static let androidFlagNoClear = 0x00000020
    public static let androidFlagForegroundService = 0x00000040
    public static let androidFlagLocalOnly = 0x00000100
    public static let androidFlagGroupSummary = 0x00000200

    public static let blockedPackages: Set<String> = [
        "dev.continuitybridge",
        "dev.continuitybridge.debug",
        "android",
        "com.android.systemui"
    ]

    public static let noisyCategories: Set<String> = [
        "transport",
        "service",
        "progress",
        "sys",
        "status",
        "navigation",
        "stopwatch",
        "workout"
    ]

    public static let messagingPackages: Set<String> = [
        "com.whatsapp",
        "com.whatsapp.w4b",
        "com.google.android.apps.messaging",
        "com.samsung.android.messaging",
        "com.android.mms",
        "org.telegram.messenger",
        "org.telegram.messenger.web",
        "org.thunderdog.challegram",
        "org.thoughtcrime.securesms",
        "com.slack",
        "com.discord",
        "com.facebook.orca",
        "com.facebook.mlite",
        "com.microsoft.teams",
        "com.google.android.apps.dynamite",
        "jp.naver.line.android",
        "com.viber.voip",
        "com.tencent.mm",
        "com.snapchat.android"
    ]

    public enum UpsertOutcome: Equatable, Sendable {
        case inserted(PhoneNotification)
        case updated(PhoneNotification)
        case duplicate
        case rejected
    }

    public static func isBlockedPackage(_ packageName: String, ownPackageName: String = "dev.continuitybridge") -> Bool {
        let normalized = packageName.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        guard !normalized.isEmpty else { return true }
        let own = ownPackageName.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        if normalized == own || normalized.hasPrefix("dev.continuitybridge") {
            return true
        }
        return blockedPackages.contains(normalized)
    }

    public static func isMessageApp(packageName: String, category: String?) -> Bool {
        if let cat = category?.trimmingCharacters(in: .whitespacesAndNewlines).lowercased(), cat == "msg" {
            return true
        }
        return messagingPackages.contains(packageName.trimmingCharacters(in: .whitespacesAndNewlines).lowercased())
    }

    /// Pure Android-equivalent mirroring eligibility filter for deterministic cross-platform tests.
    public static func shouldMirror(
        packageName: String,
        ownPackageName: String = "dev.continuitybridge",
        flags: Int = 0,
        category: String? = nil,
        title: String?,
        text: String?,
        isOngoing: Bool = false,
        isGroupSummary: Bool = false,
        hasMediaSession: Bool = false,
        hasProgress: Bool = false,
        notificationSyncEnabled: Bool = true
    ) -> Bool {
        guard notificationSyncEnabled else { return false }
        guard !isBlockedPackage(packageName, ownPackageName: ownPackageName) else { return false }
        if isGroupSummary || (flags & androidFlagGroupSummary) != 0 { return false }
        if isOngoing || (flags & androidFlagOngoingEvent) != 0 { return false }
        if (flags & androidFlagNoClear) != 0 { return false }
        if (flags & androidFlagForegroundService) != 0 { return false }
        if (flags & androidFlagLocalOnly) != 0 { return false }
        if hasMediaSession || hasProgress { return false }
        if let cat = category?.trimmingCharacters(in: .whitespacesAndNewlines).lowercased(),
           noisyCategories.contains(cat) {
            return false
        }
        let cleanTitle = sanitizeString(title ?? "", maxLength: maxTitleLength)
        let cleanText = sanitizeString(text ?? "", maxLength: maxTextLength)
        return !cleanTitle.isEmpty || !cleanText.isEmpty
    }

    /// Sanitizes control characters, caps UTF-8 safe field lengths, normalizes classification,
    /// and returns `nil` for blocked packages, empty IDs, or blank notifications.
    public static func sanitize(_ raw: PhoneNotification, ownPackageName: String = "dev.continuitybridge") -> PhoneNotification? {
        let cleanId = sanitizeString(raw.id, maxLength: maxIdLength)
        guard !cleanId.isEmpty else { return nil }

        let cleanPkg = sanitizeString(raw.packageName, maxLength: maxPackageLength)
        guard !isBlockedPackage(cleanPkg, ownPackageName: ownPackageName) else { return nil }

        let cleanCategory = raw.category.map { sanitizeString($0, maxLength: maxCategoryLength) }
            .flatMap { $0.isEmpty ? nil : $0 }
        if let cat = cleanCategory?.lowercased(), noisyCategories.contains(cat) {
            return nil
        }

        let cleanTitle = sanitizeString(raw.title, maxLength: maxTitleLength)
        let cleanText = sanitizeString(raw.text, maxLength: maxTextLength)
        guard !cleanTitle.isEmpty || !cleanText.isEmpty else { return nil }

        let fallbackApp = cleanPkg.split(separator: ".").last.map(String.init)?.capitalized ?? "App"
        let cleanAppName = sanitizeString(raw.appName, maxLength: maxAppNameLength)
        let resolvedApp = cleanAppName.isEmpty ? fallbackApp : cleanAppName

        let cleanSubText = raw.subText.map { sanitizeString($0, maxLength: maxSubTextLength) }
            .flatMap { $0.isEmpty ? nil : $0 }

        let cleanOtp = raw.otpCode.map { sanitizeString($0, maxLength: maxOtpLength) }
            .flatMap { $0.isEmpty ? nil : $0 }
        let resolvedIsOtp = raw.isOtp || (cleanOtp != nil)
        let resolvedIsMessage = raw.isMessage || isMessageApp(packageName: cleanPkg, category: cleanCategory)

        return PhoneNotification(
            id: cleanId,
            packageName: cleanPkg,
            appName: resolvedApp,
            title: cleanTitle,
            text: cleanText,
            subText: cleanSubText,
            category: cleanCategory,
            timestampMs: max(0, raw.timestampMs),
            isMessage: resolvedIsMessage,
            isOtp: resolvedIsOtp,
            otpCode: cleanOtp,
            canDismiss: raw.canDismiss
        )
    }

    /// Upserts a notification by `id`, deduplicating identical replays and keeping the list sorted newest-first & capped.
    public static func upsert(
        _ incoming: PhoneNotification,
        into list: [PhoneNotification],
        maxCount: Int = defaultMaxItems
    ) -> (items: [PhoneNotification], outcome: UpsertOutcome) {
        guard let clean = sanitize(incoming) else {
            return (list, .rejected)
        }
        let limit = max(1, maxCount)
        var next = list
        if let idx = next.firstIndex(where: { $0.id == clean.id }) {
            let existing = next[idx]
            // Reject stale out-of-order updates (e.g. delayed BLE packet arriving after newer Wi-Fi update).
            if clean.timestampMs < existing.timestampMs {
                return (list, .duplicate)
            }
            if existing.contentFingerprint == clean.contentFingerprint && existing.canDismiss == clean.canDismiss {
                return (list, .duplicate)
            }
            next[idx] = clean
            next = sortAndCap(next, maxCount: limit)
            return (next, .updated(clean))
        }
        next.append(clean)
        next = sortAndCap(next, maxCount: limit)
        return (next, .inserted(clean))
    }

    /// Reconciles an incoming active snapshot from Android: sanitizes, excludes dismissed IDs,
    /// deduplicates by `id` (keeping newest `timestampMs`), sorts newest-first, and caps at `maxCount`.
    public static func reconcileSnapshot(
        _ snapshot: [PhoneNotification],
        excludedIds: Set<String> = [],
        maxCount: Int = defaultMaxItems
    ) -> [PhoneNotification] {
        var byId: [String: PhoneNotification] = [:]
        for item in snapshot {
            guard let clean = sanitize(item) else { continue }
            guard !excludedIds.contains(clean.id) else { continue }
            if let existing = byId[clean.id] {
                if clean.timestampMs >= existing.timestampMs {
                    byId[clean.id] = clean
                }
            } else {
                byId[clean.id] = clean
            }
        }
        return sortAndCap(Array(byId.values), maxCount: max(1, maxCount))
    }

    /// Filters notifications by tab (`All`, `Messages`, `2FA`) and optional case-insensitive search query.
    public static func filter(
        _ items: [PhoneNotification],
        by filter: NotificationFilter,
        searchQuery: String = ""
    ) -> [PhoneNotification] {
        let query = searchQuery.trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        return items.filter { item in
            switch filter {
            case .all:
                break
            case .messages:
                if !item.isMessage { return false }
            case .otp:
                if !item.isOtp { return false }
            }
            guard !query.isEmpty else { return true }
            if item.appName.lowercased().contains(query) { return true }
            if item.title.lowercased().contains(query) { return true }
            if item.text.lowercased().contains(query) { return true }
            if let sub = item.subText?.lowercased(), sub.contains(query) { return true }
            if let otp = item.otpCode?.lowercased(), otp.contains(query) { return true }
            return false
        }
    }

    public static func sortAndCap(_ items: [PhoneNotification], maxCount: Int = defaultMaxItems) -> [PhoneNotification] {
        let sorted = items.sorted { lhs, rhs in
            if lhs.timestampMs != rhs.timestampMs {
                return lhs.timestampMs > rhs.timestampMs
            }
            return lhs.id < rhs.id
        }
        let limit = max(1, maxCount)
        if sorted.count <= limit { return sorted }
        return Array(sorted.prefix(limit))
    }

    public static func sanitizeString(_ raw: String, maxLength: Int) -> String {
        guard !raw.isEmpty, maxLength > 0 else { return "" }
        var scalars = String.UnicodeScalarView()
        scalars.reserveCapacity(min(raw.unicodeScalars.count, maxLength))
        var prevWasSpace = false
        for scalar in raw.unicodeScalars {
            let v = scalar.value
            if v == 0x09 || v == 0x0A || v == 0x0D || v == 0x20 || v == 0x00A0 {
                if !prevWasSpace {
                    scalars.append(UnicodeScalar(0x20))
                    prevWasSpace = true
                }
            } else if v < 0x20 || v == 0x7F || (v >= 0x80 && v <= 0x9F) || isUnsafeBidiOrFormatScalar(v) {
                continue
            } else {
                scalars.append(scalar)
                prevWasSpace = false
            }
        }
        let trimmed = String(scalars).trimmingCharacters(in: .whitespaces)
        guard trimmed.count > maxLength else { return trimmed }
        let cut = trimmed.index(trimmed.startIndex, offsetBy: maxLength)
        return String(trimmed[..<cut]).trimmingCharacters(in: .whitespaces)
    }

    /// Truncates a string cleanly on UTF-8 / Character boundaries so encoded UTF-8 byte length <= `maxUtf8Bytes`.
    public static func truncateUtf8(_ text: String, maxUtf8Bytes: Int) -> String {
        guard maxUtf8Bytes > 0 else { return "" }
        if text.utf8.count <= maxUtf8Bytes { return text }
        var out = ""
        out.reserveCapacity(min(text.count, maxUtf8Bytes))
        var bytes = 0
        for ch in text {
            let chBytes = ch.utf8.count
            if bytes + chBytes > maxUtf8Bytes { break }
            out.append(ch)
            bytes += chBytes
        }
        return out.trimmingCharacters(in: .whitespaces)
    }

    private static func isUnsafeBidiOrFormatScalar(_ value: UInt32) -> Bool {
        // Strip BiDi overrides/embeddings/isolates, direction marks, and BOM to prevent UI text spoofing.
        return value == 0xFEFF
            || value == 0x061C
            || value == 0x200E
            || value == 0x200F
            || (value >= 0x202A && value <= 0x202E)
            || (value >= 0x2066 && value <= 0x2069)
    }
}

/// Wire JSON codec for `CMD_NOTIFICATION_POSTED`, `CMD_NOTIFICATION_REMOVED`,
/// `CMD_NOTIFICATION_DISMISS`, and `CMD_NOTIFICATION_SNAPSHOT`.
public enum PhoneNotificationCodec {
    /// Strictly below BLE MTU-23 limit (255 chunks × 14 bytes = 3,570 bytes).
    public static let bleSafePayloadMaxBytes = 3_400
    public static let bleSafeSnapshotMaxBytes = 3_400
    public static let wifiSnapshotMaxBytes = 48_000

    private struct KeyPayload: Codable {
        let id: String?
        let key: String?
    }

    /// Encodes a single mirrored notification as UTF-8 JSON strictly bounded by `maxBytes`
    /// (gracefully trimming `text` / `title` on valid Unicode boundaries for multi-byte emoji/CJK/Hindi payloads).
    public static func encodePosted(
        _ notification: PhoneNotification,
        maxBytes: Int = bleSafePayloadMaxBytes
    ) -> Data? {
        guard var clean = PhoneNotificationProcessor.sanitize(notification) else { return nil }
        let encoder = JSONEncoder()
        if let direct = try? encoder.encode(clean), direct.count <= maxBytes {
            return direct
        }
        // Shrink body text first, then subText/title if needed to guarantee BLE MTU-23 safety.
        let budgets = [max(256, maxBytes / 2), 600, 280, 120, 48]
        for textByteCap in budgets {
            clean = PhoneNotification(
                id: clean.id,
                packageName: clean.packageName,
                appName: PhoneNotificationProcessor.truncateUtf8(clean.appName, maxUtf8Bytes: 80),
                title: PhoneNotificationProcessor.truncateUtf8(clean.title, maxUtf8Bytes: 180),
                text: PhoneNotificationProcessor.truncateUtf8(clean.text, maxUtf8Bytes: textByteCap),
                subText: clean.subText.map { PhoneNotificationProcessor.truncateUtf8($0, maxUtf8Bytes: 120) },
                category: clean.category,
                timestampMs: clean.timestampMs,
                isMessage: clean.isMessage,
                isOtp: clean.isOtp,
                otpCode: clean.otpCode,
                canDismiss: clean.canDismiss
            )
            if let encoded = try? encoder.encode(clean), encoded.count <= maxBytes {
                return encoded
            }
        }
        return nil
    }

    public static func decodePosted(_ data: Data) -> PhoneNotification? {
        guard !data.isEmpty else { return nil }
        guard let decoded = try? JSONDecoder().decode(PhoneNotification.self, from: data) else {
            return nil
        }
        return PhoneNotificationProcessor.sanitize(decoded)
    }

    public static func encodeKey(_ id: String) -> Data {
        let clean = PhoneNotificationProcessor.sanitizeString(id, maxLength: PhoneNotificationProcessor.maxIdLength)
        let payload = KeyPayload(id: clean, key: nil)
        return (try? JSONEncoder().encode(payload)) ?? Data()
    }

    /// Defensively decodes JSON `{"id":"..."}`, `{"key":"..."}`, TLV `notificationId`, or raw UTF-8 key bytes.
    public static func decodeKey(_ data: Data) -> String? {
        guard !data.isEmpty else { return nil }
        if let decoded = try? JSONDecoder().decode(KeyPayload.self, from: data) {
            let candidate = decoded.id ?? decoded.key ?? ""
            let clean = PhoneNotificationProcessor.sanitizeString(candidate, maxLength: PhoneNotificationProcessor.maxIdLength)
            if !clean.isEmpty { return clean }
        }
        if let tlvs = try? TlvCodec.decode(data),
           let fromTlv = TlvCodec.string(tlvs, .notificationId) {
            let clean = PhoneNotificationProcessor.sanitizeString(fromTlv, maxLength: PhoneNotificationProcessor.maxIdLength)
            if !clean.isEmpty { return clean }
        }
        if let raw = String(data: data, encoding: .utf8) {
            let trimmed = raw.trimmingCharacters(in: .whitespacesAndNewlines)
            if !trimmed.isEmpty && !trimmed.hasPrefix("{") && !trimmed.hasPrefix("[") {
                return PhoneNotificationProcessor.sanitizeString(trimmed, maxLength: PhoneNotificationProcessor.maxIdLength)
            }
        }
        return nil
    }

    /// Packs newest valid notifications into a UTF-8 JSON array strictly bounded by `maxBytes`
    /// (shrinking multi-byte Unicode outliers via `encodePosted` so BLE snapshots never return empty when valid items exist).
    public static func encodeSnapshot(
        _ notifications: [PhoneNotification],
        maxBytes: Int = wifiSnapshotMaxBytes,
        maxItems: Int = 50
    ) -> Data {
        let cleanList = PhoneNotificationProcessor.reconcileSnapshot(notifications, maxCount: maxItems)
        guard maxBytes >= 2 else { return Data([0x5B, 0x5D]) }
        var packed = Data([0x5B]) // "["
        var count = 0
        for item in cleanList {
            let overhead = (count > 0 ? 1 : 0) + 1 // optional comma + closing "]"
            let remaining = maxBytes - packed.count - overhead
            if remaining < 64 {
                break
            }
            let perItemBudget = min(remaining, bleSafePayloadMaxBytes)
            guard let itemData = encodePosted(item, maxBytes: perItemBudget) else {
                continue
            }
            if packed.count + overhead + itemData.count > maxBytes {
                continue
            }
            if count > 0 {
                packed.append(0x2C) // ","
            }
            packed.append(itemData)
            count += 1
        }
        packed.append(0x5D) // "]"
        return packed
    }

    public static func decodeSnapshot(_ data: Data) -> [PhoneNotification] {
        guard !data.isEmpty else { return [] }
        guard let decoded = try? JSONDecoder().decode([PhoneNotification].self, from: data) else {
            return []
        }
        return PhoneNotificationProcessor.reconcileSnapshot(decoded)
    }
}
