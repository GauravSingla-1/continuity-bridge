package dev.continuitybridge.ble

import dev.continuitybridge.core.ProtocolConstants
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicInteger

/**
 * Decoded logical ContinuityBridge message assembled from one or more BLE frames.
 */
data class ReassembledMessage(
    val version: Byte,
    val msgType: Byte,
    val msgId: Int,
    val payload: ByteArray
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ReassembledMessage) return false
        return version == other.version &&
            msgType == other.msgType &&
            msgId == other.msgId &&
            payload.contentEquals(other.payload)
    }

    override fun hashCode(): Int {
        var result = version.toInt()
        result = 31 * result + msgType.toInt()
        result = 31 * result + msgId
        result = 31 * result + payload.contentHashCode()
        return result
    }
}

/**
 * MTU-safe 6-byte framing chunker & stateful reassembler.
 *
 * Frame layout:
 * `[version:1B][msg_type:1B][msg_id:2B BE][chunk_idx:1B][total_chunks:1B][payload...]`
 */
class PacketChunker(
    private val reassemblyTimeoutMs: Long = ProtocolConstants.REASSEMBLY_TIMEOUT_MS,
    private val maxInFlight: Int = MAX_IN_FLIGHT_MESSAGES,
    private val maxAssembledBytes: Int = ProtocolConstants.MAX_BLE_PAYLOAD_BYTES,
    private val clockMs: () -> Long = { System.currentTimeMillis() }
) {
    private val nextMsgId = AtomicInteger(0)

    private data class InFlightBuffer(
        val version: Byte,
        val msgType: Byte,
        val totalChunks: Int,
        val createdAtMs: Long,
        val chunks: MutableMap<Int, ByteArray> = HashMap(),
        var accumulatedBytes: Int = 0
    )

    private val inFlight = LinkedHashMap<Int, InFlightBuffer>()

    fun maxChunkPayloadSize(negotiatedMtu: Int): Int {
        val effectiveMtu = (negotiatedMtu - ProtocolConstants.ATT_OVERHEAD_BYTES)
            .coerceAtLeast(ProtocolConstants.FRAME_HEADER_SIZE + 1)
        return (effectiveMtu - ProtocolConstants.FRAME_HEADER_SIZE).coerceAtLeast(1)
    }

    /** Maximum single-message payload representable at the given negotiated ATT MTU. */
    fun maxPayloadSize(negotiatedMtu: Int): Int =
        minOf(ProtocolConstants.MAX_BLE_PAYLOAD_BYTES, maxChunkPayloadSize(negotiatedMtu) * ProtocolConstants.MAX_CHUNK_COUNT)

    fun shouldEscalateToLan(payloadSizeBytes: Int): Boolean =
        payloadSizeBytes > ProtocolConstants.MAX_BLE_PAYLOAD_BYTES

    fun allocateMessageId(): Int = nextMsgId.getAndIncrement() and 0xFFFF

    fun chunk(
        msgType: Byte,
        payload: ByteArray,
        negotiatedMtu: Int = ProtocolConstants.TARGET_MTU,
        msgId: Int = allocateMessageId(),
        enforceBleLimit: Boolean = true
    ): List<ByteArray> {
        if (enforceBleLimit && shouldEscalateToLan(payload.size)) {
            throw IllegalArgumentException(
                "Payload of ${payload.size} bytes exceeds BLE limit (${ProtocolConstants.MAX_BLE_PAYLOAD_BYTES}); escalate via LAN_HANDOFF_REQ"
            )
        }
        val maxChunkPayload = maxChunkPayloadSize(negotiatedMtu)
        val totalChunks = if (payload.isEmpty()) 1 else (payload.size + maxChunkPayload - 1) / maxChunkPayload
        require(totalChunks <= ProtocolConstants.MAX_CHUNK_COUNT) {
            "Message requires $totalChunks chunks, exceeding max ${ProtocolConstants.MAX_CHUNK_COUNT}"
        }

        val frames = ArrayList<ByteArray>(totalChunks)
        for (idx in 0 until totalChunks) {
            val start = idx * maxChunkPayload
            val end = minOf(start + maxChunkPayload, payload.size)
            val sliceLen = if (payload.isEmpty()) 0 else end - start
            val frame = ByteArray(ProtocolConstants.FRAME_HEADER_SIZE + sliceLen)
            frame[0] = ProtocolConstants.PROTOCOL_VERSION
            frame[1] = msgType
            frame[2] = ((msgId ushr 8) and 0xFF).toByte()
            frame[3] = (msgId and 0xFF).toByte()
            frame[4] = idx.toByte()
            frame[5] = totalChunks.toByte()
            if (sliceLen > 0) {
                System.arraycopy(payload, start, frame, ProtocolConstants.FRAME_HEADER_SIZE, sliceLen)
            }
            frames.add(frame)
        }
        return frames
    }

    @Synchronized
    fun onFrameReceived(frame: ByteArray): ReassembledMessage? {
        evictExpired(clockMs())
        if (frame.size < ProtocolConstants.FRAME_HEADER_SIZE) return null

        val version = frame[0]
        if (version != ProtocolConstants.PROTOCOL_VERSION) return null

        val msgType = frame[1]
        val msgId = ((frame[2].toInt() and 0xFF) shl 8) or (frame[3].toInt() and 0xFF)
        val chunkIdx = frame[4].toInt() and 0xFF
        val totalChunks = frame[5].toInt() and 0xFF
        if (totalChunks == 0 || chunkIdx >= totalChunks) return null

        val chunkPayload = frame.copyOfRange(ProtocolConstants.FRAME_HEADER_SIZE, frame.size)

        // Fast path for single-chunk messages
        if (totalChunks == 1) {
            if (chunkPayload.size > maxAssembledBytes) return null
            return ReassembledMessage(version, msgType, msgId, chunkPayload)
        }

        val now = clockMs()
        val existing = inFlight[msgId]
        val buffer = if (existing != null) {
            // Per protocol/ble_spec.md: reject conflicting totalChunks or msgType without clobbering active buffer.
            if (existing.totalChunks != totalChunks || existing.msgType != msgType) {
                return null
            }
            existing
        } else {
            if (inFlight.size >= maxInFlight.coerceAtLeast(1)) {
                evictOldest()
            }
            InFlightBuffer(version, msgType, totalChunks, now).also { inFlight[msgId] = it }
        }

        val previousLen = buffer.chunks[chunkIdx]?.size ?: 0
        val nextTotal = buffer.accumulatedBytes - previousLen + chunkPayload.size
        if (nextTotal > maxAssembledBytes) {
            return null
        }
        buffer.chunks[chunkIdx] = chunkPayload
        buffer.accumulatedBytes = nextTotal
        if (buffer.chunks.size < buffer.totalChunks) {
            return null
        }

        inFlight.remove(msgId)
        val assembled = ByteArrayOutputStream()
        for (i in 0 until buffer.totalChunks) {
            val part = buffer.chunks[i] ?: return null
            assembled.write(part)
        }
        return ReassembledMessage(buffer.version, buffer.msgType, msgId, assembled.toByteArray())
    }

    @Synchronized
    fun inFlightCount(): Int {
        evictExpired(clockMs())
        return inFlight.size
    }

    @Synchronized
    fun evictExpired(nowMs: Long = clockMs()): Int {
        var removed = 0
        val it = inFlight.entries.iterator()
        while (it.hasNext()) {
            val entry = it.next()
            if (nowMs - entry.value.createdAtMs >= reassemblyTimeoutMs) {
                it.remove()
                removed++
            }
        }
        return removed
    }

    @Synchronized
    fun clear() = inFlight.clear()

    private fun evictOldest() {
        val oldest = inFlight.entries.minByOrNull { it.value.createdAtMs }?.key ?: return
        inFlight.remove(oldest)
    }

    companion object {
        const val MAX_IN_FLIGHT_MESSAGES = 64
    }
}
