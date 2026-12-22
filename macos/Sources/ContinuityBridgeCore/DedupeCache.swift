import Foundation

/// SHA-256 content-hash TTL cache preventing clipboard/OTP echo loops.
public final class DedupeCache: @unchecked Sendable {
    private let lock = NSLock()
    private let ttl: TimeInterval
    private let clock: () -> Date
    private var entries: [String: Date] = [:]

    public init(
        ttl: TimeInterval = ProtocolConstants.dedupeTTLSeconds,
        clock: @escaping () -> Date = { Date() }
    ) {
        self.ttl = ttl
        self.clock = clock
    }

    public func record(hashHex: String) {
        lock.withLock {
            let now = clock()
            pruneLocked(now: now)
            entries[hashHex] = now.addingTimeInterval(ttl)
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
}
