package dev.continuitybridge

import dev.continuitybridge.core.ProtocolConstants
import dev.continuitybridge.hotspot.HotspotController
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HotspotConfigTest {

    @Test
    fun appleVendorIeMatchesCanonicalSpec() {
        assertEquals(0xDD, ProtocolConstants.APPLE_VENDOR_IE_ID)
        assertEquals(0, ProtocolConstants.APPLE_VENDOR_IE_ID_EXT)
        val expected = byteArrayOf(
            0x00, 0x17, 0xF2.toByte(),
            0x06, 0x01, 0x01, 0x03, 0x01, 0x00, 0x00
        )
        assertArrayEquals(expected, HotspotController.buildCanonicalAppleVendorIeBytes())
        assertEquals(180_000L, ProtocolConstants.DEFAULT_HOTSPOT_TIMEOUT_MS)
    }

    @Test
    fun canonicalUuidsShareBasePrefix() {
        val uuids = listOf(
            ProtocolConstants.SERVICE_UUID,
            ProtocolConstants.CONTROL_CMD_UUID,
            ProtocolConstants.CONTROL_EVENT_UUID,
            ProtocolConstants.SYNC_TX_UUID,
            ProtocolConstants.SYNC_RX_UUID
        )
        assertEquals(5, uuids.toSet().size)
        uuids.forEach {
            assertTrue(it.toString().uppercase().startsWith("7A3F0001-9B4E-4C2A-8D11-5E6F7C8B9A0"))
        }
    }
}
