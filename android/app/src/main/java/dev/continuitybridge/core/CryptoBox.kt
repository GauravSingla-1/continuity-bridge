package dev.continuitybridge.core

import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Cryptographic primitives for pairing secret generation, SHA-256 content hashing,
 * CSPRNG one-time tokens, and optional AES-256-GCM LAN payload framing.
 */
object CryptoBox {
    private const val AES_KEY_BYTES = 32
    private const val GCM_NONCE_BYTES = 12
    private const val GCM_TAG_BITS = 128
    private val secureRandom = SecureRandom()

    fun generateSecret(): ByteArray = ByteArray(AES_KEY_BYTES).also { secureRandom.nextBytes(it) }

    fun generateTokenHex(numBytes: Int = 32): String {
        val bytes = ByteArray(numBytes)
        secureRandom.nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }

    fun sha256(data: ByteArray): ByteArray =
        MessageDigest.getInstance("SHA-256").digest(data)

    fun sha256(text: String): ByteArray =
        sha256(text.toByteArray(StandardCharsets.UTF_8))

    fun toHex(bytes: ByteArray): String =
        bytes.joinToString("") { "%02x".format(it) }

    fun encodeBase64Url(bytes: ByteArray): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

    fun decodeBase64Url(encoded: String): ByteArray =
        Base64.getUrlDecoder().decode(encoded)

    /**
     * Encrypts plaintext into `[nonce:12B][ciphertext + tag:16B]` using AES-256-GCM.
     */
    fun encryptAesGcm(
        key: ByteArray,
        plaintext: ByteArray,
        aad: ByteArray? = null
    ): ByteArray {
        require(key.size == AES_KEY_BYTES) { "AES-256 key must be 32 bytes" }
        val nonce = ByteArray(GCM_NONCE_BYTES).also { secureRandom.nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(GCM_TAG_BITS, nonce))
        if (aad != null && aad.isNotEmpty()) {
            cipher.updateAAD(aad)
        }
        val ciphertext = cipher.doFinal(plaintext)
        return ByteArray(nonce.size + ciphertext.size).apply {
            System.arraycopy(nonce, 0, this, 0, nonce.size)
            System.arraycopy(ciphertext, 0, this, nonce.size, ciphertext.size)
        }
    }

    /**
     * Decrypts `[nonce:12B][ciphertext + tag:16B]` using AES-256-GCM.
     * Throws AEADBadTagException on tampering or wrong key/AAD.
     */
    fun decryptAesGcm(
        key: ByteArray,
        packet: ByteArray,
        aad: ByteArray? = null
    ): ByteArray {
        require(key.size == AES_KEY_BYTES) { "AES-256 key must be 32 bytes" }
        require(packet.size >= GCM_NONCE_BYTES + (GCM_TAG_BITS / 8)) { "AES-GCM packet too short" }
        val nonce = packet.copyOfRange(0, GCM_NONCE_BYTES)
        val ciphertext = packet.copyOfRange(GCM_NONCE_BYTES, packet.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(GCM_TAG_BITS, nonce))
        if (aad != null && aad.isNotEmpty()) {
            cipher.updateAAD(aad)
        }
        return cipher.doFinal(ciphertext)
    }

    fun buildPairingUri(deviceId: String, deviceName: String, secret: ByteArray): String {
        val encodedName = java.net.URLEncoder.encode(deviceName, StandardCharsets.UTF_8.name())
        val encodedSecret = encodeBase64Url(secret)
        return "continuitybridge://pair?id=$deviceId&name=$encodedName&secret=$encodedSecret"
    }
}
