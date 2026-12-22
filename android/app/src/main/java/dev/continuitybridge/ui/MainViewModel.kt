package dev.continuitybridge.ui

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.provider.Settings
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
        app.startForegroundService(intent)
    }

    fun toggleHotspot() = app.toggleHotspot()

    fun setClipboardEnabled(enabled: Boolean) = app.setClipboardSyncEnabled(enabled)

    fun setOtpEnabled(enabled: Boolean) = app.setOtpSyncEnabled(enabled)

    fun requestShizuku() = app.shizukuClient.requestPermission()

    fun refreshPermissions() = app.refreshSystemPermissions()

    fun openNotificationListenerSettings() {
        val intent = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        app.startActivity(intent)
    }

    fun openBatteryOptimizationSettings() {
        val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
            .setData(Uri.parse("package:${app.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { app.startActivity(intent) }
    }

    fun openShizukuApp() {
        val intent = app.packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")
            ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (intent != null) {
            app.startActivity(intent)
        }
    }

    fun copyToLocalClipboard(text: String) {
        val cm = app.getSystemService(ClipboardManager::class.java)
        cm?.setPrimaryClip(ClipData.newPlainText("ContinuityBridge", text))
    }

    fun shareUriOverLan(uri: Uri) {
        runCatching {
            val resolver = app.contentResolver
            val bytes = resolver.openInputStream(uri)?.use { it.readBytes() } ?: return
            val mime = resolver.getType(uri) ?: "application/octet-stream"
            val name = uri.lastPathSegment?.substringAfterLast('/') ?: "handoff_file"
            app.shareBytesOverLan(bytes, name, mime)
        }
    }
}
