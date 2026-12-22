package dev.continuitybridge

import dev.continuitybridge.core.CryptoBox
import dev.continuitybridge.core.DedupeCache
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DedupeCacheTest {

    @Test
    fun suppressesEchoFromSameDeviceAndRecentHash() {
        var now = 1_000L
        val cache = DedupeCache(ttlMs = 5_000L, clockMs = { now })
        val hash = CryptoBox.toHex(CryptoBox.sha256("copied text"))

        assertFalse(cache.shouldIgnore(hash, "mac-1", "android-1"))
        // Same source_device_id always ignored
        assertTrue(cache.shouldIgnore(hash, "android-1", "android-1"))

        // Record before writing clipboard
        cache.record(hash)
        assertTrue(cache.isRecentlySeen(hash))
        assertTrue(cache.shouldIgnore(hash, "mac-1", "android-1"))

        // Still active at 4.9s
        now += 4_900L
        assertTrue(cache.isRecentlySeen(hash))

        // Expired at 5.1s
        now += 200L
        assertFalse(cache.isRecentlySeen(hash))
        assertFalse(cache.shouldIgnore(hash, "mac-1", "android-1"))
        assertEquals(0, cache.size())
    }
}
