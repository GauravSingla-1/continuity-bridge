package dev.continuitybridge.sync

import android.app.Notification
import android.os.Bundle
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import dev.continuitybridge.ContinuityBridgeApp
import dev.continuitybridge.core.CryptoBox
import dev.continuitybridge.core.DedupeCache
import dev.continuitybridge.core.PhoneNotification
import dev.continuitybridge.core.PhoneNotificationProcessor
import dev.continuitybridge.core.ProtocolConstants
import dev.continuitybridge.core.TlvCodec
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference

/**
 * Event-driven NotificationListenerService that:
 * 1. Extracts fresh 2FA OTP codes from incoming SMS/messaging notifications and pushes `OTP_EVENT` frames immediately.
 * 2. Mirrors real user notifications (WhatsApp, Messages, Slack, Gmail, Telegram, Instagram, calls, etc.)
 *    to Mac in real time (`CMD_NOTIFICATION_POSTED`, `CMD_NOTIFICATION_REMOVED`, `CMD_NOTIFICATION_SNAPSHOT`)
 *    and executes 2-way dismissals (`CMD_NOTIFICATION_DISMISS` -> `cancelNotification(key)`).
 */
class OtpNotificationListener : NotificationListenerService() {

    private val otpDedupeCache = DedupeCache(ttlMs = 30_000L)
    private val mirrorDedupeCache = DedupeCache(ttlMs = 2_500L)
    private val appLabelCache = ConcurrentHashMap<String, String>()
    private val mirroredKeys = ConcurrentHashMap<String, Long>()

    override fun onListenerConnected() {
        super.onListenerConnected()
        activeInstance.set(this)
        Log.i(TAG, "NotificationListener connected")
        val app = application as? ContinuityBridgeApp
        app?.refreshSystemPermissions()
        app?.onNotificationListenerBound(true)
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        activeInstance.compareAndSet(this, null)
        Log.w(TAG, "NotificationListener disconnected")
        val app = application as? ContinuityBridgeApp
        app?.refreshSystemPermissions()
        app?.onNotificationListenerBound(false)
    }

    override fun onDestroy() {
        activeInstance.compareAndSet(this, null)
        super.onDestroy()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        sbn ?: return
        if (PhoneNotificationProcessor.isBlockedPackage(sbn.packageName, packageName)) return

        val app = application as? ContinuityBridgeApp ?: return
        val state = app.uiState.value
        val notification = sbn.notification ?: return
        val extras = notification.extras ?: return

        val flags = notification.flags
        val isGroupSummary = (flags and Notification.FLAG_GROUP_SUMMARY) != 0
        val isOngoing = sbn.isOngoing || (flags and Notification.FLAG_ONGOING_EVENT) != 0
        val hasMediaSession = extras.containsKey(Notification.EXTRA_MEDIA_SESSION)
        val hasProgress = extras.getInt(Notification.EXTRA_PROGRESS_MAX, 0) > 0 ||
            extras.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE, false)

        val extracted = extractContent(sbn, extras)
        val nowMs = System.currentTimeMillis()
        val isFreshForOtp = (nowMs - extracted.effectiveTimestampMs) in -60_000L..OTP_FRESHNESS_WINDOW_MS
        val isNoise = isGroupSummary ||
            isOngoing ||
            (flags and Notification.FLAG_NO_CLEAR) != 0 ||
            (flags and Notification.FLAG_FOREGROUND_SERVICE) != 0 ||
            hasMediaSession ||
            hasProgress

        // 1. Preserve instant 2FA OTP extraction & auto-copy pathway (fresh, non-summary, non-ongoing)
        val otpCode = if (!isNoise) OtpExtractor.extract(extracted.otpSearchText) else null
        if (otpCode != null && isFreshForOtp && state.otpSyncEnabled) {
            val hash = CryptoBox.sha256("otp:$otpCode")
            val hashHex = CryptoBox.toHex(hash)
            if (otpDedupeCache.recordIfAbsent(hashHex)) {
                val sender = extracted.title.ifBlank { resolveAppLabel(sbn.packageName) }
                val payload = TlvCodec.encoder()
                    .putString(ProtocolConstants.TlvTag.SOURCE_ID, app.localDeviceId)
                    .putBytes(ProtocolConstants.TlvTag.SHA256, hash)
                    .putString(ProtocolConstants.TlvTag.OTP_CODE, otpCode)
                    .putString(ProtocolConstants.TlvTag.OTP_SENDER, sender)
                    .putUInt64(ProtocolConstants.TlvTag.TIMESTAMP_MS, nowMs)
                    .build()

                Log.i(TAG, "Extracted 2FA OTP from $sender; forwarding over SYNC_TX")
                app.dispatchOtpEvent(otpCode, sender, payload)
            }
        }

