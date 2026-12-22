package dev.continuitybridge.sync

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import dev.continuitybridge.core.CryptoBox
import dev.continuitybridge.core.DedupeCache
import dev.continuitybridge.core.ProtocolConstants
import dev.continuitybridge.core.TlvCodec
import dev.continuitybridge.core.TlvCodec.getString
import dev.continuitybridge.daemon.LocalShellBridgeClient
import dev.continuitybridge.shizuku.IClipboardCallback
import dev.continuitybridge.shizuku.ShizukuBridgeClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Zero-extra-app Universal Clipboard bridge:
 * - Always listens to native Android `ClipboardManager` (works out of the box with zero extra apps!).
 * - Writes incoming Mac clips directly via `ClipboardManager` (or Shizuku UID 2000 if present).
 * - Also supports instant manual/focus push (`syncCurrentClipboardNow`) so you can beam any copied
 *   text from Samsung to Mac in 1 tap even on strict Android 10-17 background clipboard policies.
 * - Uses SHA-256 content hashes + 5-second dedupe TTL to guarantee zero echo loops.
 */
class ClipboardBridge(
    private val context: Context? = null,
    private val localDeviceId: String,
    private val shizukuClient: ShizukuBridgeClient,
    private val shellBridge: LocalShellBridgeClient? = null,
    private val dedupeCache: DedupeCache = DedupeCache(),
    private val isEnabled: () -> Boolean,
    private val onOutgoingClip: suspend (msgType: Byte, payload: ByteArray, preview: String) -> Unit,
    private val onIncomingClipApplied: (preview: String, isUrl: Boolean) -> Unit
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mainHandler = Handler(Looper.getMainLooper())
    private var shizukuRegistered = false
    private var nativeRegistered = false

    private val binderCallback = object : IClipboardCallback.Stub() {
        override fun onPrimaryClipChanged(text: String?) {
            if (!isEnabled() || text.isNullOrEmpty()) return
            handleLocalClipChanged(text)
        }
    }

    private val nativeListener = ClipboardManager.OnPrimaryClipChangedListener {
        if (!isEnabled()) return@OnPrimaryClipChangedListener
        val text = readNativeClipboardText() ?: return@OnPrimaryClipChangedListener
        handleLocalClipChanged(text)
    }

    fun attachNative() {
        if (nativeRegistered) return
        val cm = context?.getSystemService(ClipboardManager::class.java) ?: return
        mainHandler.post {
            if (!nativeRegistered) {
                runCatching {
                    cm.addPrimaryClipChangedListener(nativeListener)
                    nativeRegistered = true
                    Log.i(TAG, "ClipboardBridge attached to native Android ClipboardManager")
                }.onFailure { Log.w(TAG, "Native clipboard listener attach warning: ${it.message}") }
            }
        }
    }

    fun attach() {
        attachNative()
        if (shizukuRegistered) return
        val bridge = shizukuClient.getBridgeOrNull() ?: return
        runCatching {
            bridge.registerClipboardListener(binderCallback)
            shizukuRegistered = true
            Log.i(TAG, "ClipboardBridge upgraded with Shizuku background IClipboard listener")
        }.onFailure { err ->
            Log.w(TAG, "Unable to attach Shizuku ClipboardBridge: ${err.message}")
        }
    }

    fun detach() {
        if (shizukuRegistered) {
            runCatching { shizukuClient.getBridgeOrNull()?.unregisterClipboardListener() }
            shizukuRegistered = false
        }
        if (nativeRegistered) {
            val cm = context?.getSystemService(ClipboardManager::class.java)
            mainHandler.post {
                runCatching { cm?.removePrimaryClipChangedListener(nativeListener) }
                nativeRegistered = false
            }
        }
    }

    /** Reads the current Android clipboard (when app has focus or button tapped) and syncs to Mac if new. */
    fun syncCurrentClipboardNow(forceResend: Boolean = false): String? {
        if (!isEnabled()) return null
        val text = readNativeClipboardText() ?: return null
        if (forceResend) {
            pushTextToPeer(text, skipDedupeCheck = true)
        } else {
            handleLocalClipChanged(text)
        }
        return text
    }

    fun handleLocalClipChanged(text: String) {
        pushTextToPeer(text, skipDedupeCheck = false)
    }

    private fun pushTextToPeer(text: String, skipDedupeCheck: Boolean) {
        val hash = CryptoBox.sha256(text)
        val hashHex = CryptoBox.toHex(hash)
        if (!skipDedupeCheck && dedupeCache.isRecentlySeen(hashHex)) {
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
            Log.i(TAG, "Clipboard payload (${payload.size}B) exceeds 4KB cap; skipping direct sync")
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

        // Record hash BEFORE writing to clipboard so listener won't echo back
        dedupeCache.record(hashHex)

        val localDaemon = shellBridge
        if (localDaemon != null && localDaemon.connected.value) {
            scope.launch {
                val ok = localDaemon.setPrimaryClip(text)
                if (ok) {
                    Log.i(TAG, "Applied remote clip via built-in UID 2000 daemon (${text.length} chars)")
                    onIncomingClipApplied(text.take(80), isUrl)
                } else {
                    writeNativeClipboard(text, isUrl)
                }
            }
            return
        }

        val bridge = shizukuClient.getBridgeOrNull()
        if (bridge != null) {
            val ok = runCatching {
                bridge.setPrimaryClip(text)
                true
            }.onFailure { Log.w(TAG, "Shizuku clipboard write failed: ${it.message}") }
                .getOrDefault(false)
            if (ok) {
                Log.i(TAG, "Applied remote clip via Shizuku (${text.length} chars)")
                onIncomingClipApplied(text.take(80), isUrl)
                return
            }
        }

        writeNativeClipboard(text, isUrl)
    }

    private fun writeNativeClipboard(text: String, isUrl: Boolean) {
        val cm = context?.getSystemService(ClipboardManager::class.java) ?: return
        mainHandler.post {
            runCatching {
                cm.setPrimaryClip(ClipData.newPlainText("Continuity", text))
                Log.i(TAG, "Applied remote clip via native ClipboardManager (${text.length} chars)")
                onIncomingClipApplied(text.take(80), isUrl)
            }.onFailure { err ->
                Log.w(TAG, "Native ClipboardManager write failed: ${err.message}")
            }
        }
    }

    private fun readNativeClipboardText(): String? {
        val cm = context?.getSystemService(ClipboardManager::class.java) ?: return null
        return runCatching {
            val clip = cm.primaryClip ?: return@runCatching null
            if (clip.itemCount == 0) return@runCatching null
            clip.getItemAt(0)?.coerceToText(context)?.toString()?.takeIf { it.isNotEmpty() }
        }.getOrNull()
    }

    companion object {
        private const val TAG = "ClipboardBridge"
    }
}
