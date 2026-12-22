package dev.continuitybridge.core

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets

/**
 * Binary TLV codec: [tag:1B][length:2B BE][value:lenB].
 */
object TlvCodec {

    class Encoder {
        private val out = ByteArrayOutputStream()

        fun putBytes(tag: Byte, value: ByteArray): Encoder = apply {
            require(value.size <= 0xFFFF) { "TLV value exceeds 65535 bytes for tag $tag" }
            out.write(tag.toInt() and 0xFF)
            out.write((value.size ushr 8) and 0xFF)
            out.write(value.size and 0xFF)
            out.write(value)
        }

        fun putString(tag: Byte, value: String): Encoder =
            putBytes(tag, value.toByteArray(StandardCharsets.UTF_8))

        fun putByte(tag: Byte, value: Byte): Encoder =
            putBytes(tag, byteArrayOf(value))

        fun putBoolean(tag: Byte, value: Boolean): Encoder =
            putByte(tag, if (value) 1 else 0)

        fun putUInt16(tag: Byte, value: Int): Encoder =
            putBytes(tag, ByteBuffer.allocate(2).putShort((value and 0xFFFF).toShort()).array())

        fun putUInt64(tag: Byte, value: Long): Encoder =
            putBytes(tag, ByteBuffer.allocate(8).putLong(value).array())

        fun build(): ByteArray = out.toByteArray()
    }

    fun encoder(): Encoder = Encoder()

    fun decode(bytes: ByteArray): Map<Byte, ByteArray> {
        val result = LinkedHashMap<Byte, ByteArray>()
        var offset = 0
        while (offset < bytes.size) {
            if (offset + 3 > bytes.size) {
                throw IllegalArgumentException("Truncated TLV header at offset $offset")
            }
            val tag = bytes[offset]
            val length = ((bytes[offset + 1].toInt() and 0xFF) shl 8) or
                (bytes[offset + 2].toInt() and 0xFF)
            offset += 3
            if (offset + length > bytes.size) {
                throw IllegalArgumentException("Truncated TLV value for tag $tag: need $length, have ${bytes.size - offset}")
            }
            result[tag] = bytes.copyOfRange(offset, offset + length)
            offset += length
        }
        return result
    }

    fun Map<Byte, ByteArray>.getString(tag: Byte): String? =
        this[tag]?.toString(StandardCharsets.UTF_8)

    fun Map<Byte, ByteArray>.getByte(tag: Byte): Byte? =
        this[tag]?.takeIf { it.isNotEmpty() }?.get(0)

    fun Map<Byte, ByteArray>.getBoolean(tag: Byte): Boolean? =
        getByte(tag)?.let { it.toInt() != 0 }

    fun Map<Byte, ByteArray>.getUInt16(tag: Byte): Int? =
        this[tag]?.takeIf { it.size == 2 }?.let {
            ((it[0].toInt() and 0xFF) shl 8) or (it[1].toInt() and 0xFF)
        }

    fun Map<Byte, ByteArray>.getUInt64(tag: Byte): Long? =
        this[tag]?.takeIf { it.size == 8 }?.let { ByteBuffer.wrap(it).long }
}