        // 2. Real-time phone notification mirroring to Mac
        if (!state.notificationSyncEnabled) return
        val mirrored = buildMirrorableNotification(
            sbn = sbn,
            extracted = extracted,
            hasMediaSession = hasMediaSession,
            hasProgress = hasProgress,
            otpCode = otpCode,
            notificationSyncEnabled = true
        ) ?: return

        val mirrorHash = CryptoBox.toHex(CryptoBox.sha256("notif:${mirrored.contentFingerprint}"))
        if (!mirrorDedupeCache.recordIfAbsent(mirrorHash)) return

        trackMirroredKey(mirrored.id)
        app.dispatchNotificationPosted(mirrored)
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        sbn ?: return
        if (PhoneNotificationProcessor.isBlockedPackage(sbn.packageName, packageName)) return
        val app = application as? ContinuityBridgeApp ?: return
        if (!app.uiState.value.notificationSyncEnabled) return
        val key = sbn.key?.takeIf { it.isNotBlank() } ?: return
        val wasMirrored = mirroredKeys.remove(key) != null
        if (!wasMirrored) {
            if (isNoisyNotification(sbn)) return
            val extras = sbn.notification?.extras ?: return
            val extracted = extractContent(sbn, extras)
            if (extracted.title.isBlank() && extracted.body.isBlank()) return
        }
        app.dispatchNotificationRemoved(key)
    }

    private fun trackMirroredKey(key: String) {
        if (mirroredKeys.size >= MAX_TRACKED_KEYS) {
            val oldest = mirroredKeys.entries.minByOrNull { it.value }?.key
            if (oldest != null) mirroredKeys.remove(oldest)
        }
        mirroredKeys[key] = System.currentTimeMillis()
    }

    private fun isNoisyNotification(sbn: StatusBarNotification): Boolean {
        val notification = sbn.notification ?: return true
        val flags = notification.flags
        val extras = notification.extras
        if (sbn.isOngoing) return true
        if ((flags and Notification.FLAG_GROUP_SUMMARY) != 0) return true
        if ((flags and Notification.FLAG_ONGOING_EVENT) != 0) return true
        if ((flags and Notification.FLAG_NO_CLEAR) != 0) return true
        if ((flags and Notification.FLAG_FOREGROUND_SERVICE) != 0) return true
        if ((flags and Notification.FLAG_LOCAL_ONLY) != 0) return true
        if (extras?.containsKey(Notification.EXTRA_MEDIA_SESSION) == true) return true
        if (extras != null && (extras.getInt(Notification.EXTRA_PROGRESS_MAX, 0) > 0 ||
                extras.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE, false))
        ) {
            return true
        }
        val cat = notification.category?.trim()?.lowercase()
        return cat != null && cat in PhoneNotificationProcessor.NOISY_CATEGORIES
    }

    private data class ExtractedContent(
        val title: String,
        val body: String,
        val subText: String?,
        val otpSearchText: String,
        val effectiveTimestampMs: Long
    )

    private fun extractContent(sbn: StatusBarNotification, extras: Bundle): ExtractedContent {
        val rawTitle = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString().orEmpty()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        val subText = extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString()
            ?: extras.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)?.toString()

        // Prefer the latest individual message in MessagingStyle threads so older OTPs in summary bigText never replay.
        val latestMsgBundle = runCatching {
            extras.getParcelableArray(Notification.EXTRA_MESSAGES, Bundle::class.java)
                ?.lastOrNull()
        }.getOrNull()

        val latestMsgText = latestMsgBundle?.getCharSequence("text")?.toString().orEmpty()
        val latestMsgSender = latestMsgBundle?.getCharSequence("sender")?.toString().orEmpty()
        val latestMsgTime = latestMsgBundle?.getLong("time", 0L)?.takeIf { it > 0L }

        val resolvedTitle = rawTitle.ifBlank { latestMsgSender }
        val resolvedBody = when {
            latestMsgText.isNotBlank() -> latestMsgText
            bigText.isNotBlank() -> bigText
            else -> text
        }
        val otpSearchText = when {
            latestMsgText.isNotBlank() -> listOf(resolvedTitle, latestMsgText).filter { it.isNotBlank() }.joinToString(" ")
            text.isNotBlank() -> listOf(resolvedTitle, text, bigText).filter { it.isNotBlank() }.distinct().joinToString(" ")
            else -> listOf(resolvedTitle, bigText).filter { it.isNotBlank() }.joinToString(" ")
        }
        val effectiveTime = latestMsgTime
            ?: sbn.postTime.takeIf { it > 0L }
            ?: System.currentTimeMillis()

        return ExtractedContent(
            title = resolvedTitle,
            body = resolvedBody,
            subText = subText,
            otpSearchText = otpSearchText,
            effectiveTimestampMs = effectiveTime
        )
    }

    private fun buildMirrorableNotification(
        sbn: StatusBarNotification,
        extracted: ExtractedContent,
        hasMediaSession: Boolean,
        hasProgress: Boolean,
        otpCode: String?,
        notificationSyncEnabled: Boolean
    ): PhoneNotification? {
        val notification = sbn.notification ?: return null
        val isGroupSummary = (notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0
        val isOngoing = sbn.isOngoing || (notification.flags and Notification.FLAG_ONGOING_EVENT) != 0

        if (!PhoneNotificationProcessor.shouldMirror(
                packageName = sbn.packageName,
                ownPackageName = packageName,
                flags = notification.flags,
                category = notification.category,
                title = extracted.title,
                text = extracted.body,
                isOngoing = isOngoing,
                isGroupSummary = isGroupSummary,
                hasMediaSession = hasMediaSession,
                hasProgress = hasProgress,
                notificationSyncEnabled = notificationSyncEnabled
            )
        ) {
            return null
        }

        val appName = resolveAppLabel(sbn.packageName)
        val raw = PhoneNotification(
            id = sbn.key,
            packageName = sbn.packageName,
            appName = appName,
            title = extracted.title.ifBlank { appName },
            text = extracted.body,
            subText = extracted.subText,
            category = notification.category,
            timestampMs = extracted.effectiveTimestampMs,
            isMessage = PhoneNotificationProcessor.isMessageApp(sbn.packageName, notification.category),
            isOtp = otpCode != null,
            otpCode = otpCode,
            canDismiss = sbn.isClearable
        )
        return PhoneNotificationProcessor.sanitize(raw, ownPackageName = packageName)
    }

    private fun snapshotActive(maxItems: Int): List<PhoneNotification> {
        val active = runCatching { activeNotifications }.getOrNull() ?: return emptyList()
        val mapped = ArrayList<PhoneNotification>(active.size)
        for (sbn in active) {
            if (sbn == null || PhoneNotificationProcessor.isBlockedPackage(sbn.packageName, packageName)) continue
            val notification = sbn.notification ?: continue
            val extras = notification.extras ?: continue
            val hasMediaSession = extras.containsKey(Notification.EXTRA_MEDIA_SESSION)
            val hasProgress = extras.getInt(Notification.EXTRA_PROGRESS_MAX, 0) > 0 ||
                extras.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE, false)
            val extracted = extractContent(sbn, extras)
            val otpCode = OtpExtractor.extract(extracted.otpSearchText)
            val mirrored = buildMirrorableNotification(
                sbn = sbn,
                extracted = extracted,
                hasMediaSession = hasMediaSession,
                hasProgress = hasProgress,
                otpCode = otpCode,
                notificationSyncEnabled = true
            )
            if (mirrored != null) {
                trackMirroredKey(mirrored.id)
                mapped.add(mirrored)
            }
        }
        return PhoneNotificationProcessor.reconcileSnapshot(mapped, maxCount = maxItems)
    }

    private fun resolveAppLabel(pkg: String): String =
        appLabelCache.getOrPut(pkg) {
            runCatching {
                val info = packageManager.getApplicationInfo(pkg, 0)
                packageManager.getApplicationLabel(info).toString()
            }.getOrDefault(
                pkg.substringAfterLast('.').replaceFirstChar { it.uppercase() }
            )
        }

    companion object {
        private const val TAG = "OtpNotificationListener"
        private const val OTP_FRESHNESS_WINDOW_MS = 120_000L
        private const val MAX_TRACKED_KEYS = 300
        private val activeInstance = AtomicReference<OtpNotificationListener?>(null)

        /** Dismisses a mirrored notification on the phone when requested by Mac (`CMD_NOTIFICATION_DISMISS`). */
        fun cancelByKey(key: String): Boolean {
            if (key.isBlank()) return false
            val listener = activeInstance.get() ?: return false
            return runCatching {
                listener.cancelNotification(key)
                true
            }.onFailure { err ->
                Log.w(TAG, "Failed to cancel notification key=$key: ${err.message}")
            }.getOrDefault(false)
        }

        /** Collects currently active mirrorable phone notifications to sync upon Mac connect. */
        fun collectActiveSnapshot(maxItems: Int = 50): List<PhoneNotification> {
            val listener = activeInstance.get() ?: return emptyList()
            return runCatching { listener.snapshotActive(maxItems) }.getOrDefault(emptyList())
        }
    }
}
