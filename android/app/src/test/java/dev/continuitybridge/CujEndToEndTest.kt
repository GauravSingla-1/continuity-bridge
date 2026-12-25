package dev.continuitybridge

import dev.continuitybridge.core.BleLinkState
import dev.continuitybridge.core.BridgeUiState
import dev.continuitybridge.core.CryptoBox
import dev.continuitybridge.core.DedupeCache
import dev.continuitybridge.core.LinkTransport
import dev.continuitybridge.core.ProtocolConstants
import dev.continuitybridge.core.TlvCodec
import dev.continuitybridge.core.TlvCodec.getBoolean
import dev.continuitybridge.core.TlvCodec.getByte
import dev.continuitybridge.core.TlvCodec.getString
import dev.continuitybridge.sync.OtpExtractor
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.nio.charset.StandardCharsets

/**
 * End-to-end Critical User Journeys (CUJ 7–10) on the Android companion side:
 * validates MacBook battery live telemetry, SMS OTP capture -> TLV framing,
 * disconnect cleanup, and QR pairing + AES-GCM tamper rejection.
 */
class CujEndToEndTest {

    // CUJ 7: Live MacBook Battery Telemetry TLV (CMD_PEER_STATUS) -> Android MacBook Hero Card
    @Test
    fun cuj07_macBookLiveBatteryStreamUpdatesAndroidCardIndependentlyOfPhoneBattery() {
        val macStatusTlv = TlvCodec.encoder()
            .putString(ProtocolConstants.TlvTag.DEVICE_NAME, "Gaurav's MacBook Air")
            .putByte(ProtocolConstants.TlvTag.BATTERY_PCT, 50.toByte())
            .putBoolean(ProtocolConstants.TlvTag.IS_CHARGING, false)
            .build()

        val decoded = TlvCodec.decode(macStatusTlv)
        val macName = decoded.getString(ProtocolConstants.TlvTag.DEVICE_NAME)
        val macPct = decoded.getByte(ProtocolConstants.TlvTag.BATTERY_PCT)?.toInt()?.and(0xFF)
        val macChg = decoded.getBoolean(ProtocolConstants.TlvTag.IS_CHARGING) ?: false

        val uiState = BridgeUiState(
            transport = LinkTransport.WIFI_AND_BLE,
            linkState = BleLinkState.CONNECTED,
            peerName = macName,
            batteryPct = 31, // phone's own battery — must NOT leak into MacBook label
            isCharging = true,
            peerBatteryPct = macPct,
            peerIsCharging = macChg
        )
        assertEquals("Gaurav's MacBook Air", uiState.peerName)
        assertEquals("50% battery", uiState.macBatteryLabel)

        val pluggedIn = uiState.copy(peerBatteryPct = 85, peerIsCharging = true)
        assertEquals("85% · Charging", pluggedIn.macBatteryLabel)
    }

    // CUJ 8: Real Bank SMS Notification -> OTP Extraction -> TLV Encoding -> Echo Dedupe
    @Test
    fun cuj08_bankSmsOtpExtractedEncodedAndDeduplicated() {
        val sms = "Your HDFC Bank OTP is 842916 for INR 1,299.00. Do not share."
        val code = OtpExtractor.extract(sms)
        assertEquals("842916", code)

        val hash = CryptoBox.sha256(code!!.toByteArray(StandardCharsets.UTF_8))
        val payload = TlvCodec.encoder()
            .putString(ProtocolConstants.TlvTag.SOURCE_ID, "android-1")
            .putBytes(ProtocolConstants.TlvTag.SHA256, hash)
            .putString(ProtocolConstants.TlvTag.OTP_CODE, code)
            .putString(ProtocolConstants.TlvTag.OTP_SENDER, "HDFC Bank")
            .build()

        val decoded = TlvCodec.decode(payload)
        assertEquals("842916", decoded.getString(ProtocolConstants.TlvTag.OTP_CODE))
        assertEquals("HDFC Bank", decoded.getString(ProtocolConstants.TlvTag.OTP_SENDER))

        val cache = DedupeCache(ttlMs = 5_000L)
        val hashHex = CryptoBox.toHex(hash)
        assertFalse(cache.shouldIgnore(hashHex, "android-1", "mac-1"))
        cache.record(hashHex)
        assertTrue(cache.isRecentlySeen(hashHex))
    }

    // CUJ 9: Mac Disconnects Mid-Session -> Android Clears Stale MacBook Battery & Returns to Clean Waiting
    @Test
    fun cuj09_disconnectCleansStaleMacTelemetryAndResetsWaitingState() {
        val connected = BridgeUiState(
            transport = LinkTransport.WIFI,
            linkState = BleLinkState.CONNECTED,
            peerName = "MacBook Air",
            peerBatteryPct = 62,
            peerIsCharging = true
        )
        assertTrue(connected.isConnected)
        assertEquals("62% · Charging", connected.macBatteryLabel)

        val disconnected = connected.copy(
            transport = LinkTransport.NONE,
            linkState = BleLinkState.ADVERTISING,
            peerBatteryPct = null,
            peerIsCharging = false
        )
        assertFalse(disconnected.isConnected)
        assertEquals("Keep your Mac nearby", disconnected.macBatteryLabel)
    }

    // CUJ 10: Pairing Secret URI + Tampered AES-256-GCM Ciphertext / Wrong Token AAD Rejection
    @Test
    fun cuj10_pairingSecretAndTamperedTransferCiphertextAreRejectedCryptographically() {
        val secret = CryptoBox.generateSecret()
        assertEquals(32, secret.size)
        val uri = CryptoBox.buildPairingUri("dev-1", "Galaxy", secret)
        assertTrue(uri.startsWith("continuitybridge://pair?"))

        val token = "tok-one-time-0123456789abcdef"
        val plain = "Sensitive document bytes".toByteArray(StandardCharsets.UTF_8)
        val cipher = CryptoBox.encryptAesGcm(secret, plain, token.toByteArray(StandardCharsets.UTF_8))

        // Valid decrypt succeeds
        val ok = CryptoBox.decryptAesGcm(secret, cipher, token.toByteArray(StandardCharsets.UTF_8))
        assertArrayEquals(plain, ok)

        // Tampered byte must throw AEADBadTagException
        val tampered = cipher.copyOf()
        tampered[tampered.lastIndex] = (tampered.last().toInt() xor 0xFF).toByte()
        try {
            CryptoBox.decryptAesGcm(secret, tampered, token.toByteArray(StandardCharsets.UTF_8))
            fail("Tampered ciphertext must fail authentication")
        } catch (expected: Exception) {
            assertNotNull(expected)
        }

        // Wrong one-time token AAD must also throw
        try {
            CryptoBox.decryptAesGcm(secret, cipher, "wrong-token".toByteArray(StandardCharsets.UTF_8))
            fail("Mismatched AAD token must fail authentication")
        } catch (expected: Exception) {
            assertNotNull(expected)
        }
    }
}
