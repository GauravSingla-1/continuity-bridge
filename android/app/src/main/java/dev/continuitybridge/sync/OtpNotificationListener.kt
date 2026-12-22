package dev.continuitybridge.sync

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import dev.continuitybridge.ContinuityBridgeApp
import dev.continuitybridge.core.CryptoBox
import dev.continuitybridge.core.DedupeCache
import dev.continuitybridge.core.ProtocolConstants
import dev.continuitybridge.core.TlvCodec

/**
 * Event-driven NotificationListenerService that extracts 2FA OTP codes from incoming SMS/messaging
 * notifications and pushes `OTP_EVENT` frames immediately over BLE `SYNC_TX`.
 */
class OtpNotificationListener : NotificationListenerService() {

    private val dedupeCache = DedupeCache(ttlMs = 30_000L)

    override fun onListenerConnected() {
        super.onListenerConnected()
        Log.i(TAG, "OtpNotificationListener connected")
        (application as? ContinuityBridgeApp)?.refreshSystemPermissions()
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        Log.w(TAG, "OtpNotificationListener disconnected")
        (application as? ContinuityBridgeApp)?.refreshSystemPermissions()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        sbn ?: return
        if (sbn.packageName == packageName) return

        val app = application as? ContinuityBridgeApp ?: return
        if (!app.uiState.value.otpSyncEnabled) return

        val extras = sbn.notification?.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString().orEmpty()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        val combined = listOf(title, bigText, text).filter { it.isNotBlank() }.joinToString(" ")

        val code = OtpExtractor.extract(combined) ?: return
        val hash = CryptoBox.sha256("otp:$code")
        val hashHex = CryptoBox.toHex(hash)
        if (dedupeCache.isRecentlySeen(hashHex)) return
        dedupeCache.record(hashHex)

        val sender = title.ifBlank { resolveAppLabel(sbn.packageName) }
        val payload = TlvCodec.encoder()
            .putString(ProtocolConstants.TlvTag.SOURCE_ID, app.localDeviceId)
            .putBytes(ProtocolConstants.TlvTag.SHA256, hash)
            .putString(ProtocolConstants.TlvTag.OTP_CODE, code)
            .putString(ProtocolConstants.TlvTag.OTP_SENDER, sender)
            .putUInt64(ProtocolConstants.TlvTag.TIMESTAMP_MS, System.currentTimeMillis())
            .build()

        Log.i(TAG, "Extracted 2FA OTP from $sender; forwarding over SYNC_TX")
        app.dispatchOtpEvent(code, sender, payload)
    }

    private fun resolveAppLabel(pkg: String): String =
        runCatching {
            val info = packageManager.getApplicationInfo(pkg, 0)
            packageManager.getApplicationLabel(info).toString()
        }.getOrDefault(pkg.substringAfterLast('.'))

    companion object {
        private const val TAG = "OtpNotificationListener"
    }
}
