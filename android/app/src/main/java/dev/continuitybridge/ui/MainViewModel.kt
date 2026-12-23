package dev.continuitybridge.ui

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import android.provider.Settings
import android.webkit.MimeTypeMap
import androidx.lifecycle.AndroidViewModel
import dev.continuitybridge.ContinuityBridgeApp
import dev.continuitybridge.core.BridgeUiState
import dev.continuitybridge.service.BridgeForegroundService
import kotlinx.coroutines.flow.StateFlow

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val app: ContinuityBridgeApp = application as ContinuityBridgeApp
    val uiState: StateFlow<BridgeUiState> = app.uiState

    fun startBridge() {
        val intent = Intent(app, BridgeForegroundService::class.java)
        runCatching { app.startForegroundService(intent) }
        app.startBridgeLink()
    }

    fun startWifiOnlyBridge() {
        app.startBridgeLink()
    }

    fun toggleHotspot() = app.toggleHotspot()

    fun pushClipboardNow() = app.pushClipboardNow(forceResend = true)

    fun syncClipboardOnFocus() = app.syncClipboardOnFocus()

    fun setClipboardEnabled(enabled: Boolean) = app.setClipboardSyncEnabled(enabled)

    fun setOtpEnabled(enabled: Boolean) = app.setOtpSyncEnabled(enabled)

    fun setSoundEffectsEnabled(enabled: Boolean) = app.setSoundEffectsEnabled(enabled)

    fun showToast(message: String, isError: Boolean = false) = app.showToast(message, isError)

    fun refreshPermissions() = app.refreshSystemPermissions()

    fun openBluetoothSettings() {
        val intent = Intent(Settings.ACTION_BLUETOOTH_SETTINGS)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { app.startActivity(intent) }
    }

    fun openNotificationListenerSettings() {
        val intent = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { app.startActivity(intent) }
    }

    fun openBatteryOptimizationSettings() {
        val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
            .setData(Uri.parse("package:${app.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { app.startActivity(intent) }.onFailure {
            val fallback = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { app.startActivity(fallback) }
        }
    }

    fun copyToLocalClipboard(text: String) {
        val cm = app.getSystemService(ClipboardManager::class.java)
        cm?.setPrimaryClip(ClipData.newPlainText("Continuity", text))
        app.showToast("Copied to clipboard")
    }

    fun shareUriOverLan(uri: Uri) {
        runCatching {
            val resolver = app.contentResolver
            val bytes = resolver.openInputStream(uri)?.use { it.readBytes() } ?: run {
                app.showToast("Unable to read selected file", isError = true)
                return
            }
            val mime = resolver.getType(uri) ?: "application/octet-stream"
            val displayName = resolveDisplayName(uri, mime)
            app.shareBytesOverLan(bytes, displayName, mime)
        }.onFailure {
            app.showToast("File read failed: ${it.message ?: "unknown"}", isError = true)
        }
    }

    private fun resolveDisplayName(uri: Uri, mimeType: String): String {
        val queried = runCatching {
            app.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) cursor.getString(idx) else null
                } else {
                    null
                }
            }
        }.getOrNull()?.takeIf { it.isNotBlank() }

        if (queried != null) return queried

        val raw = uri.lastPathSegment?.substringAfterLast('/')?.replace(':', '_')
            ?.takeIf { it.isNotBlank() } ?: "continuity_handoff"
        val ext = MimeTypeMap.getSingleton().getExtensionFromMimeType(mimeType)
        return if (ext != null && !raw.contains('.')) "$raw.$ext" else raw
    }
}
