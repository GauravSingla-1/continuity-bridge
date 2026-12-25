package dev.continuitybridge.core

import java.util.concurrent.ConcurrentHashMap

/**
 * Thread-safe SHA-256 TTL deduplication cache with bounded memory to prevent clipboard / OTP echo loops.
 */
class DedupeCache(
    private val ttlMs: Long = ProtocolConstants.DEDUPE_TTL_MS,
    private val maxEntries: Int = DEFAULT_MAX_ENTRIES,
    private val clockMs: () -> Long = { System.currentTimeMillis() }
) {
    private val entries = ConcurrentHashMap<String, Long>()

    @Synchronized
    fun record(hashHex: String) {
        val now = clockMs()
        pruneExpired(now)
        insertEntry(hashHex, now + ttlMs)
    }

    fun recordBytes(hash: ByteArray) = record(CryptoBox.toHex(hash))

    /**
     * Atomically records [hashHex] if not already active within TTL.
     * Returns `true` if newly recorded (caller should proceed), `false` if duplicate/suppressed.
     */
    @Synchronized
    fun recordIfAbsent(hashHex: String): Boolean {
        val now = clockMs()
        pruneExpired(now)
        val existing = entries[hashHex]
        if (existing != null && existing > now) {
            return false
        }
        insertEntry(hashHex, now + ttlMs)
        return true
    }

    @Synchronized
    fun shouldIgnore(hashHex: String, sourceDeviceId: String?, localDeviceId: String): Boolean {
        if (sourceDeviceId != null && sourceDeviceId == localDeviceId) {
            return true
        }
        val now = clockMs()
        pruneExpired(now)
        val expiry = entries[hashHex] ?: return false
        return expiry > now
    }

    @Synchronized
    fun isRecentlySeen(hashHex: String): Boolean {
        val now = clockMs()
        pruneExpired(now)
        val expiry = entries[hashHex] ?: return false
        return expiry > now
    }

    @Synchronized
    fun size(): Int {
        pruneExpired(clockMs())
        return entries.size
    }

    @Synchronized
    fun clear() = entries.clear()

    private fun insertEntry(hashHex: String, expiry: Long) {
        val cap = maxEntries.coerceAtLeast(1)
        if (!entries.containsKey(hashHex) && entries.size >= cap) {
            val oldest = entries.entries.minByOrNull { it.value }?.key
            if (oldest != null) {
                entries.remove(oldest)
            }
        }
        entries[hashHex] = expiry
    }

    private fun pruneExpired(now: Long) {
        val it = entries.entries.iterator()
        while (it.hasNext()) {
            if (it.next().value <= now) {
                it.remove()
            }
        }
    }

    companion object {
        const val DEFAULT_MAX_ENTRIES = 1024
    }
}
