package dev.continuitybridge.ui

import android.Manifest
import android.app.Application
import android.bluetooth.BluetoothAdapter
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.provider.Settings
import android.webkit.MimeTypeMap
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.continuitybridge.ContinuityBridgeApp
import dev.continuitybridge.core.BridgeUiState
import dev.continuitybridge.service.BridgeForegroundService
import dev.continuitybridge.sync.OtpNotificationListener
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream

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

    fun pulseBeaconOrRefresh() {
        val state = uiState.value
        if (state.readiness.isBlocked) return
        if (state.bluetoothPermissionGranted) {
            startBridge()
        } else {
            startWifiOnlyBridge()
        }
        app.showToast(if (state.isConnected) "Refreshed Mac link" else "Pinging Mac…")
    }

    fun toggleHotspot() = app.toggleHotspot()

    /**
     * Attempts to push current clipboard text to Mac and returns true ONLY when a clip
     * was actually sent (never pulses false-positive success when paused, empty, or offline).
     */
    fun pushClipboardNow(): Boolean {
        app.pushClipboardNow(forceResend = true)
        val state = app.uiState.value
        return !state.toastIsError && state.toastMessage == "Clipboard sent to Mac"
    }

    fun syncClipboardOnFocus() = app.syncClipboardOnFocus()

    fun setClipboardEnabled(enabled: Boolean) = app.setClipboardSyncEnabled(enabled)

    fun setOtpEnabled(enabled: Boolean) = app.setOtpSyncEnabled(enabled)

    fun setNotificationSyncEnabled(enabled: Boolean) = app.setNotificationSyncEnabled(enabled)

    fun setSoundEffectsEnabled(enabled: Boolean) = app.setSoundEffectsEnabled(enabled)

    fun showToast(message: String, isError: Boolean = false) = app.showToast(message, isError)

    fun refreshPermissions() = app.refreshSystemPermissions()

    fun openAppSettings() {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", app.packageName, null)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        runCatching { app.startActivity(intent) }
    }

    fun openConnectivitySettings() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val panel = Intent(Settings.Panel.ACTION_INTERNET_CONNECTIVITY)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (panel.resolveActivity(app.packageManager) != null &&
                runCatching { app.startActivity(panel) }.isSuccess
            ) {
                return
            }
        }
        val fallback = Intent(Settings.ACTION_WIRELESS_SETTINGS)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { app.startActivity(fallback) }
            .onFailure { openBluetoothSettings() }
    }

    fun enableBluetooth() {
        val hasConnect = Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            ContextCompat.checkSelfPermission(
                app,
                Manifest.permission.BLUETOOTH_CONNECT
            ) == PackageManager.PERMISSION_GRANTED
        if (hasConnect) {
            val enableIntent = Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (enableIntent.resolveActivity(app.packageManager) != null &&
                runCatching { app.startActivity(enableIntent) }.isSuccess
            ) {
                return
            }
        }
        openBluetoothSettings()
    }

    fun enableWifi() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val wifiPanel = Intent(Settings.Panel.ACTION_WIFI)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (wifiPanel.resolveActivity(app.packageManager) != null &&
                runCatching { app.startActivity(wifiPanel) }.isSuccess
            ) {
                return
            }
            val netPanel = Intent(Settings.Panel.ACTION_INTERNET_CONNECTIVITY)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (netPanel.resolveActivity(app.packageManager) != null &&
                runCatching { app.startActivity(netPanel) }.isSuccess
            ) {
                return
            }
        }
        runCatching {
            app.startActivity(
                Intent(Settings.ACTION_WIFI_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }

    fun openBluetoothSettings() {
        val intent = Intent(Settings.ACTION_BLUETOOTH_SETTINGS)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { app.startActivity(intent) }
    }

    fun openNotificationListenerSettings() {
        val componentName = ComponentName(app, OtpNotificationListener::class.java).flattenToString()
        val highlightArgs = Bundle().apply {
            putString(":settings:fragment_args_key", componentName)
        }
        val highlighted = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).apply {
            putExtra(":settings:fragment_args_key", componentName)
            putExtra(":settings:show_fragment_args", highlightArgs)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (runCatching { app.startActivity(highlighted) }.isSuccess) return

        val fallback = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { app.startActivity(fallback) }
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

    /**
     * Handles Android ACTION_SEND text shares cleanly without double-sending via native clipboard listener.
     */
    fun shareTextToMac(text: String) {
        val cm = app.getSystemService(ClipboardManager::class.java)
        val state = app.uiState.value
        if (!state.isConnected) {
            cm?.setPrimaryClip(ClipData.newPlainText("Continuity", text))
            app.showToast("Open Continuity on your Mac first", isError = true)
            return
        }
        if (!state.clipboardSyncEnabled) {
            cm?.setPrimaryClip(ClipData.newPlainText("Continuity", text))
            app.showToast("Universal Clipboard is paused", isError = true)
            return
        }
        // Record hash & send once BEFORE writing to local clipboard so nativeListener deduplicates cleanly.
        app.clipboardBridge.handleLocalClipChanged(text)
        cm?.setPrimaryClip(ClipData.newPlainText("Continuity", text))
        app.showToast("Sent to Mac")
    }

    fun shareUriOverLan(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val resolver = app.contentResolver
                val queriedSize = queryDisplaySize(uri)
                if (queriedSize != null && queriedSize > MAX_HANDOFF_BYTES) {
                    app.showToast("File too large (max 50 MB)", isError = true)
                    return@launch
                }

                val inputStream = resolver.openInputStream(uri) ?: run {
                    app.showToast("Unable to read selected file", isError = true)
                    return@launch
                }
                val bytes = inputStream.use { stream ->
                    readBoundedBytes(stream, MAX_HANDOFF_BYTES)
                } ?: run {
                    app.showToast("File too large (max 50 MB)", isError = true)
                    return@launch
                }

                val mime = resolver.getType(uri) ?: "application/octet-stream"
                val displayName = resolveDisplayName(uri, mime)
                app.shareBytesOverLan(bytes, displayName, mime)
            }.onFailure {
                app.showToast("File read failed: ${it.message ?: "unknown"}", isError = true)
            }
        }
    }

    private fun queryDisplaySize(uri: Uri): Long? = runCatching {
        app.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val idx = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (idx >= 0 && !cursor.isNull(idx)) cursor.getLong(idx) else null
            } else {
                null
            }
        }
    }.getOrNull()

    private fun readBoundedBytes(stream: java.io.InputStream, maxBytes: Long): ByteArray? {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        var total = 0L
        while (true) {
            val read = stream.read(buffer)
            if (read == -1) break
            total += read
            if (total > maxBytes) return null
            output.write(buffer, 0, read)
        }
        return output.toByteArray()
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

    companion object {
        private const val MAX_HANDOFF_BYTES = 50L * 1024L * 1024L
    }
}
