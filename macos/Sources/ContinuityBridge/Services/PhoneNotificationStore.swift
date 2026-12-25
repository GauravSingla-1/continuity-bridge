import Combine
import ContinuityBridgeCore
import Foundation

/// Main-actor observable store backing the macOS Continuity Notification Hub & Menu Bar unread badge.
/// Handles real-time mirrored posts, out-of-order removal tombstones, offline 2-way dismiss queueing,
/// reconnect snapshot reconciliation (both full Wi-Fi and partial BLE snapshots), deduplication,
/// filtering, and search without any SwiftUI `@State` macros.
@MainActor
public final class PhoneNotificationStore: ObservableObject {
    @Published public private(set) var notifications: [PhoneNotification] = []
    @Published public private(set) var unreadCount: Int = 0
    @Published public private(set) var pendingRemoteDismissIds: [String] = []
    @Published public var selectedFilter: NotificationFilter = .all
    @Published public var searchQuery: String = ""

    /// Legacy void callback invoked whenever the user dismisses a mirrored notification on Mac.
    public var onRequestRemoteDismiss: ((String) -> Void)?

    /// Preferred boolean callback returning `true` if `CMD_NOTIFICATION_DISMISS` was transmitted immediately
    /// over BLE/Wi-Fi, or `false` if offline (causing the store to queue the ID for automatic flush on reconnect).
    public var sendRemoteDismiss: ((String) -> Bool)?

    private struct DismissTombstone {
        let fingerprint: String?
        let minTimestampMs: Int64
        let recordedAt: Date
    }

    private struct PendingDismissEntry {
        let id: String
        let queuedAt: Date
    }

    private let maxCount: Int
    private let tombstoneTTL: TimeInterval
    private let pendingDismissTTL: TimeInterval
    private let clock: () -> Date
    private var readFingerprints: Set<String> = []
    private var dismissTombstones: [String: DismissTombstone] = [:]
    private var pendingDismissQueue: [String: PendingDismissEntry] = [:]

    public init(
        maxCount: Int = PhoneNotificationProcessor.defaultMaxItems,
        tombstoneTTL: TimeInterval = 15.0,
        pendingDismissTTL: TimeInterval = 600.0,
        clock: @escaping () -> Date = Date.init
    ) {
        self.maxCount = max(1, maxCount)
        self.tombstoneTTL = tombstoneTTL
        self.pendingDismissTTL = pendingDismissTTL
        self.clock = clock
    }

    public var filteredNotifications: [PhoneNotification] {
        PhoneNotificationProcessor.filter(notifications, by: selectedFilter, searchQuery: searchQuery)
    }

    public var messageCount: Int {
        notifications.reduce(0) { $0 + ($1.isMessage ? 1 : 0) }
    }

    public var otpCount: Int {
        notifications.reduce(0) { $0 + ($1.isOtp ? 1 : 0) }
    }

    /// Ingests a live `CMD_NOTIFICATION_POSTED` event from Android.
    /// Returns the upsert outcome so callers only trigger Notch Pill alerts on `.inserted` or `.updated`.
    @discardableResult
    public func ingestPosted(_ notification: PhoneNotification) -> PhoneNotificationProcessor.UpsertOutcome {
        pruneExpiredState()
        guard let clean = PhoneNotificationProcessor.sanitize(notification) else {
            return .rejected
        }

        // Suppress stale BLE/Wi-Fi re-delivery or out-of-order arrival after local dismiss or remote removal.
        if pendingDismissQueue[clean.id] != nil {
            if let tomb = dismissTombstones[clean.id], clean.timestampMs <= tomb.minTimestampMs {
                return .duplicate
            }
            if dismissTombstones[clean.id] == nil {
                return .duplicate
            }
        }
        if let tomb = dismissTombstones[clean.id] {
            let isSameContent = tomb.fingerprint != nil && tomb.fingerprint == clean.contentFingerprint
            let isOlderOrEqual = clean.timestampMs <= tomb.minTimestampMs
            if isSameContent || isOlderOrEqual {
                return .duplicate
            }
            // Genuine newer message on the same Android conversation key -> clear tombstone & pending dismiss.
            dismissTombstones.removeValue(forKey: clean.id)
            removePendingDismiss(id: clean.id)
        }

        let result = PhoneNotificationProcessor.upsert(clean, into: notifications, maxCount: maxCount)
        switch result.outcome {
        case .inserted(let item), .updated(let item):
            notifications = result.items
            readFingerprints.remove(item.contentFingerprint)
            recomputeUnreadCount()
            trimTrackingSets()
        case .duplicate, .rejected:
            break
        }
        return result.outcome
    }

