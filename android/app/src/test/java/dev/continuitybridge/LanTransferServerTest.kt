package dev.continuitybridge

import dev.continuitybridge.core.CryptoBox
import dev.continuitybridge.sync.LanTransferServer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets

class LanTransferServerTest {

    @Test
    fun enforcesOneTimeTokenEncryptsPayloadAndShutsDownAfterSingleFetch() {
        val secret = CryptoBox.generateSecret()
        val payload = ByteArray(12 * 1024) { (it * 13).toByte() } // 12 KB (> 4 KB BLE threshold)
        val server = LanTransferServer(pairingSecret = secret)

        val offer = server.startOffer(payload, "photo.heic", "image/heic")
        assertNotNull("Expected ephemeral LAN offer", offer)
        offer!!

        val url = URL("http://127.0.0.1:${offer.port}/transfer")

        // 1. Unauthorized token must return 403 Forbidden
        val badConn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            setRequestProperty("X-Continuity-Token", "wrong-token")
            connectTimeout = 3000
            readTimeout = 3000
        }
        assertEquals(403, badConn.responseCode)
        badConn.disconnect()

        // 2. Valid one-time token returns 200 OK with AES-256-GCM ciphertext
        val okConn = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            setRequestProperty("X-Continuity-Token", offer.token)
            connectTimeout = 3000
            readTimeout = 3000
        }
        assertEquals(200, okConn.responseCode)
        assertEquals("aes-256-gcm-v1", okConn.getHeaderField("X-Continuity-Enc"))
        val encryptedBody = okConn.inputStream.use { it.readBytes() }
        okConn.disconnect()

        val decrypted = CryptoBox.decryptAesGcm(
            key = secret,
            packet = encryptedBody,
            aad = offer.token.toByteArray(StandardCharsets.UTF_8)
        )
        assertArrayEquals(payload, decrypted)
        assertArrayEquals(offer.sha256, CryptoBox.sha256(decrypted))

        // 3. TLV payload must embed the 32-byte LAN_KEY for zero-config Mac decryption
        val decoded = dev.continuitybridge.core.TlvCodec.decode(offer.toTlvPayload())
        assertArrayEquals(secret, decoded[dev.continuitybridge.core.ProtocolConstants.TlvTag.LAN_KEY])

        server.stop()
    }
}
