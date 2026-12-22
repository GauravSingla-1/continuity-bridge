package dev.continuitybridge.daemon

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import android.util.Base64
import android.util.Log
import dev.continuitybridge.ContinuityBridgeApp
import dev.continuitybridge.service.BridgeForegroundService

/**
 * Kernel-gated ContentProvider (`INTERACT_ACROSS_USERS_FULL`, held only by system / UID 2000 shell)
 * through which ContinuityBridge's own built-in `ShellBridgeMain` daemon delivers its ephemeral
 * loopback port & 256-bit auth token directly into app-private storage, and exposes shell diagnostics.
 */
class ShellBridgeProvider : ContentProvider() {
    override fun onCreate(): Boolean = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        val ctx = context ?: return null
        val app = ctx.applicationContext as? ContinuityBridgeApp
        return when (method) {
            "attach" -> {
                if (extras == null) return null
                val port = extras.getInt("port", -1)
                val token = extras.getString("token").orEmpty()
                if (port !in 1..65535 || token.length < 32) return null

                ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putInt(KEY_PORT, port)
                    .putString(KEY_TOKEN, token)
                    .apply()

                Log.i(TAG, "Received authenticated built-in daemon endpoint (127.0.0.1:$port)")
                app?.shellBridge?.updateEndpoint(port, token)
                runCatching {
                    ctx.startForegroundService(Intent(ctx, BridgeForegroundService::class.java))
                }
                Bundle().apply { putBoolean("ok", true) }
            }

            "status" -> {
                val state = app?.uiState?.value
                Bundle().apply {
                    putBoolean("ok", state != null)
                    putBoolean("connected", state?.isConnected == true)
                    putString("transport", state?.transport?.name ?: "NONE")
                    putString("hotspot", state?.hotspotStatus?.name ?: "OFF")
                    putBoolean("bridge_ready", state?.backgroundBridgeReady == true)
                    putString("peer", state?.peerName ?: "")
                    putInt("activities", state?.activityFeed?.size ?: 0)
                }
            }

            "beam_test_file" -> {
                if (extras == null || app == null) return null
                val fileName = extras.getString("name").orEmpty().ifBlank { "continuity_verify.bin" }
                val contentType = extras.getString("mime").orEmpty().ifBlank { "application/octet-stream" }
                val b64 = extras.getString("data_b64").orEmpty()
                val sizeKb = extras.getInt("size_kb", 0)
                val bytes = if (b64.isNotEmpty()) {
                    runCatching { Base64.decode(b64, Base64.DEFAULT) }.getOrNull() ?: return null
                } else if (sizeKb in 1..2048) {
                    ByteArray(sizeKb * 1024) { idx -> ((idx * 31 + 17) and 0xFF).toByte() }
                } else {
                    return null
                }
                app.shareBytesOverLan(bytes, fileName, contentType)
                Bundle().apply {
                    putBoolean("ok", true)
                    putInt("bytes", bytes.size)
                    putString("name", fileName)
                }
            }

            else -> null
        }
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0

    companion object {
        private const val TAG = "ShellBridgeProvider"
        const val PREFS_NAME = "continuity_shell_daemon"
        const val KEY_PORT = "port"
        const val KEY_TOKEN = "token"
    }
}
