package dev.continuitybridge

import dev.continuitybridge.ble.PacketChunker
import dev.continuitybridge.core.ProtocolConstants
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PacketChunkerTest {

    @Test
    fun singleChunkRoundTripEmptyAndSmallPayload() {
        val chunker = PacketChunker()
        val emptyFrames = chunker.chunk(ProtocolConstants.MsgType.CMD_REQUEST_STATUS, ByteArray(0), negotiatedMtu = 512)
        assertEquals(1, emptyFrames.size)
        val emptyMsg = chunker.onFrameReceived(emptyFrames[0])
        assertNotNull(emptyMsg)
        assertEquals(0, emptyMsg!!.payload.size)
        assertEquals(ProtocolConstants.MsgType.CMD_REQUEST_STATUS, emptyMsg.msgType)

        val text = "hello continuity bridge".toByteArray()
        val frames = chunker.chunk(ProtocolConstants.MsgType.CLIPBOARD_TEXT, text, negotiatedMtu = 185, msgId = 42)
        assertEquals(1, frames.size)
        val decoded = chunker.onFrameReceived(frames[0])
        assertNotNull(decoded)
        assertEquals(42, decoded!!.msgId)
        assertArrayEquals(text, decoded.payload)
    }

    @Test
    fun multiChunkOutOfOrderReassemblyAtFallbackAndMinMtu() {
        val chunker = PacketChunker()
        val payload = ByteArray(1024) { (it * 31).toByte() }

        for (mtu in listOf(ProtocolConstants.TARGET_MTU, ProtocolConstants.FALLBACK_MTU, 64)) {
            val frames = chunker.chunk(ProtocolConstants.MsgType.CLIPBOARD_TEXT, payload, negotiatedMtu = mtu, msgId = mtu)
            assertTrue("Expected multiple chunks for MTU=$mtu", frames.size > 1)
            val maxFrameLen = mtu - ProtocolConstants.ATT_OVERHEAD_BYTES
            frames.forEach { assertTrue("Frame exceeds ATT MTU", it.size <= maxFrameLen) }

            val shuffled = frames.reversed()
            var assembled = chunker.onFrameReceived(shuffled.first())
            for (i in 1 until shuffled.size - 1) {
                assertNull("Should not finish early", assembled)
                assembled = chunker.onFrameReceived(shuffled[i])
            }
            assembled = chunker.onFrameReceived(shuffled.last())
            assertNotNull(assembled)
            assertArrayEquals(payload, assembled!!.payload)
            assertEquals(0, chunker.inFlightCount())
        }
    }

    @Test
    fun reassemblyTimeoutEvictsIncompleteMessages() {
        var fakeNow = 10_000L
        val chunker = PacketChunker(reassemblyTimeoutMs = 5_000L, clockMs = { fakeNow })
        val payload = ByteArray(600) { it.toByte() }
        val frames = chunker.chunk(ProtocolConstants.MsgType.CLIPBOARD_TEXT, payload, negotiatedMtu = 185, msgId = 99)
        assertTrue(frames.size >= 3)

        assertNull(chunker.onFrameReceived(frames[0]))
        assertEquals(1, chunker.inFlightCount())

        // Advance past 5-second timeout
        fakeNow += 5_001L
        assertEquals(1, chunker.evictExpired())
        assertEquals(0, chunker.inFlightCount())
    }

    @Test
    fun rejectsMalformedVersionAndOutOfBoundsChunkIndex() {
        val chunker = PacketChunker()
        val badVersion = byteArrayOf(0x02, 0x20, 0x00, 0x01, 0x00, 0x01, 0x41)
        assertNull(chunker.onFrameReceived(badVersion))

        val badIndex = byteArrayOf(0x01, 0x20, 0x00, 0x01, 0x02, 0x02, 0x41)
        assertNull(chunker.onFrameReceived(badIndex))

        val zeroTotal = byteArrayOf(0x01, 0x20, 0x00, 0x01, 0x00, 0x00)
        assertNull(chunker.onFrameReceived(zeroTotal))

        val tooShort = byteArrayOf(0x01, 0x20, 0x00)
        assertNull(chunker.onFrameReceived(tooShort))
    }

    @Test(expected = IllegalArgumentException::class)
    fun enforcesFourKilobyteLanEscalationThreshold() {
        val chunker = PacketChunker()
        assertTrue(chunker.shouldEscalateToLan(ProtocolConstants.MAX_BLE_PAYLOAD_BYTES + 1))
        chunker.chunk(ProtocolConstants.MsgType.CLIPBOARD_TEXT, ByteArray(ProtocolConstants.MAX_BLE_PAYLOAD_BYTES + 1))
    }

    @Test
    fun maxPayloadExactly4096SucceedsOverBle() {
        val chunker = PacketChunker()
        val payload = ByteArray(ProtocolConstants.MAX_BLE_PAYLOAD_BYTES) { (it % 251).toByte() }
        val frames = chunker.chunk(ProtocolConstants.MsgType.CLIPBOARD_TEXT, payload, negotiatedMtu = 512, msgId = 7)
        assertEquals(9, frames.size)
        var result = frames.mapNotNull { chunker.onFrameReceived(it) }.singleOrNull()
        assertNotNull(result)
        assertArrayEquals(payload, result!!.payload)
    }
}