    /// Ingests a `CMD_NOTIFICATION_REMOVED` event fired when a notification is dismissed on Android.
    /// Records a removal tombstone so delayed out-of-order `POSTED` frames cannot resurrect the item.
    public func ingestRemoved(id: String, removedTimestampMs: Int64? = nil) {
        let cleanId = PhoneNotificationProcessor.sanitizeString(id, maxLength: PhoneNotificationProcessor.maxIdLength)
        guard !cleanId.isEmpty else { return }
        let existing = notifications.first { $0.id == cleanId }
        let floorTs = max(existing?.timestampMs ?? 0, removedTimestampMs ?? Int64(clock().timeIntervalSince1970 * 1000))
        dismissTombstones[cleanId] = DismissTombstone(
            fingerprint: existing?.contentFingerprint,
            minTimestampMs: floorTs,
            recordedAt: clock()
        )
        removePendingDismiss(id: cleanId)

        let beforeCount = notifications.count
        notifications.removeAll { $0.id == cleanId }
        if notifications.count != beforeCount {
            recomputeUnreadCount()
        }
        trimTrackingSets()
    }

    /// Reconciles an incoming `CMD_NOTIFICATION_SNAPSHOT` upon connect/reconnect.
    /// - Parameter isPartial: Set `true` when the snapshot was truncated to BLE payload budget so existing
    ///   full Wi-Fi items are merged rather than wiped.
    public func ingestSnapshot(_ snapshot: [PhoneNotification], isPartial: Bool = false) {
        pruneExpiredState()
        let filteredIncoming = PhoneNotificationProcessor.reconcileSnapshot(snapshot, maxCount: maxCount)
            .filter { item in
                if pendingDismissQueue[item.id] != nil {
                    return false
                }
                guard let tomb = dismissTombstones[item.id] else { return true }
                let isSameContent = tomb.fingerprint != nil && tomb.fingerprint == item.contentFingerprint
                let isOlderOrEqual = item.timestampMs <= tomb.minTimestampMs
                if isSameContent || isOlderOrEqual {
                    return false
                }
                dismissTombstones.removeValue(forKey: item.id)
                return true
            }

        if isPartial && !notifications.isEmpty {
            var merged = notifications
            for item in filteredIncoming {
                let res = PhoneNotificationProcessor.upsert(item, into: merged, maxCount: maxCount)
                merged = res.items
            }
            notifications = merged
        } else {
            notifications = filteredIncoming
        }
        recomputeUnreadCount()
        trimTrackingSets()
    }

    public func markAllRead() {
        for item in notifications {
            readFingerprints.insert(item.contentFingerprint)
        }
        unreadCount = 0
        trimTrackingSets()
    }

    public func markRead(id: String) {
        guard let item = notifications.first(where: { $0.id == id }) else { return }
        readFingerprints.insert(item.contentFingerprint)
        recomputeUnreadCount()
    }

    /// Dismisses a notification immediately on Mac and requests remote dismissal on Android.
    /// If the phone is currently offline (`sendRemoteDismiss` returns `false`), queues the dismissal
    /// for automatic flush upon reconnect and suppresses snapshot resurrection until flushed.
    public func dismiss(id: String) {
        let cleanId = PhoneNotificationProcessor.sanitizeString(id, maxLength: PhoneNotificationProcessor.maxIdLength)
        guard !cleanId.isEmpty else { return }
        let now = clock()
        let existing = notifications.first { $0.id == cleanId }
        let floorTs = max(existing?.timestampMs ?? 0, Int64(now.timeIntervalSince1970 * 1000))
        dismissTombstones[cleanId] = DismissTombstone(
            fingerprint: existing?.contentFingerprint,
            minTimestampMs: floorTs,
            recordedAt: now
        )
        notifications.removeAll { $0.id == cleanId }
        recomputeUnreadCount()

        if let sender = sendRemoteDismiss {
            if !sender(cleanId) {
                enqueuePendingDismiss(id: cleanId, now: now)
            }
        } else {
            onRequestRemoteDismiss?(cleanId)
        }
        trimTrackingSets()
    }

