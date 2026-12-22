package dev.continuitybridge

import dev.continuitybridge.core.CryptoBox
import dev.continuitybridge.core.ProtocolConstants
import dev.continuitybridge.core.TlvCodec
import dev.continuitybridge.core.TlvCodec.getBoolean
import dev.continuitybridge.core.TlvCodec.getByte
import dev.continuitybridge.core.TlvCodec.getString
import dev.continuitybridge.core.TlvCodec.getUInt16
import dev.continuitybridge.core.TlvCodec.getUInt64
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import javax.crypto.AEADBadTagException

class TlvCodecAndCryptoTest {

    @Test
    fun tlvRoundTripAllPrimitiveTypes() {
        val sha = CryptoBox.sha256("sample")
        val encoded = TlvCodec.encoder()
            .putByte(ProtocolConstants.TlvTag.HOTSPOT_STATE, ProtocolConstants.HotspotStateCode.ACTIVE)
            .putBoolean(ProtocolConstants.TlvTag.APPLE_IE_OK, true)
            .putString(ProtocolConstants.TlvTag.SSID, "Pixel 9 Pro")
            .putUInt16(ProtocolConstants.TlvTag.LAN_PORT, 54321)
            .putUInt64(ProtocolConstants.TlvTag.TIMEOUT_MS, 180_000L)
            .putBytes(ProtocolConstants.TlvTag.SHA256, sha)
            .build()

        val decoded = TlvCodec.decode(encoded)
        assertEquals(ProtocolConstants.HotspotStateCode.ACTIVE, decoded.getByte(ProtocolConstants.TlvTag.HOTSPOT_STATE))
        assertEquals(true, decoded.getBoolean(ProtocolConstants.TlvTag.APPLE_IE_OK))
        assertEquals("Pixel 9 Pro", decoded.getString(ProtocolConstants.TlvTag.SSID))
        assertEquals(54321, decoded.getUInt16(ProtocolConstants.TlvTag.LAN_PORT))
        assertEquals(180_000L, decoded.getUInt64(ProtocolConstants.TlvTag.TIMEOUT_MS))
        assertArrayEquals(sha, decoded[ProtocolConstants.TlvTag.SHA256])
    }

    @Test(expected = IllegalArgumentException::class)
    fun tlvRejectsTruncatedValue() {
        // tag=0x02, len=10, only 3 bytes available
        TlvCodec.decode(byteArrayOf(0x02, 0x00, 0x0A, 0x41, 0x42, 0x43))
    }

    @Test
    fun aesGcmEncryptDecryptRoundTrip() {
        val secret = CryptoBox.generateSecret()
        assertEquals(32, secret.size)
        val plaintext = "ContinuityBridge secret image payload".toByteArray()
        val aad = CryptoBox.generateTokenHex(16).toByteArray()

        val packet = CryptoBox.encryptAesGcm(secret, plaintext, aad)
        assertTrue(packet.size == 12 + plaintext.size + 16)
        val decrypted = CryptoBox.decryptAesGcm(secret, packet, aad)
        assertArrayEquals(plaintext, decrypted)
    }

    @Test(expected = AEADBadTagException::class)
    fun aesGcmDetectsTamperedCiphertext() {
        val secret = CryptoBox.generateSecret()
        val packet = CryptoBox.encryptAesGcm(secret, "hello".toByteArray(), "tok".toByteArray())
        packet[packet.lastIndex] = (packet[packet.lastIndex].toInt() xor 0xFF).toByte()
        CryptoBox.decryptAesGcm(secret, packet, "tok".toByteArray())
    }

    @Test
    fun pairingUriContainsExpectedSchemeAndParams() {
        val secret = CryptoBox.generateSecret()
        val uri = CryptoBox.buildPairingUri("dev-123", "Pixel 9", secret)
        assertTrue(uri.startsWith("continuitybridge://pair?id=dev-123"))
        assertTrue(uri.contains("name=Pixel+9"))
        assertTrue(uri.contains("secret="))
    }

    @Test
    fun stress200CyclesTlvAndAesGcmAndEmptyChunk() {
        val chunker = dev.continuitybridge.ble.PacketChunker()
        val mtus = intArrayOf(23, 64, 185, 247, 512)
        for (i in 0 until 200) {
            val key = CryptoBox.generateSecret()
            val text = "ContinuityAndroidStress_${i}_⚡_${"a".repeat(i % 48)}"
            val plain = text.toByteArray()
            val token = CryptoBox.generateTokenHex(16)
            val cipher = CryptoBox.encryptAesGcm(key, plain, token.toByteArray())
            val roundTrip = CryptoBox.decryptAesGcm(key, cipher, token.toByteArray())
            assertArrayEquals(plain, roundTrip)

            val tlv = TlvCodec.encoder()
                .putString(ProtocolConstants.TlvTag.TEXT, text)
                .putBytes(ProtocolConstants.TlvTag.LAN_KEY, key)
                .putBytes(ProtocolConstants.TlvTag.SHA256, CryptoBox.sha256(plain))
                .build()
            val frames = chunker.chunk(
                msgType = ProtocolConstants.MsgType.CLIPBOARD_TEXT,
                payload = tlv,
                negotiatedMtu = mtus[i % mtus.size]
            )
            var assembled: dev.continuitybridge.ble.ReassembledMessage? = null
            for (f in frames.reversed()) {
                assembled = chunker.onFrameReceived(f)
            }
            assertEquals(text, TlvCodec.decode(assembled!!.payload).getString(ProtocolConstants.TlvTag.TEXT))
        }

        // Empty payload (CMD_HOTSPOT_OFF)
        val emptyFrames = chunker.chunk(ProtocolConstants.MsgType.CMD_HOTSPOT_OFF, ByteArray(0), 512)
        assertEquals(1, emptyFrames.size)
        val decodedEmpty = chunker.onFrameReceived(emptyFrames[0])
        assertEquals(ProtocolConstants.MsgType.CMD_HOTSPOT_OFF, decodedEmpty?.msgType)
        assertEquals(0, decodedEmpty?.payload?.size)
    }
}
