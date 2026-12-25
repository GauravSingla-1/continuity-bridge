import Foundation

/// SHA-256 content-hash TTL cache preventing clipboard/OTP echo loops with bounded memory.
public final class DedupeCache: @unchecked Sendable {
    public static let defaultMaxEntries = 1024

    private let lock = NSLock()
    private let ttl: TimeInterval
    private let maxEntries: Int
    private let clock: () -> Date
    private var entries: [String: Date] = [:]

    public init(
        ttl: TimeInterval = ProtocolConstants.dedupeTTLSeconds,
        maxEntries: Int = DedupeCache.defaultMaxEntries,
        clock: @escaping () -> Date = { Date() }
    ) {
        self.ttl = ttl
        self.maxEntries = max(1, maxEntries)
        self.clock = clock
    }

    public func record(hashHex: String) {
        lock.withLock {
            let now = clock()
            pruneLocked(now: now)
            insertLocked(hashHex: hashHex, expiry: now.addingTimeInterval(ttl))
        }
    }

    /// Atomically records `hashHex` if it is not currently active in the cache.
    /// Returns `true` if newly recorded (caller should proceed), `false` if already seen (suppress duplicate).
    @discardableResult
    public func recordIfAbsent(hashHex: String) -> Bool {
        lock.withLock {
            let now = clock()
            pruneLocked(now: now)
            if let expiry = entries[hashHex], expiry > now {
                return false
            }
            insertLocked(hashHex: hashHex, expiry: now.addingTimeInterval(ttl))
            return true
        }
    }

    public func count() -> Int {
        lock.withLock {
            pruneLocked(now: clock())
            return entries.count
        }
    }

    public func shouldIgnore(hashHex: String, sourceDeviceId: String?, localDeviceId: String) -> Bool {
        if let src = sourceDeviceId, src == localDeviceId {
            return true
        }
        return isRecentlySeen(hashHex: hashHex)
    }

    public func isRecentlySeen(hashHex: String) -> Bool {
        lock.withLock {
            let now = clock()
            pruneLocked(now: now)
            guard let expiry = entries[hashHex] else { return false }
            return expiry > now
        }
    }

    public func clear() {
        lock.withLock { entries.removeAll() }
    }

    private func pruneLocked(now: Date) {
        entries = entries.filter { $0.value > now }
    }

    private func insertLocked(hashHex: String, expiry: Date) {
        if entries[hashHex] == nil && entries.count >= maxEntries {
            if let oldest = entries.min(by: { $0.value < $1.value })?.key {
                entries.removeValue(forKey: oldest)
            }
        }
        entries[hashHex] = expiry
    }
}
