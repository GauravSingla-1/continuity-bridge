package dev.continuitybridge.sync

import android.util.Log
import dev.continuitybridge.core.CryptoBox
import dev.continuitybridge.core.DedupeCache
import dev.continuitybridge.core.ProtocolConstants
import dev.continuitybridge.core.TlvCodec
import dev.continuitybridge.core.TlvCodec.getString
import dev.continuitybridge.shizuku.IClipboardCallback
import dev.continuitybridge.shizuku.ShizukuBridgeClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Background Universal Clipboard bridge powered by Shizuku's UID 2000 `IClipboard` Binder hook.
 * Uses SHA-256 content hashes + 5-second dedupe TTL to guarantee zero echo loops.
 */
class ClipboardBridge(
    private val localDeviceId: String,
    private val shizukuClient: ShizukuBridgeClient,
    private val dedupeCache: DedupeCache = DedupeCache(),
    private val isEnabled: () -> Boolean,
    private val onOutgoingClip: suspend (msgType: Byte, payload: ByteArray, preview: String) -> Unit,
    private val onIncomingClipApplied: (preview: String, isUrl: Boolean) -> Unit
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var registered = false

    private val binderCallback = object : IClipboardCallback.Stub() {
        override fun onPrimaryClipChanged(text: String?) {
            if (!isEnabled() || text.isNullOrEmpty()) return
            handleLocalClipChanged(text)
        }
    }

    fun attach() {
        if (registered) return
        val bridge = shizukuClient.getBridgeOrNull() ?: return
        runCatching {
            bridge.registerClipboardListener(binderCallback)
            registered = true
            Log.i(TAG, "ClipboardBridge attached to Shizuku IClipboard listener")
        }.onFailure { err ->
            Log.w(TAG, "Unable to attach ClipboardBridge: ${err.message}")
        }
    }

    fun detach() {
        if (!registered) return
        runCatching { shizukuClient.getBridgeOrNull()?.unregisterClipboardListener() }
        registered = false
    }

    fun handleLocalClipChanged(text: String) {
        val hash = CryptoBox.sha256(text)
        val hashHex = CryptoBox.toHex(hash)
        if (dedupeCache.isRecentlySeen(hashHex)) {
            Log.d(TAG, "Suppressed echo clipboard update ($hashHex)")
            return
        }
        dedupeCache.record(hashHex)

        val trimmed = text.trim()
        val isUrl = trimmed.startsWith("https://") || trimmed.startsWith("http://")
        val msgType = if (isUrl && !trimmed.contains('\n') && trimmed.length < 2048) {
            ProtocolConstants.MsgType.HANDOFF_URL
        } else {
            ProtocolConstants.MsgType.CLIPBOARD_TEXT
        }

        val payload = TlvCodec.encoder()
            .putString(ProtocolConstants.TlvTag.SOURCE_ID, localDeviceId)
            .putBytes(ProtocolConstants.TlvTag.SHA256, hash)
            .putString(ProtocolConstants.TlvTag.TEXT, text)
            .putUInt64(ProtocolConstants.TlvTag.TIMESTAMP_MS, System.currentTimeMillis())
            .build()

        if (payload.size > ProtocolConstants.MAX_BLE_PAYLOAD_BYTES) {
            Log.i(TAG, "Clipboard payload (${payload.size}B) exceeds 4KB BLE cap; skipping direct BLE send")
            return
        }

        scope.launch {
            onOutgoingClip(msgType, payload, text.take(80))
        }
    }

    fun applyRemoteClip(tlvPayload: ByteArray, isUrl: Boolean) {
        if (!isEnabled()) return
        val map = runCatching { TlvCodec.decode(tlvPayload) }.getOrNull() ?: return
        val sourceId = map.getString(ProtocolConstants.TlvTag.SOURCE_ID)
        val text = map.getString(ProtocolConstants.TlvTag.TEXT) ?: return
        val hashBytes = map[ProtocolConstants.TlvTag.SHA256] ?: CryptoBox.sha256(text)
        val hashHex = CryptoBox.toHex(hashBytes)

        if (dedupeCache.shouldIgnore(hashHex, sourceId, localDeviceId)) {
            Log.d(TAG, "Ignored duplicate/self clipboard packet from $sourceId")
            return
        }

        // Record hash BEFORE writing to IClipboard so listener won't echo back
        dedupeCache.record(hashHex)
        runCatching {
            shizukuClient.getBridgeOrNull()?.setPrimaryClip(text)
        }.onSuccess {
            onIncomingClipApplied(text.take(80), isUrl)
        }.onFailure { err ->
            Log.w(TAG, "Failed to apply remote clip via Shizuku: ${err.message}")
        }
    }

    companion object {
        private const val TAG = "ClipboardBridge"
    }
}