    /// Explicitly queues a remote dismiss ID (for callers using `onRequestRemoteDismiss` when offline).
    public func enqueuePendingRemoteDismiss(_ id: String) {
        let cleanId = PhoneNotificationProcessor.sanitizeString(id, maxLength: PhoneNotificationProcessor.maxIdLength)
        guard !cleanId.isEmpty else { return }
        enqueuePendingDismiss(id: cleanId, now: clock())
    }

    /// Flushes all queued offline remote dismissals once BLE or Wi-Fi reconnects.
    /// Returns the IDs that were successfully dispatched.
    @discardableResult
    public func flushPendingRemoteDismisses() -> [String] {
        pruneExpiredState()
        guard !pendingDismissQueue.isEmpty else { return [] }
        let ordered = pendingDismissQueue.values.sorted { $0.queuedAt < $1.queuedAt }
        var flushed: [String] = []
        for entry in ordered {
            let sent: Bool
            if let sender = sendRemoteDismiss {
                sent = sender(entry.id)
            } else if let legacy = onRequestRemoteDismiss {
                legacy(entry.id)
                sent = true
            } else {
                sent = false
            }
            if sent {
                pendingDismissQueue.removeValue(forKey: entry.id)
                flushed.append(entry.id)
            }
        }
        syncPendingDismissIds()
        return flushed
    }

    /// Clears all mirrored notifications locally and optionally dismisses clearable ones on the phone.
    public func clearAll(dismissOnPhone: Bool = false) {
        let now = clock()
        let current = notifications
        for item in current {
            dismissTombstones[item.id] = DismissTombstone(
                fingerprint: item.contentFingerprint,
                minTimestampMs: max(item.timestampMs, Int64(now.timeIntervalSince1970 * 1000)),
                recordedAt: now
            )
        }
        notifications.removeAll()
        unreadCount = 0
        if dismissOnPhone {
            for item in current where item.canDismiss {
                if let sender = sendRemoteDismiss {
                    if !sender(item.id) {
                        enqueuePendingDismiss(id: item.id, now: now)
                    }
                } else {
                    onRequestRemoteDismiss?(item.id)
                }
            }
        }
        trimTrackingSets()
    }

    private func enqueuePendingDismiss(id: String, now: Date) {
        pendingDismissQueue[id] = PendingDismissEntry(id: id, queuedAt: now)
        if pendingDismissQueue.count > maxCount {
            if let oldest = pendingDismissQueue.min(by: { $0.value.queuedAt < $1.value.queuedAt })?.key {
                pendingDismissQueue.removeValue(forKey: oldest)
            }
        }
        syncPendingDismissIds()
    }

    private func removePendingDismiss(id: String) {
        if pendingDismissQueue.removeValue(forKey: id) != nil {
            syncPendingDismissIds()
        }
    }

    private func syncPendingDismissIds() {
        pendingRemoteDismissIds = pendingDismissQueue.values
            .sorted { $0.queuedAt < $1.queuedAt }
            .map(\.id)
    }

    private func recomputeUnreadCount() {
        unreadCount = notifications.reduce(0) { count, item in
            count + (readFingerprints.contains(item.contentFingerprint) ? 0 : 1)
        }
    }

    private func pruneExpiredState() {
        let now = clock()
        dismissTombstones = dismissTombstones.filter { now.timeIntervalSince($0.value.recordedAt) < tombstoneTTL }
        let beforePending = pendingDismissQueue.count
        pendingDismissQueue = pendingDismissQueue.filter { now.timeIntervalSince($0.value.queuedAt) < pendingDismissTTL }
        if pendingDismissQueue.count != beforePending {
            syncPendingDismissIds()
        }
    }

    private func trimTrackingSets() {
        let activeFingerprints = Set(notifications.map(\.contentFingerprint))
        if readFingerprints.count > maxCount * 2 {
            readFingerprints = readFingerprints.intersection(activeFingerprints)
        }
        if dismissTombstones.count > maxCount * 2 {
            pruneExpiredState()
            if dismissTombstones.count > maxCount * 2 {
                let newestKeys = dismissTombstones
                    .sorted { $0.value.recordedAt > $1.value.recordedAt }
                    .prefix(maxCount)
                    .map(\.key)
                let keep = Set(newestKeys)
                dismissTombstones = dismissTombstones.filter { keep.contains($0.key) }
            }
        }
    }
}
