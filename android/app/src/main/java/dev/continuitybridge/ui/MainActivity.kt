package dev.continuitybridge.ui

import android.content.Intent
import android.graphics.Color as AndroidColor
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.core.app.ActivityCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.continuitybridge.core.OnboardingConstants
import dev.continuitybridge.core.OnboardingStateMachine
import dev.continuitybridge.core.ReadinessAction
import dev.continuitybridge.ui.theme.ContinuityBridgeTheme

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()
    private val replayIntentTick = mutableIntStateOf(0)
    private var requestedBtPermissionOnce = false

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        viewModel.refreshPermissions()
        if (OnboardingStorage.hasBluetoothPermissions(this)) {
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

        val initialForceReplay = intent?.getBooleanExtra(OnboardingConstants.EXTRA_REPLAY_ONBOARDING, false) == true
        val initialShowOnboarding = OnboardingStorage.shouldShowOnLaunch(
            context = this,
            state = viewModel.uiState.value,
            forceShow = initialForceReplay
        )

        // Start link silently without popping an OS dialog over fresh-install Onboarding Step 1.
        startBridgeWithoutColdPrompt()
        handleIncomingShare(intent)

        setContent {
            val darkTheme = isSystemInDarkTheme()
            DisposableEffect(darkTheme) {
                enableEdgeToEdge(
                    statusBarStyle = if (darkTheme) {
                        SystemBarStyle.dark(AndroidColor.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
                    },
                    navigationBarStyle = if (darkTheme) {
                        SystemBarStyle.dark(AndroidColor.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT)
                    }
                )
                onDispose {}
            }

            ContinuityBridgeTheme(darkTheme = darkTheme) {
                val state by viewModel.uiState.collectAsStateWithLifecycle()
                var showOnboarding by rememberSaveable { mutableStateOf(initialShowOnboarding) }
                var isReplayOnboarding by rememberSaveable { mutableStateOf(initialForceReplay) }

                val replayTick = replayIntentTick.intValue
                LaunchedEffect(replayTick) {
                    if (replayTick > 0) {
                        isReplayOnboarding = true
                        showOnboarding = true
                    }
                }

                AnimatedContent(
                    targetState = showOnboarding,
                    transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(180)) },
                    label = "rootOnboardingSwitch"
                ) { onboardingActive ->
                    if (onboardingActive) {
                        OnboardingScreen(
                            state = state,
                            isReplay = isReplayOnboarding,
                            onBluetoothPermissionsGranted = {
                                viewModel.refreshPermissions()
                                viewModel.startBridge()
                            },
                            onPermissionsRefreshed = {
                                viewModel.refreshPermissions()
                                if (OnboardingStorage.hasBluetoothPermissions(this@MainActivity)) {
                                    viewModel.startBridge()
                                }
                            },
                            onPulseBeacon = { viewModel.pulseBeaconOrRefresh() },
                            onCompleted = {
                                showOnboarding = false
                                isReplayOnboarding = false
                                viewModel.refreshPermissions()
                                if (OnboardingStorage.hasBluetoothPermissions(this@MainActivity)) {
                                    viewModel.startBridge()
                                } else {
                                    viewModel.startWifiOnlyBridge()
                                }
                            },
                            onDismissReplay = if (isReplayOnboarding) {
                                {
                                    showOnboarding = false
                                    isReplayOnboarding = false
                                }
                            } else {
                                null
                            }
                        )
                    } else {
                        MainScreen(
                            state = state,
                            onPulseBeacon = { viewModel.pulseBeaconOrRefresh() },
                            onReadinessAction = { action -> handleReadinessAction(action) },
                            onToggleHotspot = { viewModel.toggleHotspot() },
                            onPushClipboard = { viewModel.pushClipboardNow() },
                            onToggleClipboard = { viewModel.setClipboardEnabled(it) },
                            onToggleNotifications = { viewModel.setNotificationSyncEnabled(it) },
                            onToggleOtp = { viewModel.setOtpEnabled(it) },
                            onToggleSounds = { viewModel.setSoundEffectsEnabled(it) },
                            onSendFileClick = { filePickerLauncher.launch(arrayOf("*/*")) },
                            onPairBluetooth = { viewModel.openBluetoothSettings() },
                            onOtpListenerAction = { viewModel.openNotificationListenerSettings() },
                            onBatteryAction = { viewModel.openBatteryOptimizationSettings() },
                            onReplaySetup = {
                                isReplayOnboarding = true
                                showOnboarding = true
                            },
                            onCopyActivity = { viewModel.copyToLocalClipboard(it) },
                            onShowToast = { msg, isErr -> viewModel.showToast(msg, isErr) }
                        )
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra(OnboardingConstants.EXTRA_REPLAY_ONBOARDING, false)) {
            replayIntentTick.intValue += 1
        }
        handleIncomingShare(intent)
    }

    override fun onResume() {
        super.onResume()
        viewModel.refreshPermissions()
        if (OnboardingStorage.hasBluetoothPermissions(this)) {
            viewModel.startBridge()
        }
    }

    private fun handleReadinessAction(action: ReadinessAction) {
        when (action) {
            ReadinessAction.OPEN_APP_SETTINGS -> {
                val requiredPerms = OnboardingStateMachine.requiredBluetoothPermissions(Build.VERSION.SDK_INT)
                val canRequestInApp = !OnboardingStorage.hasBluetoothPermissions(this) &&
                    (!requestedBtPermissionOnce || requiredPerms.any {
                        ActivityCompat.shouldShowRequestPermissionRationale(this, it)
                    })
                if (canRequestInApp) {
                    requestedBtPermissionOnce = true
                    permissionLauncher.launch(
                        OnboardingStateMachine.requiredRuntimePermissions(Build.VERSION.SDK_INT).toTypedArray()
                    )
                } else {
                    viewModel.openAppSettings()
                }
            }
            ReadinessAction.OPEN_CONNECTIVITY_SETTINGS -> viewModel.openConnectivitySettings()
            ReadinessAction.ENABLE_BLUETOOTH -> viewModel.enableBluetooth()
            ReadinessAction.ENABLE_WIFI -> viewModel.enableWifi()
            ReadinessAction.OPEN_NOTIFICATION_ACCESS -> viewModel.openNotificationListenerSettings()
            ReadinessAction.RESCAN -> viewModel.pulseBeaconOrRefresh()
            ReadinessAction.NONE -> Unit
        }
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
            viewModel.shareTextToMac(sharedText)
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            viewModel.syncClipboardOnFocus()
        }
    }

    private fun startBridgeWithoutColdPrompt() {
        if (OnboardingStorage.hasBluetoothPermissions(this)) {
            viewModel.startBridge()
        } else {
            viewModel.startWifiOnlyBridge()
        }
    }
}
