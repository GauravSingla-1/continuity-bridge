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
    private val maxUtf8BytesProvider: () -> Int = { MAX_CLIPBOARD_UTF8_BYTES },
    private val onOutgoingClip: suspend (msgType: Byte, payload: ByteArray, preview: String) -> Unit,
    private val onIncomingClipApplied: (preview: String, isUrl: Boolean) -> Unit
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mainHandler = Handler(Looper.getMainLooper())
    @Volatile private var shizukuRegistered = false
    @Volatile private var nativeRegistered = false
    @Volatile private var lastSyncedHash: String? = null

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

    fun onShizukuBinderDied() {
        shizukuRegistered = false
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

    enum class PushOutcome {
        SENT,
        PAUSED,
        EMPTY,
        UNCHANGED,
        TOO_LARGE
    }

    /** Reads the current Android clipboard (when app has focus or button tapped) and syncs to Mac if new. */
    fun syncCurrentClipboardNow(forceResend: Boolean = false): String? =
        syncCurrentClipboardWithOutcome(forceResend).second

    fun syncCurrentClipboardWithOutcome(forceResend: Boolean = false): Pair<PushOutcome, String?> {
        if (!isEnabled()) return PushOutcome.PAUSED to null
        val text = readNativeClipboardText() ?: return PushOutcome.EMPTY to null
        val outcome = pushTextToPeer(text, skipDedupeCheck = forceResend)
        return outcome to if (outcome == PushOutcome.SENT) text else null
    }

    fun handleLocalClipChanged(text: String) {
        if (!isEnabled()) return
        pushTextToPeer(text, skipDedupeCheck = false)
    }

    private fun pushTextToPeer(text: String, skipDedupeCheck: Boolean): PushOutcome {
        val utf8Bytes = text.toByteArray(java.nio.charset.StandardCharsets.UTF_8)
        val effectiveCap = maxUtf8BytesProvider().coerceIn(512, MAX_CLIPBOARD_UTF8_BYTES)
        if (utf8Bytes.size > effectiveCap) {
            Log.i(TAG, "Clipboard text (${utf8Bytes.size}B) exceeds transport cap (${effectiveCap}B); skipping direct sync")
            return PushOutcome.TOO_LARGE
        }

        val hash = CryptoBox.sha256(utf8Bytes)
        val hashHex = CryptoBox.toHex(hash)
        if (!skipDedupeCheck) {
            // Persistent lastSyncedHash prevents re-sending Mac-originated or already-synced text after 5s TTL expires.
            if (hashHex == lastSyncedHash) {
                return PushOutcome.UNCHANGED
            }
            if (!dedupeCache.recordIfAbsent(hashHex)) {
                Log.d(TAG, "Suppressed echo clipboard update ($hashHex)")
                return PushOutcome.UNCHANGED
            }
        } else {
            dedupeCache.record(hashHex)
        }
        lastSyncedHash = hashHex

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

        scope.launch {
            onOutgoingClip(msgType, payload, text.take(80))
        }
        return PushOutcome.SENT
    }

    fun applyRemoteClip(tlvPayload: ByteArray, isUrl: Boolean) {
        if (!isEnabled()) return
        val map = runCatching { TlvCodec.decode(tlvPayload) }.getOrNull() ?: return
        val sourceId = map.getString(ProtocolConstants.TlvTag.SOURCE_ID)
        val text = map.getString(ProtocolConstants.TlvTag.TEXT) ?: return
        // Always hash actual decoded text locally so echo suppression never relies on unverified TLV_SHA256.
        val hashHex = CryptoBox.toHex(CryptoBox.sha256(text))

        if (dedupeCache.shouldIgnore(hashHex, sourceId, localDeviceId)) {
            Log.d(TAG, "Ignored duplicate/self clipboard packet from $sourceId")
            return
        }

        // Record hash & persistent lastSyncedHash BEFORE writing to clipboard so focus/listener never echoes back.
        dedupeCache.record(hashHex)
        lastSyncedHash = hashHex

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
        /** Stay strictly below 65,535B TLV field limit and 64KB Wi-Fi frame cap. */
        const val MAX_CLIPBOARD_UTF8_BYTES = 48_000
        /** Strictly safe for BLE even at minimum negotiated MTU=23 (255 × 14B = 3,570B minus TLV overhead). */
        const val BLE_SAFE_CLIPBOARD_UTF8_BYTES = 3_200
    }
}
