package dev.continuitybridge.core

import java.util.concurrent.ConcurrentHashMap

/**
 * Thread-safe SHA-256 TTL deduplication cache to prevent clipboard / OTP echo loops.
 */
class DedupeCache(
    private val ttlMs: Long = ProtocolConstants.DEDUPE_TTL_MS,
    private val clockMs: () -> Long = { System.currentTimeMillis() }
) {
    private val entries = ConcurrentHashMap<String, Long>()

    fun record(hashHex: String) {
        val now = clockMs()
        pruneExpired(now)
        entries[hashHex] = now + ttlMs
    }

    fun recordBytes(hash: ByteArray) = record(CryptoBox.toHex(hash))

    fun shouldIgnore(hashHex: String, sourceDeviceId: String?, localDeviceId: String): Boolean {
        if (sourceDeviceId != null && sourceDeviceId == localDeviceId) {
            return true
        }
        val now = clockMs()
        pruneExpired(now)
        val expiry = entries[hashHex] ?: return false
        return expiry > now
    }

    fun isRecentlySeen(hashHex: String): Boolean {
        val now = clockMs()
        pruneExpired(now)
        val expiry = entries[hashHex] ?: return false
        return expiry > now
    }

    fun size(): Int {
        pruneExpired(clockMs())
        return entries.size
    }

    fun clear() = entries.clear()

    private fun pruneExpired(now: Long) {
        val it = entries.entries.iterator()
        while (it.hasNext()) {
            if (it.next().value <= now) {
                it.remove()
            }
        }
    }
}
