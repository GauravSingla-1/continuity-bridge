package dev.continuitybridge.ui

import android.Manifest
import android.companion.AssociationRequest
import android.companion.BluetoothLeDeviceFilter
import android.companion.CompanionDeviceManager
import android.content.IntentSender
import android.os.Build
import android.os.Bundle
import android.os.ParcelUuid
import android.bluetooth.le.ScanFilter
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.continuitybridge.ContinuityBridgeApp
import dev.continuitybridge.core.ProtocolConstants
import dev.continuitybridge.core.ShizukuHealth
import dev.continuitybridge.ui.theme.ContinuityBridgeTheme

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        if (results.values.any { it }) {
            viewModel.startBridge()
        }
    }

    private val filePickerLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        uri?.let { viewModel.shareUriOverLan(it) }
    }

    private val companionLauncher = registerForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            (application as? ContinuityBridgeApp)?.setCompanionAssociated(true)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        requestRuntimePermissions()

        setContent {
            ContinuityBridgeTheme {
                val state by viewModel.uiState.collectAsStateWithLifecycle()
                MainScreen(
                    state = state,
                    onStartBridge = {
                        requestRuntimePermissions()
                        viewModel.startBridge()
                    },
                    onToggleHotspot = { viewModel.toggleHotspot() },
                    onToggleClipboard = { viewModel.setClipboardEnabled(it) },
                    onToggleOtp = { viewModel.setOtpEnabled(it) },
                    onSendFileClick = { filePickerLauncher.launch(arrayOf("*/*")) },
                    onPairCompanion = { launchCompanionAssociation() },
                    onShizukuAction = {
                        when (state.shizukuHealth) {
                            ShizukuHealth.PERMISSION_NEEDED -> viewModel.requestShizuku()
                            ShizukuHealth.UNAVAILABLE -> viewModel.openShizukuApp()
                            ShizukuHealth.READY -> viewModel.refreshPermissions()
                        }
                    },
                    onOtpListenerAction = { viewModel.openNotificationListenerSettings() },
                    onBatteryAction = { viewModel.openBatteryOptimizationSettings() },
                    onCopyActivity = { viewModel.copyToLocalClipboard(it) }
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.refreshPermissions()
    }

    private fun requestRuntimePermissions() {
        val perms = buildList {
            add(Manifest.permission.BLUETOOTH_ADVERTISE)
            add(Manifest.permission.BLUETOOTH_CONNECT)
            add(Manifest.permission.BLUETOOTH_SCAN)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        permissionLauncher.launch(perms.toTypedArray())
    }

    private fun launchCompanionAssociation() {
        val cdm = getSystemService(CompanionDeviceManager::class.java) ?: return
        val filter = BluetoothLeDeviceFilter.Builder()
            .setScanFilter(
                ScanFilter.Builder()
                    .setServiceUuid(ParcelUuid(ProtocolConstants.SERVICE_UUID))
                    .build()
            )
            .build()
        val request = AssociationRequest.Builder()
            .addDeviceFilter(filter)
            .build()

        cdm.associate(
            request,
            mainExecutor,
            object : CompanionDeviceManager.Callback() {
                override fun onAssociationPending(intentSender: IntentSender) {
                    companionLauncher.launch(IntentSenderRequest.Builder(intentSender).build())
                }

                override fun onFailure(error: CharSequence?) {
                    // Handled gracefully in UI
                }
            }
        )
    }
}
