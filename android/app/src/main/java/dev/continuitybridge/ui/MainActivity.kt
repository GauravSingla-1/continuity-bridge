package dev.continuitybridge.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.continuitybridge.ui.theme.ContinuityBridgeTheme

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val btGranted = results[Manifest.permission.BLUETOOTH_CONNECT] == true ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
        if (btGranted) {
            viewModel.startBridge()
        } else {
            viewModel.startWifiOnlyBridge()
        }
    }

    private val filePickerLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        uri?.let { viewModel.shareUriOverLan(it) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        ensurePermissionsAndStart()
        handleIncomingShare(intent)

        setContent {
            ContinuityBridgeTheme {
                val state by viewModel.uiState.collectAsStateWithLifecycle()
                MainScreen(
                    state = state,
                    onPulseBeacon = {
                        viewModel.startBridge()
                        viewModel.showToast("Refreshed connection")
                    },
                    onToggleHotspot = { viewModel.toggleHotspot() },
                    onPushClipboard = { viewModel.pushClipboardNow() },
                    onToggleClipboard = { viewModel.setClipboardEnabled(it) },
                    onToggleOtp = { viewModel.setOtpEnabled(it) },
                    onToggleSounds = { viewModel.setSoundEffectsEnabled(it) },
                    onSendFileClick = { filePickerLauncher.launch(arrayOf("*/*")) },
                    onPairBluetooth = { viewModel.openBluetoothSettings() },
                    onOtpListenerAction = { viewModel.openNotificationListenerSettings() },
                    onBatteryAction = { viewModel.openBatteryOptimizationSettings() },
                    onCopyActivity = { viewModel.copyToLocalClipboard(it) },
                    onShowToast = { msg, isErr -> viewModel.showToast(msg, isErr) }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncomingShare(intent)
    }

    override fun onResume() {
        super.onResume()
        viewModel.refreshPermissions()
    }

    private fun handleIncomingShare(intent: Intent?) {
        if (intent?.action != Intent.ACTION_SEND) return
        val streamUri: Uri? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(Intent.EXTRA_STREAM)
        }
        if (streamUri != null) {
            viewModel.shareUriOverLan(streamUri)
            return
        }
        val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)?.takeIf { it.isNotBlank() }
        if (sharedText != null) {
            viewModel.copyToLocalClipboard(sharedText)
            viewModel.pushClipboardNow()
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            viewModel.syncClipboardOnFocus()
        }
    }

    private fun ensurePermissionsAndStart() {
        // Request only Nearby Devices (grouped by Android into 1 single permission dialog).
        // Foreground service runs silently on Android 13+ without nagging for POST_NOTIFICATIONS.
        val btPerms = arrayOf(
            Manifest.permission.BLUETOOTH_ADVERTISE,
            Manifest.permission.BLUETOOTH_CONNECT,
            Manifest.permission.BLUETOOTH_SCAN
        )
        val btGranted = btPerms.all {
            ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED
        }
        if (btGranted) {
            viewModel.startBridge()
        } else {
            // Start Wi-Fi link right away without triggering Android 14+ connectedDevice FGS SecurityException
            viewModel.startWifiOnlyBridge()
            permissionLauncher.launch(btPerms)
        }
    }
}
