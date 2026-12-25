package dev.continuitybridge.ui

import android.Manifest
import android.app.Activity
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.BluetoothDisabled
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import dev.continuitybridge.core.BridgeUiState
import dev.continuitybridge.core.OnboardingConstants
import dev.continuitybridge.core.OnboardingEvent
import dev.continuitybridge.core.OnboardingPresentation
import dev.continuitybridge.core.OnboardingSessionState
import dev.continuitybridge.core.OnboardingSnapshot
import dev.continuitybridge.core.OnboardingStateMachine
import dev.continuitybridge.core.OnboardingStep
import dev.continuitybridge.core.Step1CtaAction
import dev.continuitybridge.core.Step1PermissionOutcome
import dev.continuitybridge.core.Step3ReadinessKind
import dev.continuitybridge.sync.OtpNotificationListener
import dev.continuitybridge.ui.components.MotionTokens
import dev.continuitybridge.ui.components.TactileEngine
import dev.continuitybridge.ui.components.rememberReducedMotion
import dev.continuitybridge.ui.components.rememberTactileEngine
import dev.continuitybridge.ui.theme.GlassPalette
import dev.continuitybridge.ui.theme.LocalGlassPalette
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Lightweight Android persistence helper for onboarding completion & pairing history.
 * Used cleanly by MainActivity / MainScreen alongside [OnboardingStateMachine.shouldShowOnboarding].
 */
object OnboardingStorage {
    fun isCompleted(context: Context): Boolean =
        context.getSharedPreferences(OnboardingConstants.PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(OnboardingConstants.KEY_ONBOARDING_COMPLETED, false)

    fun markCompleted(context: Context) {
        context.getSharedPreferences(OnboardingConstants.PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(OnboardingConstants.KEY_ONBOARDING_COMPLETED, true)
            .apply()
    }

    fun hasPairedBefore(context: Context): Boolean =
        context.getSharedPreferences(OnboardingConstants.PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(OnboardingConstants.KEY_HAS_PAIRED_BEFORE, false)

    fun markPairedBefore(context: Context) {
        context.getSharedPreferences(OnboardingConstants.PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(OnboardingConstants.KEY_HAS_PAIRED_BEFORE, true)
            .apply()
    }

    fun resetForReplay(context: Context) {
        context.getSharedPreferences(OnboardingConstants.PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(OnboardingConstants.KEY_ONBOARDING_COMPLETED, false)
            .apply()
    }

    fun hasBluetoothPermissions(context: Context): Boolean =
        OnboardingStateMachine.requiredBluetoothPermissions(Build.VERSION.SDK_INT).all { perm ->
            ContextCompat.checkSelfPermission(context, perm) == PackageManager.PERMISSION_GRANTED
        }

    fun hasPostNotificationsPermission(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED

    /**
     * Checks Notification Access robustly against BOTH NotificationManagerCompat package list
     * and Settings.Secure long+short component forms (prevents false negatives on release builds).
     */
    fun hasNotificationAccess(context: Context): Boolean {
        val compatGranted = runCatching {
            NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)
        }.getOrDefault(false)
        if (compatGranted) return true

        val enabledListeners = runCatching {
            Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners").orEmpty()
        }.getOrDefault("")
        val comp = ComponentName(context, OtpNotificationListener::class.java)
        return enabledListeners.contains(comp.flattenToString()) ||
            enabledListeners.contains(comp.flattenToShortString())
    }

    fun isBluetoothEnabled(context: Context): Boolean = runCatching {
        context.getSystemService(BluetoothManager::class.java)?.adapter?.isEnabled == true
    }.getOrDefault(false)

    fun isWifiEnabled(context: Context): Boolean = runCatching {
        context.applicationContext.getSystemService(WifiManager::class.java)?.isWifiEnabled == true
    }.getOrDefault(false)

    fun buildLiveSnapshot(
        context: Context,
        state: BridgeUiState,
        forceShow: Boolean = false
    ): OnboardingSnapshot {
        val paired = hasPairedBefore(context) || state.isConnected || !state.peerName.isNullOrBlank()
        if (state.isConnected && !hasPairedBefore(context)) {
            markPairedBefore(context)
        }
        return OnboardingSnapshot(
            onboardingCompleted = isCompleted(context),
            hasPairedBefore = paired,
            bluetoothPermissionsGranted = hasBluetoothPermissions(context),
            postNotificationsGranted = hasPostNotificationsPermission(context),
            notificationAccessGranted = hasNotificationAccess(context) || state.notificationListenerEnabled,
            bluetoothOn = isBluetoothEnabled(context),
            wifiOn = isWifiEnabled(context),
            isConnected = state.isConnected,
            bleConnected = state.bleConnected,
            wifiConnected = state.wifiConnected,
            hotspotStatus = state.hotspotStatus,
            peerName = state.peerName,
            sdkInt = Build.VERSION.SDK_INT,
            forceShow = forceShow
        )
    }

    fun shouldShowOnLaunch(
        context: Context,
        state: BridgeUiState,
        forceShow: Boolean = false
    ): Boolean = OnboardingStateMachine.shouldShowOnboarding(
        buildLiveSnapshot(context = context, state = state, forceShow = forceShow)
    )
}

/**
 * Tactile, Apple-Studio 3-step mobile onboarding experience for Continuity.
 *
 * Physical metaphor: a magnetic smoked-rose / blush-porcelain glass docking clasp whose
 * interlocking Mac & Phone rings draw closer with each step until they snap into a live Mint lock.
 *
 * - Supports both Smoked Rose Dark and Blush Porcelain Light (`LocalGlassPalette.current`) with WCAG AA >= 4.5:1.
 * - Zero jargon, zero emojis, zero dead buttons, zero traps.
 * - Uses `rememberSaveable` so rotation or system Dark/Light mode flips preserve the user's current step.
 * - Live `ON_RESUME` permission detection + live Bluetooth/Wi-Fi BroadcastReceiver on Step 3.
 */
@Composable
fun OnboardingScreen(
    state: BridgeUiState,
    isReplay: Boolean = false,
    onBluetoothPermissionsGranted: () -> Unit,
    onPermissionsRefreshed: () -> Unit,
    onPulseBeacon: () -> Unit,
    onCompleted: () -> Unit,
    onDismissReplay: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val palette = LocalGlassPalette.current
    val reducedMotion = rememberReducedMotion()
    val tactile = rememberTactileEngine(soundEnabled = state.soundEffectsEnabled)
    val lifecycleOwner = LocalLifecycleOwner.current
    val lifecycleState by lifecycleOwner.lifecycle.currentStateAsState()
    val isActiveOnScreen = lifecycleState.isAtLeast(Lifecycle.State.STARTED)

    // High-contrast semantic accents guaranteed >= 5.3:1 in both Light & Dark palettes
    val roseAccent = palette.roseAccent
    val mintAccent = if (palette.isDark) palette.signalMint else Color(0xFF0E693F)
    val amberAccent = if (palette.isDark) palette.safetyOrange else Color(0xFF9E3C04)
    val cyanAccent = palette.signalCyan

    var liveBtPerms by remember { mutableStateOf(OnboardingStorage.hasBluetoothPermissions(context)) }
    var livePostNotifPerms by remember { mutableStateOf(OnboardingStorage.hasPostNotificationsPermission(context)) }
    var liveNotifAccess by remember { mutableStateOf(OnboardingStorage.hasNotificationAccess(context) || state.notificationListenerEnabled) }
    var liveBtOn by remember { mutableStateOf(OnboardingStorage.isBluetoothEnabled(context)) }
    var liveWifiOn by remember { mutableStateOf(OnboardingStorage.isWifiEnabled(context)) }

    fun refreshLiveHardwareAndPerms() {
        liveBtPerms = OnboardingStorage.hasBluetoothPermissions(context)
        livePostNotifPerms = OnboardingStorage.hasPostNotificationsPermission(context)
        liveNotifAccess = OnboardingStorage.hasNotificationAccess(context)
        liveBtOn = OnboardingStorage.isBluetoothEnabled(context)
        liveWifiOn = OnboardingStorage.isWifiEnabled(context)
        onPermissionsRefreshed()
    }

    val snapshot = OnboardingSnapshot(
        onboardingCompleted = OnboardingStorage.isCompleted(context),
        hasPairedBefore = OnboardingStorage.hasPairedBefore(context) || state.isConnected || !state.peerName.isNullOrBlank(),
        bluetoothPermissionsGranted = liveBtPerms,
        postNotificationsGranted = livePostNotifPerms,
        notificationAccessGranted = liveNotifAccess || state.notificationListenerEnabled,
        bluetoothOn = liveBtOn,
        wifiOn = liveWifiOn,
        isConnected = state.isConnected,
        bleConnected = state.bleConnected,
        wifiConnected = state.wifiConnected,
        hotspotStatus = state.hotspotStatus,
        peerName = state.peerName,
        sdkInt = Build.VERSION.SDK_INT,
        forceShow = isReplay
    )

    var session by rememberSaveable(isReplay, stateSaver = OnboardingSessionSaver) {
        mutableStateOf(OnboardingStateMachine.createSession(snapshot))
    }

    // Keep local live radio state synchronized with real OS hardware whenever BridgeUiState updates
    LaunchedEffect(state.bluetoothOn, state.wifiOn) {
        liveBtOn = OnboardingStorage.isBluetoothEnabled(context)
        liveWifiOn = OnboardingStorage.isWifiEnabled(context)
    }

    // Reconcile state machine whenever live snapshot changes (ON_RESUME, Quick Settings toggle, Mac links live)
    LaunchedEffect(
        snapshot.bluetoothPermissionsGranted,
        snapshot.postNotificationsGranted,
        snapshot.notificationAccessGranted,
        snapshot.bluetoothOn,
        snapshot.wifiOn,
        snapshot.isConnected,
        snapshot.bleConnected,
        snapshot.wifiConnected,
        snapshot.peerName
    ) {
        if (snapshot.isConnected) {
            OnboardingStorage.markPairedBefore(context)
        }
        val wasBtGranted = session.step1Outcome == Step1PermissionOutcome.GRANTED
        session = OnboardingStateMachine.reduce(
            state = session,
            event = OnboardingEvent.SnapshotUpdated(snapshot),
            snapshot = snapshot
        )
        if (!wasBtGranted && snapshot.bluetoothPermissionsGranted) {
            onBluetoothPermissionsGranted()
        }
    }

    // Live ON_RESUME permission & radio detection (user returns from Android Settings via Back)
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                refreshLiveHardwareAndPerms()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // Live Quick Settings Bluetooth & Wi-Fi BroadcastReceiver (updates Step 3 without leaving the app!)
    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                when (intent?.action) {
                    BluetoothAdapter.ACTION_STATE_CHANGED -> {
                        val btState = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)
                        if (btState == BluetoothAdapter.STATE_ON || btState == BluetoothAdapter.STATE_OFF) {
                            liveBtOn = btState == BluetoothAdapter.STATE_ON
                        }
                    }
                    WifiManager.WIFI_STATE_CHANGED_ACTION -> {
                        val wifiState = intent.getIntExtra(WifiManager.EXTRA_WIFI_STATE, WifiManager.WIFI_STATE_UNKNOWN)
                        if (wifiState == WifiManager.WIFI_STATE_ENABLED || wifiState == WifiManager.WIFI_STATE_DISABLED) {
                            liveWifiOn = wifiState == WifiManager.WIFI_STATE_ENABLED
                        }
                    }
                }
            }
        }
        val filter = IntentFilter().apply {
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
            addAction(WifiManager.WIFI_STATE_CHANGED_ACTION)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            context.registerReceiver(receiver, filter)
        }
        onDispose { runCatching { context.unregisterReceiver(receiver) } }
    }

    val presentation = remember(session, snapshot) {
        OnboardingStateMachine.present(session, snapshot)
    }

    // Single-batch runtime permission launcher for Step 1 (zero leaving the app!)
    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val requiredBt = OnboardingStateMachine.requiredBluetoothPermissions(Build.VERSION.SDK_INT)
        val btGranted = requiredBt.all { perm ->
            results[perm] == true ||
                ContextCompat.checkSelfPermission(context, perm) == PackageManager.PERMISSION_GRANTED
        }
        val postNotifGranted = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            results[Manifest.permission.POST_NOTIFICATIONS] == true ||
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED

        val activity = context.findHostActivity()
        val showRationale = activity != null && requiredBt.any { perm ->
            ContextCompat.checkSelfPermission(context, perm) != PackageManager.PERMISSION_GRANTED &&
                ActivityCompat.shouldShowRequestPermissionRationale(activity, perm)
        }

        liveBtPerms = btGranted
        livePostNotifPerms = postNotifGranted

        session = OnboardingStateMachine.reduce(
            state = session,
            event = OnboardingEvent.PermissionsResult(
                bluetoothGranted = btGranted,
                postNotificationsGranted = postNotifGranted,
                shouldShowBluetoothRationale = showRationale
            ),
            snapshot = snapshot.copy(
                bluetoothPermissionsGranted = btGranted,
                postNotificationsGranted = postNotifGranted
            )
        )

        if (btGranted) {
            tactile.confirm()
            onBluetoothPermissionsGranted()
        } else {
            tactile.reject()
        }
        onPermissionsRefreshed()
    }

    // Step 1 & Step 2 reward checkmark + smooth auto-advance
    LaunchedEffect(presentation.pendingAutoAdvanceTarget) {
        val target = presentation.pendingAutoAdvanceTarget ?: return@LaunchedEffect
        tactile.confirm()
        delay(if (reducedMotion) 260L else OnboardingConstants.AUTO_ADVANCE_DELAY_MS)
        if (session.pendingAutoAdvanceTarget == target) {
            session = OnboardingStateMachine.reduce(
                state = session,
                event = OnboardingEvent.AdvanceAfterReward,
                snapshot = snapshot
            )
        }
    }

    // Step 3 live Mac link celebration -> auto-completes into Home on first-run
    LaunchedEffect(presentation.autoCompleteOnLinkPending) {
        if (!presentation.autoCompleteOnLinkPending) return@LaunchedEffect
        tactile.confirm()
        delay(if (reducedMotion) 450L else OnboardingConstants.LINK_CELEBRATION_AUTO_COMPLETE_MS)
        if (session.autoCompleteOnLinkPending && !session.completed) {
            OnboardingStorage.markCompleted(context)
            session = OnboardingStateMachine.reduce(
                state = session,
                event = OnboardingEvent.CompleteOnboarding,
                snapshot = snapshot
            )
            onCompleted()
        }
    }

    BackHandler(enabled = presentation.canGoBack || (isReplay && onDismissReplay != null)) {
        tactile.tick()
        if (presentation.canGoBack) {
            session = OnboardingStateMachine.reduce(session, OnboardingEvent.GoBackStep, snapshot)
        } else if (isReplay) {
            onDismissReplay?.invoke()
        }
    }

    // Adaptive ambient canvas palette morphing cleanly across steps & live radio state
    val stepAccentTarget = when (presentation.step) {
        OnboardingStep.NEARBY_AND_ALERTS -> if (presentation.step1RewardVisible) mintAccent else roseAccent
        OnboardingStep.NOTIFICATION_ACCESS -> if (presentation.step2RewardVisible) mintAccent else roseAccent
        OnboardingStep.READY_TO_LINK -> when (presentation.step3Kind) {
            Step3ReadinessKind.LINKED -> mintAccent
            Step3ReadinessKind.BLUETOOTH_PERMISSION_MISSING,
            Step3ReadinessKind.RADIOS_OFF,
            Step3ReadinessKind.BLUETOOTH_OFF,
            Step3ReadinessKind.WIFI_OFF -> amberAccent
            Step3ReadinessKind.READY_WAITING_FOR_MAC -> cyanAccent
        }
    }
    val heroAccent by animateColorAsState(
        targetValue = stepAccentTarget,
        animationSpec = tween(620),
        label = "onboardingHeroAccent"
    )

    val canvasTopTarget = when {
        presentation.step == OnboardingStep.READY_TO_LINK && presentation.step3Kind == Step3ReadinessKind.LINKED ->
            palette.canvasBeaming
        presentation.step1RewardVisible && presentation.step == OnboardingStep.NEARBY_AND_ALERTS ->
            palette.canvasBeaming
        presentation.step2RewardVisible && presentation.step == OnboardingStep.NOTIFICATION_ACCESS ->
            palette.canvasBeaming
        presentation.step == OnboardingStep.NOTIFICATION_ACCESS ->
            palette.canvasLinked
        else -> palette.canvasStandby
    }
    val canvasTop by animateColorAsState(
        targetValue = canvasTopTarget,
        animationSpec = tween(680),
        label = "onboardingCanvasTop"
    )
    val canvasBottom = if (palette.isDark) Color(0xFF0C090C) else palette.canvasStandby

    fun finishOnboarding() {
        tactile.confirm()
        OnboardingStorage.markCompleted(context)
        session = OnboardingStateMachine.reduce(session, OnboardingEvent.CompleteOnboarding, snapshot)
        onCompleted()
    }

    fun triggerStep1PrimaryAction() {
        when (presentation.step1CtaAction) {
            Step1CtaAction.REQUEST_PERMISSIONS -> {
                tactile.confirm()
                val perms = OnboardingStateMachine.requiredRuntimePermissions(Build.VERSION.SDK_INT).toTypedArray()
                permissionLauncher.launch(perms)
            }
            Step1CtaAction.OPEN_APP_SETTINGS -> {
                tactile.confirm()
                launchAppSettings(context)
            }
            Step1CtaAction.CONTINUE -> {
                tactile.confirm()
                session = OnboardingStateMachine.reduce(session, OnboardingEvent.ContinueStep, snapshot)
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(canvasTop, canvasBottom)))
    ) {
        // Consistent single top-center warm studio backlight
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        heroAccent.copy(alpha = if (palette.isDark) 0.17f else 0.11f),
                        Color.Transparent
                    ),
                    center = Offset(size.width * 0.5f, size.height * 0.25f),
                    radius = size.width * 0.78f
                ),
                radius = size.width * 0.78f,
                center = Offset(size.width * 0.5f, size.height * 0.25f)
            )
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 22.dp, vertical = 12.dp)
        ) {
            // 1. Top Navigation & Pill Progress Bar
            OnboardingTopBar(
                presentation = presentation,
                accent = heroAccent,
                mintAccent = mintAccent,
                palette = palette,
                reducedMotion = reducedMotion,
                tactile = tactile,
                onBack = {
                    if (presentation.canGoBack) {
                        session = OnboardingStateMachine.reduce(session, OnboardingEvent.GoBackStep, snapshot)
                    } else if (isReplay) {
                        onDismissReplay?.invoke()
                    }
                },
                showCloseInReplay = isReplay && !presentation.canGoBack && onDismissReplay != null
            )

            // 2. Center Animated Stage (scrollable on compact screens / large font scales, centered otherwise)
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                AnimatedContent(
                    targetState = presentation.step,
                    transitionSpec = {
                        if (reducedMotion) {
                            fadeIn(tween(180)) togetherWith fadeOut(tween(160))
                        } else if (targetState.stepNumber >= initialState.stepNumber) {
                            (slideInHorizontally(MotionTokens.smooth()) { it / 2 } + fadeIn(tween(220))) togetherWith
                                (slideOutHorizontally(MotionTokens.smooth()) { -it / 3 } + fadeOut(tween(160)))
                        } else {
                            (slideInHorizontally(MotionTokens.smooth()) { -it / 2 } + fadeIn(tween(220))) togetherWith
                                (slideOutHorizontally(MotionTokens.smooth()) { it / 3 } + fadeOut(tween(160)))
                        }
                    },
                    label = "onboardingStepContent"
                ) { activeStep ->
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(vertical = 12.dp)
                    ) {
                        when (activeStep) {
                            OnboardingStep.NEARBY_AND_ALERTS -> Step1NearbyContent(
                                presentation = presentation,
                                accent = heroAccent,
                                mintAccent = mintAccent,
                                amberAccent = amberAccent,
                                palette = palette,
                                isActiveOnScreen = isActiveOnScreen,
                                reducedMotion = reducedMotion,
                                tactile = tactile,
                                onTriggerPrimary = ::triggerStep1PrimaryAction
                            )
                            OnboardingStep.NOTIFICATION_ACCESS -> Step2NotificationsContent(
                                presentation = presentation,
                                accent = heroAccent,
                                mintAccent = mintAccent,
                                amberAccent = amberAccent,
                                palette = palette,
                                isActiveOnScreen = isActiveOnScreen,
                                reducedMotion = reducedMotion,
                                tactile = tactile,
                                onToggleRestrictedHelp = {
                                    tactile.tick()
                                    session = OnboardingStateMachine.reduce(
                                        session,
                                        OnboardingEvent.ToggleRestrictedHelp,
                                        snapshot
                                    )
                                },
                                onOpenAppInfo = {
                                    tactile.confirm()
                                    launchAppSettings(context)
                                }
                            )
                            OnboardingStep.READY_TO_LINK -> Step3ReadyContent(
                                presentation = presentation,
                                bluetoothOn = snapshot.bluetoothOn,
                                wifiReady = !presentation.step3ShowWifiFix,
                                hotspotActive = presentation.step3HotspotActive,
                                accent = heroAccent,
                                mintAccent = mintAccent,
                                amberAccent = amberAccent,
                                palette = palette,
                                isActiveOnScreen = isActiveOnScreen,
                                reducedMotion = reducedMotion,
                                onOpenAppSettings = {
                                    tactile.confirm()
                                    launchAppSettings(context)
                                },
                                onTurnOnBluetooth = {
                                    tactile.confirm()
                                    launchEnableBluetooth(context)
                                },
                                onTurnOnWifi = {
                                    tactile.confirm()
                                    launchEnableWifi(context)
                                },
                                onPulseBeacon = {
                                    tactile.confirm()
                                    onPulseBeacon()
                                }
                            )
                        }
                    }
                }
            }

            // 3. Pinned Bottom Tactile Action Dock
            Spacer(Modifier.height(10.dp))
            OnboardingBottomDock(
                presentation = presentation,
                roseAccent = roseAccent,
                mintAccent = mintAccent,
                amberAccent = amberAccent,
                palette = palette,
                reducedMotion = reducedMotion,
                tactile = tactile,
                onPrimaryClick = {
                    when (presentation.step) {
                        OnboardingStep.NEARBY_AND_ALERTS -> triggerStep1PrimaryAction()
                        OnboardingStep.NOTIFICATION_ACCESS -> {
                            if (presentation.step2Granted) {
                                tactile.confirm()
                                session = OnboardingStateMachine.reduce(
                                    session,
                                    OnboardingEvent.ContinueStep,
                                    snapshot
                                )
                            } else {
                                tactile.confirm()
                                launchNotificationListenerSettings(context)
                            }
                        }
                        OnboardingStep.READY_TO_LINK -> finishOnboarding()
                    }
                },
                onSecondarySkipClick = {
                    tactile.tick()
                    session = OnboardingStateMachine.reduce(session, OnboardingEvent.SkipStep, snapshot)
                }
            )
            Spacer(Modifier.height(6.dp))
        }
    }
}

// MARK: - Top Navigation & Animated Pill Dots

@Composable
private fun OnboardingTopBar(
    presentation: OnboardingPresentation,
    accent: Color,
    mintAccent: Color,
    palette: GlassPalette,
    reducedMotion: Boolean,
    tactile: TactileEngine,
    onBack: () -> Unit,
    showCloseInReplay: Boolean
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
    ) {
        // Left: Back or Replay Close (48dp hit target, invisible spacer when Step 1 fresh)
        Box(
            contentAlignment = Alignment.CenterStart,
            modifier = Modifier.width(84.dp)
        ) {
            if (presentation.canGoBack || showCloseInReplay) {
                val interaction = remember { MutableInteractionSource() }
                val pressed by interaction.collectIsPressedAsState()
                val scale by animateFloatAsState(
                    targetValue = if (pressed && !reducedMotion) 0.92f else 1f,
                    animationSpec = MotionTokens.snappy(),
                    label = "topBackScale"
                )
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .scale(scale)
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(palette.plate)
                        .border(1.dp, palette.rimHighlight, CircleShape)
                        .semantics {
                            contentDescription = if (showCloseInReplay) "Close setup" else "Previous step"
                            role = Role.Button
                        }
                        .clickable(interactionSource = interaction, indication = null) {
                            tactile.tick()
                            onBack()
                        }
                ) {
                    Icon(
                        imageVector = if (showCloseInReplay) Icons.Rounded.Close else Icons.AutoMirrored.Rounded.KeyboardArrowLeft,
                        contentDescription = null,
                        tint = palette.inkPrimary,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }

        // Center: Tactile Step Pill Dots + Micro Step Label
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.weight(1f)
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(7.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OnboardingStep.entries.forEach { step ->
                    val isCurrent = step == presentation.step
                    val isDone = step.stepNumber < presentation.step.stepNumber
                    val pillWidth by animateDpAsState(
                        targetValue = if (isCurrent) 28.dp else 8.dp,
                        animationSpec = MotionTokens.snappy(),
                        label = "dotW_${step.stepNumber}"
                    )
                    val pillColor by animateColorAsState(
                        targetValue = when {
                            isCurrent -> accent
                            isDone -> mintAccent
                            else -> palette.inkTertiary.copy(alpha = 0.35f)
                        },
                        animationSpec = tween(260),
                        label = "dotColor_${step.stepNumber}"
                    )
                    Box(
                        modifier = Modifier
                            .height(6.dp)
                            .width(pillWidth)
                            .clip(CircleShape)
                            .background(pillColor)
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
            Text(
                text = presentation.stepIndicatorLabel.uppercase(),
                style = MaterialTheme.typography.labelSmall,
                color = palette.inkSecondary
            )
        }

        // Right: Symmetric visual balance spacer (single calm "Skip for now" lives in the bottom dock)
        Spacer(modifier = Modifier.width(84.dp))
    }
}

// MARK: - Step 1: Welcome + Nearby & Alerts (Interactive Magnetic Docking Clasp)

@Composable
private fun Step1NearbyContent(
    presentation: OnboardingPresentation,
    accent: Color,
    mintAccent: Color,
    amberAccent: Color,
    palette: GlassPalette,
    isActiveOnScreen: Boolean,
    reducedMotion: Boolean,
    tactile: TactileEngine,
    onTriggerPrimary: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val maxPullPx = with(density) { 36.dp.toPx() }
    val pullProgress = remember { Animatable(0f) }
    val rewardRipple = remember { Animatable(0f) }
    var crossedDetent by remember { mutableStateOf(false) }

    LaunchedEffect(presentation.step1RewardVisible) {
        if (presentation.step1RewardVisible && !reducedMotion) {
            rewardRipple.snapTo(0.01f)
            rewardRipple.animateTo(1f, tween(620, easing = FastOutSlowInEasing))
            rewardRipple.snapTo(0f)
        }
    }

    val breathe = if (!reducedMotion && isActiveOnScreen && !presentation.step1RewardVisible) {
        val inf = rememberInfiniteTransition(label = "claspBreathe")
        inf.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(2400, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "breatheVal"
        ).value
    } else {
        0.5f
    }

    // Physical Metaphor: Sculpted Warm Glass Docking Dish holding the canonical interlocking rings.
    // Dragging horizontally draws the two rings magnetically closer; release past detent triggers Allow!
    val lockBlend by animateFloatAsState(
        targetValue = if (presentation.step1RewardVisible) 1f else pullProgress.value,
        animationSpec = MotionTokens.playful(),
        label = "ringLockBlend"
    )

    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(176.dp)
            .semantics {
                contentDescription = "Continuity interlocking rings clasp. Tap or slide to connect with your Mac."
                role = Role.Button
            }
            .pointerInput(presentation.step1RewardVisible, maxPullPx) {
                if (presentation.step1RewardVisible) return@pointerInput
                detectHorizontalDragGestures(
                    onDragStart = {
                        crossedDetent = false
                        tactile.tick()
                    },
                    onHorizontalDrag = { change, dragAmount ->
                        change.consume()
                        val next = (pullProgress.value + abs(dragAmount) / maxPullPx).coerceIn(0f, 1f)
                        if (next >= 0.48f && !crossedDetent) {
                            crossedDetent = true
                            tactile.tick()
                        }
                        scope.launch { pullProgress.snapTo(next) }
                    },
                    onDragEnd = {
                        val trigger = crossedDetent || pullProgress.value >= 0.48f
                        scope.launch { pullProgress.animateTo(0f, MotionTokens.heavy()) }
                        if (trigger) onTriggerPrimary()
                    },
                    onDragCancel = {
                        scope.launch { pullProgress.animateTo(0f, MotionTokens.heavy()) }
                    }
                )
            }
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) {
                onTriggerPrimary()
            }
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val center = Offset(size.width / 2f, size.height / 2f)
            val dishRadius = size.minDimension * 0.43f

            // Ambient breathing outer halo
            drawCircle(
                color = accent.copy(alpha = (if (palette.isDark) 0.14f else 0.10f) + breathe * 0.08f),
                radius = dishRadius * (1.06f + breathe * 0.10f),
                center = center
            )

            // Reward wave bloom on grant
            if (rewardRipple.value > 0.01f) {
                val p = rewardRipple.value
                drawCircle(
                    color = mintAccent.copy(alpha = (1f - p) * 0.65f),
                    radius = dishRadius * (0.85f + p * 0.45f),
                    center = center,
                    style = Stroke(width = 3.dp.toPx())
                )
            }

            // Sculpted Frosted Glass Studio Dish (single top-left key light)
            drawCircle(
                brush = Brush.linearGradient(
                    colors = if (palette.isDark) {
                        listOf(palette.plateElevated, palette.plate)
                    } else {
                        listOf(Color.White, palette.plateElevated)
                    },
                    start = Offset(0f, 0f),
                    end = Offset(size.width, size.height)
                ),
                radius = dishRadius,
                center = center
            )
            drawCircle(
                brush = Brush.linearGradient(
                    colors = listOf(
                        accent.copy(alpha = 0.55f),
                        palette.rimHighlight,
                        palette.hairline
                    )
                ),
                radius = dishRadius,
                center = center,
                style = Stroke(width = 1.4.dp.toPx())
            )

            // Canonical Continuity Interlocking-Rings Brand Mark (open-arc weave)
            // Gently breathes slightly wider before grant, snaps tightly to canonical 0.58*R on drag/grant!
            val r = dishRadius * 0.34f
            val baseSpread = r * (0.68f - lockBlend * 0.10f - breathe * 0.02f)
            val sw = r * 0.31f
            val leftCx = center.x - baseSpread
            val rightCx = center.x + baseSpread
            val strokeStyle = Stroke(width = sw, cap = StrokeCap.Round)

            drawArc(
                color = palette.inkPrimary,
                startAngle = -29.5f,
                sweepAngle = 310f,
                useCenter = false,
                topLeft = Offset(leftCx - r, center.y - r),
                size = Size(r * 2f, r * 2f),
                style = strokeStyle
            )
            drawArc(
                color = accent,
                startAngle = 150.5f,
                sweepAngle = 310f,
                useCenter = false,
                topLeft = Offset(rightCx - r, center.y - r),
                size = Size(r * 2f, r * 2f),
                style = strokeStyle
            )
            drawCircle(
                color = accent,
                radius = r * (0.17f + breathe * 0.04f + lockBlend * 0.05f),
                center = center
            )
        }

        // Spring Mint Checkmark Reward Badge when granted
        androidx.compose.animation.AnimatedVisibility(
            visible = presentation.step1RewardVisible,
            enter = if (reducedMotion) fadeIn(tween(160)) else scaleIn(MotionTokens.playful()) + fadeIn(tween(160)),
            exit = fadeOut(tween(140)),
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(14.dp)
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(mintAccent)
                    .border(2.5.dp, palette.canvasStandby, CircleShape)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Check,
                    contentDescription = "Allowed",
                    tint = if (palette.isDark) Color(0xFF041B10) else Color.White,
                    modifier = Modifier.size(22.dp)
                )
            }
        }
    }

    Spacer(Modifier.height(28.dp))

    Text(
        text = presentation.headline,
        style = MaterialTheme.typography.headlineLarge.copy(
            fontSize = 31.sp,
            lineHeight = 36.sp,
            letterSpacing = (-1.0).sp
        ),
        color = palette.inkPrimary,
        textAlign = TextAlign.Center,
        maxLines = 2
    )

    Spacer(Modifier.height(10.dp))

    Text(
        text = presentation.subtitle,
        style = MaterialTheme.typography.bodyMedium.copy(
            fontSize = 15.sp,
            lineHeight = 21.sp
        ),
        color = palette.inkSecondary,
        textAlign = TextAlign.Center,
        modifier = Modifier.padding(horizontal = 8.dp)
    )

    // Contextual permanent-denial / granted guidance pill (zero wall of text!)
    val guidance = presentation.step1GuidanceText
    AnimatedVisibility(
        visible = guidance != null,
        enter = if (reducedMotion) fadeIn(tween(160)) else expandVertically(MotionTokens.smooth()) + fadeIn(tween(180)),
        exit = if (reducedMotion) fadeOut(tween(140)) else shrinkVertically(MotionTokens.smooth()) + fadeOut(tween(140))
    ) {
        if (guidance != null) {
            val pillTint = when (presentation.step1Outcome) {
                Step1PermissionOutcome.GRANTED -> mintAccent
                Step1PermissionOutcome.PERMANENTLY_DENIED,
                Step1PermissionOutcome.DENIED_CAN_RETRY -> amberAccent
                Step1PermissionOutcome.NOT_REQUESTED -> accent
            }
            val pillIcon = when (presentation.step1Outcome) {
                Step1PermissionOutcome.GRANTED -> Icons.Rounded.CheckCircle
                Step1PermissionOutcome.PERMANENTLY_DENIED -> Icons.Rounded.Settings
                else -> Icons.Rounded.Bluetooth
            }
            Spacer(Modifier.height(18.dp))
            GuidancePillBanner(
                icon = pillIcon,
                text = guidance,
                tint = pillTint,
                palette = palette
            )
        }
    }
}

// MARK: - Step 2: Phone Notifications & 2FA Codes (Interactive Live Beam Preview + Sideload Help)

@Composable
private fun Step2NotificationsContent(
    presentation: OnboardingPresentation,
    accent: Color,
    mintAccent: Color,
    amberAccent: Color,
    palette: GlassPalette,
    isActiveOnScreen: Boolean,
    reducedMotion: Boolean,
    tactile: TactileEngine,
    onToggleRestrictedHelp: () -> Unit,
    onOpenAppInfo: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var previewBeamed by remember { mutableStateOf(false) }
    val cardOffsetX = remember { Animatable(0f) }

    LaunchedEffect(previewBeamed) {
        if (previewBeamed) {
            delay(1_600L)
            previewBeamed = false
        }
    }

    val beamPhase = if (!reducedMotion && isActiveOnScreen) {
        val inf = rememberInfiniteTransition(label = "otpBeam")
        inf.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(2200, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "beamVal"
        ).value
    } else {
        0.5f
    }

    val cardScale by animateFloatAsState(
        targetValue = if (previewBeamed && !reducedMotion) 1.03f else 1f,
        animationSpec = MotionTokens.playful(),
        label = "previewCardScale"
    )

    // Visual Preview Stage: Miniature MacBook receiving an animated 2FA `842 916` + Message glass card
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.fillMaxWidth()
    ) {
        // Top Miniature Anodized MacBook Receiver
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.size(width = 168.dp, height = 84.dp)
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val lidW = size.width * 0.72f
                val lidH = size.height * 0.72f
                val lidLeft = (size.width - lidW) / 2f
                val lidTop = size.height * 0.06f
                val inset = 4.dp.toPx()

                // Aluminum MacBook lid
                drawRoundRect(
                    brush = Brush.linearGradient(
                        colors = if (palette.isDark) {
                            listOf(Color(0xFF5A4E55), Color(0xFF332A30))
                        } else {
                            listOf(Color(0xFFE5DBD9), Color(0xFFC2B2B1))
                        },
                        start = Offset(lidLeft, lidTop),
                        end = Offset(lidLeft + lidW, lidTop + lidH)
                    ),
                    topLeft = Offset(lidLeft, lidTop),
                    size = Size(lidW, lidH),
                    cornerRadius = CornerRadius(10.dp.toPx())
                )
                // Inner OLED screen
                drawRoundRect(
                    brush = Brush.verticalGradient(listOf(Color(0xFF1D151A), Color(0xFF0E0A0D))),
                    topLeft = Offset(lidLeft + inset, lidTop + inset),
                    size = Size(lidW - inset * 2, lidH - inset * 2),
                    cornerRadius = CornerRadius(6.5.dp.toPx())
                )
                // Brushed base lip
                val baseY = lidTop + lidH + 2.dp.toPx()
                drawRoundRect(
                    brush = Brush.horizontalGradient(
                        colors = if (palette.isDark) {
                            listOf(Color(0xFF473D43), Color(0xFF6B5D65), Color(0xFF473D43))
                        } else {
                            listOf(Color(0xFFC2B3B1), Color(0xFFE7DDDC), Color(0xFFC2B3B1))
                        }
                    ),
                    topLeft = Offset(size.width * 0.06f, baseY),
                    size = Size(size.width * 0.88f, 6.dp.toPx()),
                    cornerRadius = CornerRadius(3.dp.toPx())
                )
            }

            // Live miniature notification pill glowing inside the MacBook screen
            val macBadgeTint = if (presentation.step2RewardVisible || previewBeamed) {
                Color(0xFF34DC8A)
            } else {
                Color(0xFFFF964F)
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                modifier = Modifier
                    .padding(bottom = 10.dp)
                    .clip(CircleShape)
                    .background(Color(0xFF23181E))
                    .border(0.8.dp, macBadgeTint.copy(alpha = 0.65f), CircleShape)
                    .padding(horizontal = 9.dp, vertical = 4.dp)
            ) {
                Icon(
                    imageVector = if (presentation.step2RewardVisible || previewBeamed) Icons.Rounded.Check else Icons.Rounded.Key,
                    contentDescription = null,
                    tint = macBadgeTint,
                    modifier = Modifier.size(11.dp)
                )
                Text(
                    text = if (presentation.step2RewardVisible) {
                        "Enabled"
                    } else if (previewBeamed) {
                        "Copied"
                    } else {
                        "842 916"
                    },
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        fontFeatureSettings = "tnum"
                    ),
                    color = Color(0xFFFAF2F0)
                )
            }
        }

        // Illuminated upward beam signal connecting Phone Card -> MacBook
        Canvas(
            modifier = Modifier
                .width(64.dp)
                .height(26.dp)
        ) {
            val cx = size.width / 2f
            drawLine(
                brush = Brush.verticalGradient(
                    colors = listOf(accent.copy(alpha = 0.72f), accent.copy(alpha = 0.14f))
                ),
                start = Offset(cx, 2.dp.toPx()),
                end = Offset(cx, size.height - 2.dp.toPx()),
                strokeWidth = 2.dp.toPx(),
                cap = StrokeCap.Round
            )
            // Rising light pulse dot
            val dotY = size.height * (1f - beamPhase)
            drawCircle(
                color = accent.copy(alpha = (1f - abs(beamPhase - 0.5f) * 1.6f).coerceIn(0.25f, 1f)),
                radius = 3.6.dp.toPx(),
                center = Offset(cx, dotY)
            )
        }

        // Tactile Mini Glass Notification + 2FA Card (interactive tap/flick preview!)
        Box(
            contentAlignment = Alignment.TopCenter,
            modifier = Modifier.fillMaxWidth()
        ) {
            // Subtle stacked second message card behind for real layered depth
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.86f)
                    .height(48.dp)
                    .offset(y = 26.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(palette.plateElevated.copy(alpha = if (palette.isDark) 0.65f else 0.85f))
                    .border(1.dp, palette.hairline, RoundedCornerShape(18.dp))
            )

            // Front Interactive Frosted Glass 2FA + Message Preview Card
            val cardShape = RoundedCornerShape(22.dp)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .offset { IntOffset(cardOffsetX.value.roundToInt(), 0) }
                    .scale(cardScale)
                    .clip(cardShape)
                    .background(palette.plate)
                    .border(
                        width = 1.dp,
                        brush = Brush.linearGradient(
                            listOf(
                                (if (presentation.step2RewardVisible) mintAccent else amberAccent).copy(alpha = 0.48f),
                                palette.rimHighlight,
                                palette.hairline
                            )
                        ),
                        shape = cardShape
                    )
                    .semantics {
                        contentDescription = "Preview card showing code 842 916 syncing to Mac. Tap to preview."
                        role = Role.Button
                    }
                    .pointerInput(Unit) {
                        detectHorizontalDragGestures(
                            onHorizontalDrag = { change, amount ->
                                change.consume()
                                scope.launch {
                                    cardOffsetX.snapTo((cardOffsetX.value + amount).coerceIn(-36f, 36f))
                                }
                            },
                            onDragEnd = {
                                if (abs(cardOffsetX.value) > 18f) {
                                    tactile.tick()
                                    previewBeamed = true
                                }
                                scope.launch { cardOffsetX.animateTo(0f, MotionTokens.snappy()) }
                            },
                            onDragCancel = {
                                scope.launch { cardOffsetX.animateTo(0f, MotionTokens.snappy()) }
                            }
                        )
                    }
                    .clickable {
                        tactile.tick()
                        previewBeamed = true
                    }
                    .padding(horizontal = 15.dp, vertical = 13.dp)
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(38.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(
                            (if (presentation.step2RewardVisible) mintAccent else amberAccent).copy(
                                alpha = if (palette.isDark) 0.20f else 0.14f
                            )
                        )
                ) {
                    Icon(
                        imageVector = if (presentation.step2RewardVisible) {
                            Icons.Rounded.Check
                        } else {
                            Icons.Rounded.NotificationsActive
                        },
                        contentDescription = null,
                        tint = if (presentation.step2RewardVisible) mintAccent else amberAccent,
                        modifier = Modifier.size(19.dp)
                    )
                }
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (presentation.step2RewardVisible) "ACCESS ON" else "2FA · MESSAGES",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (presentation.step2RewardVisible) mintAccent else amberAccent,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = if (presentation.step2RewardVisible) "Ready for messages & codes" else "Security code ready on Mac",
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.inkPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(Modifier.width(8.dp))
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(palette.plateElevated)
                        .border(1.dp, palette.hairline, RoundedCornerShape(10.dp))
                        .padding(horizontal = 9.dp, vertical = 6.dp)
                ) {
                    Text(
                        text = "842 916",
                        style = MaterialTheme.typography.labelMedium.copy(
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.8.sp,
                            fontFeatureSettings = "tnum"
                        ),
                        color = palette.inkPrimary
                    )
                }
            }
        }
    }

    Spacer(Modifier.height(30.dp))

    Text(
        text = presentation.headline,
        style = MaterialTheme.typography.headlineLarge.copy(
            fontSize = 30.sp,
            lineHeight = 35.sp,
            letterSpacing = (-0.9).sp
        ),
        color = palette.inkPrimary,
        textAlign = TextAlign.Center,
        maxLines = 2
    )

    Spacer(Modifier.height(9.dp))

    Text(
        text = presentation.subtitle,
        style = MaterialTheme.typography.bodyMedium.copy(
            fontSize = 15.sp,
            lineHeight = 21.sp
        ),
        color = palette.inkSecondary,
        textAlign = TextAlign.Center,
        modifier = Modifier.padding(horizontal = 6.dp)
    )

    Spacer(Modifier.height(14.dp))

    // Crisp 1-line Android Settings instruction pill
    GuidancePillBanner(
        icon = if (presentation.step2Granted) Icons.Rounded.CheckCircle else Icons.Rounded.NotificationsActive,
        text = if (presentation.step2Granted) "Notification Access enabled" else presentation.step2HelperText,
        tint = if (presentation.step2Granted) mintAccent else accent,
        palette = palette
    )

    // Tiny expandable "Toggle greyed out?" help disclosure for Android 13-16 / Samsung One UI sideloaded APKs
    if (!presentation.step2Granted) {
        Spacer(Modifier.height(10.dp))
        val chevronDeg by animateFloatAsState(
            targetValue = if (presentation.step2RestrictedHelpExpanded) 180f else 0f,
            animationSpec = MotionTokens.snappy(),
            label = "helpChevron"
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
            modifier = Modifier
                .defaultMinSize(minHeight = 44.dp)
                .clip(CircleShape)
                .semantics {
                    contentDescription = "Help if the Continuity toggle is greyed out in Android Settings"
                    role = Role.Button
                }
                .clickable { onToggleRestrictedHelp() }
                .padding(horizontal = 14.dp, vertical = 8.dp)
        ) {
            Text(
                text = "Toggle greyed out?",
                style = MaterialTheme.typography.labelMedium.copy(
                    fontFamily = FontFamily.SansSerif,
                    fontSize = 13.sp,
                    letterSpacing = 0.sp
                ),
                color = palette.inkSecondary
            )
            Spacer(Modifier.width(4.dp))
            Icon(
                imageVector = Icons.Rounded.ExpandMore,
                contentDescription = null,
                tint = palette.inkSecondary,
                modifier = Modifier
                    .size(18.dp)
                    .rotate(chevronDeg)
            )
        }

        AnimatedVisibility(
            visible = presentation.step2RestrictedHelpExpanded,
            enter = if (reducedMotion) fadeIn(tween(160)) else expandVertically(MotionTokens.smooth()) + fadeIn(tween(180)),
            exit = if (reducedMotion) fadeOut(tween(140)) else shrinkVertically(MotionTokens.smooth()) + fadeOut(tween(140))
        ) {
            val helpShape = RoundedCornerShape(20.dp)
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp)
                    .clip(helpShape)
                    .background(palette.plate)
                    .border(1.dp, palette.hairline, helpShape)
                    .padding(14.dp)
            ) {
                Text(
                    text = "Allow restricted settings once",
                    style = MaterialTheme.typography.titleMedium.copy(fontSize = 14.sp),
                    color = palette.inkPrimary
                )
                Text(
                    text = "1. Tap Open App Info below\n2. Tap the top-right menu (⋮) -> Allow restricted settings\n3. Return here and tap Enable Notification Access",
                    style = MaterialTheme.typography.bodyMedium.copy(fontSize = 13.sp, lineHeight = 19.sp),
                    color = palette.inkSecondary
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 44.dp)
                        .clip(CircleShape)
                        .background(palette.plateElevated)
                        .border(1.dp, palette.rimHighlight, CircleShape)
                        .semantics {
                            contentDescription = "Open Continuity App Info to allow restricted settings"
                            role = Role.Button
                        }
                        .clickable { onOpenAppInfo() }
                        .padding(horizontal = 14.dp, vertical = 10.dp)
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(Modifier.width(7.dp))
                    Text(
                        text = "Open App Info",
                        style = MaterialTheme.typography.titleMedium.copy(fontSize = 13.5.sp),
                        color = palette.inkPrimary
                    )
                }
            }
        }
    }
}

// MARK: - Step 3: Ready & Live Radio Check (ConnectionReadinessValidator + Mint Link Celebration)

@Composable
private fun Step3ReadyContent(
    presentation: OnboardingPresentation,
    bluetoothOn: Boolean,
    wifiReady: Boolean,
    hotspotActive: Boolean,
    accent: Color,
    mintAccent: Color,
    amberAccent: Color,
    palette: GlassPalette,
    isActiveOnScreen: Boolean,
    reducedMotion: Boolean,
    onOpenAppSettings: () -> Unit,
    onTurnOnBluetooth: () -> Unit,
    onTurnOnWifi: () -> Unit,
    onPulseBeacon: () -> Unit
) {
    val isLinked = presentation.step3Kind == Step3ReadinessKind.LINKED
    val isBlocked = presentation.step3Kind != Step3ReadinessKind.LINKED &&
        presentation.step3Kind != Step3ReadinessKind.READY_WAITING_FOR_MAC

    val celebrationRipple = remember { Animatable(0f) }
    LaunchedEffect(isLinked) {
        if (isLinked && !reducedMotion) {
            celebrationRipple.snapTo(0.01f)
            celebrationRipple.animateTo(1f, tween(760, easing = FastOutSlowInEasing))
            celebrationRipple.snapTo(0f)
        }
    }

    val sonarProgress = if (!reducedMotion && isActiveOnScreen && !isBlocked && !isLinked) {
        val inf = rememberInfiniteTransition(label = "readySonar")
        inf.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(2500, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "sonarVal"
        ).value
    } else {
        0.35f
    }

    val dishScale by animateFloatAsState(
        targetValue = if (isLinked && !reducedMotion) 1.04f else 1f,
        animationSpec = MotionTokens.playful(),
        label = "step3DishScale"
    )

    // Live Studio Beacon Dish
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(168.dp)
            .scale(dishScale)
            .semantics {
                contentDescription = "${presentation.headline}. ${presentation.subtitle}"
                role = Role.Button
            }
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) {
                when (presentation.step3Kind) {
                    Step3ReadinessKind.BLUETOOTH_PERMISSION_MISSING -> onOpenAppSettings()
                    Step3ReadinessKind.BLUETOOTH_OFF,
                    Step3ReadinessKind.RADIOS_OFF -> onTurnOnBluetooth()
                    Step3ReadinessKind.WIFI_OFF -> onTurnOnWifi()
                    Step3ReadinessKind.READY_WAITING_FOR_MAC,
                    Step3ReadinessKind.LINKED -> onPulseBeacon()
                }
            }
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val center = Offset(size.width / 2f, size.height / 2f)
            val dishR = size.minDimension * 0.41f

            // Sonar wave while ready and waiting for Mac
            if (!isBlocked && !isLinked && !reducedMotion) {
                drawCircle(
                    color = accent.copy(alpha = (1f - sonarProgress) * 0.34f),
                    radius = dishR * (0.92f + sonarProgress * 0.34f),
                    center = center,
                    style = Stroke(width = 2.dp.toPx())
                )
            }

            // Mint celebration bloom on live Mac link
            if (celebrationRipple.value > 0.01f) {
                val p = celebrationRipple.value
                drawCircle(
                    color = mintAccent.copy(alpha = (1f - p) * 0.72f),
                    radius = dishR * (0.88f + p * 0.48f),
                    center = center,
                    style = Stroke(width = 3.2.dp.toPx())
                )
            }

            // Studio Glass Plate Circle
            drawCircle(
                brush = Brush.linearGradient(
                    colors = if (palette.isDark) {
                        listOf(palette.plateElevated, palette.plate)
                    } else {
                        listOf(Color.White, palette.plateElevated)
                    }
                ),
                radius = dishR,
                center = center
            )
            drawCircle(
                color = accent.copy(alpha = if (isBlocked || isLinked) 0.72f else 0.42f),
                radius = dishR,
                center = center,
                style = Stroke(width = if (isLinked) 2.2.dp.toPx() else 1.5.dp.toPx())
            )

            // When ready or linked, draw the canonical interlocked brand mark at full lock
            if (!isBlocked) {
                val r = dishR * 0.34f
                val spread = r * 0.58f
                val sw = r * 0.31f
                val strokeStyle = Stroke(width = sw, cap = StrokeCap.Round)
                drawArc(
                    color = palette.inkPrimary,
                    startAngle = -29.5f,
                    sweepAngle = 310f,
                    useCenter = false,
                    topLeft = Offset(center.x - spread - r, center.y - r),
                    size = Size(r * 2f, r * 2f),
                    style = strokeStyle
                )
                drawArc(
                    color = accent,
                    startAngle = 150.5f,
                    sweepAngle = 310f,
                    useCenter = false,
                    topLeft = Offset(center.x + spread - r, center.y - r),
                    size = Size(r * 2f, r * 2f),
                    style = strokeStyle
                )
                drawCircle(
                    color = accent,
                    radius = r * 0.19f,
                    center = center
                )
            }
        }

        if (isBlocked) {
            Icon(
                imageVector = when (presentation.step3Kind) {
                    Step3ReadinessKind.WIFI_OFF -> Icons.Rounded.WifiOff
                    else -> Icons.Rounded.BluetoothDisabled
                },
                contentDescription = null,
                tint = amberAccent,
                modifier = Modifier.size(44.dp)
            )
        }

        // Mint celebration checkmark badge on link
        androidx.compose.animation.AnimatedVisibility(
            visible = isLinked,
            enter = if (reducedMotion) fadeIn(tween(160)) else scaleIn(MotionTokens.playful()) + fadeIn(tween(160)),
            exit = scaleOut(tween(140)) + fadeOut(tween(140)),
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(14.dp)
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(mintAccent)
                    .border(2.5.dp, palette.canvasBeaming, CircleShape)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Check,
                    contentDescription = "Linked",
                    tint = if (palette.isDark) Color(0xFF041B10) else Color.White,
                    modifier = Modifier.size(22.dp)
                )
            }
        }
    }

    Spacer(Modifier.height(22.dp))

    // Truthful status badge directly from ConnectionReadinessValidator
    Text(
        text = presentation.step3StatusBadge,
        style = MaterialTheme.typography.labelMedium,
        color = accent
    )

    Spacer(Modifier.height(6.dp))

    Text(
        text = presentation.headline,
        style = MaterialTheme.typography.headlineLarge.copy(
            fontSize = 29.sp,
            lineHeight = 34.sp,
            letterSpacing = (-0.9).sp
        ),
        color = palette.inkPrimary,
        textAlign = TextAlign.Center,
        maxLines = 2
    )

    Spacer(Modifier.height(9.dp))

    Text(
        text = presentation.subtitle,
        style = MaterialTheme.typography.bodyMedium.copy(
            fontSize = 15.sp,
            lineHeight = 21.sp
        ),
        color = palette.inkSecondary,
        textAlign = TextAlign.Center,
        modifier = Modifier.padding(horizontal = 8.dp)
    )

    Spacer(Modifier.height(20.dp))

    // Live Hardware Readiness Strip with inline 1-tap Turn On pills whenever a radio/permission is off.
    // Suppresses "Turn on Wi-Fi" during active Instant Hotspot so tapping can never tear down Hotspot.
    // Stacks full-width whenever either radio is off so labels never truncate on 360dp screens.
    val wifiReadyLabel = if (hotspotActive) "Hotspot Active" else "Wi-Fi On"
    if (presentation.step3ShowAppSettingsFix) {
        InlineFixPill(
            icon = Icons.Rounded.Bluetooth,
            label = "Allow Bluetooth",
            isReady = false,
            readyColor = mintAccent,
            alertColor = amberAccent,
            palette = palette,
            reducedMotion = reducedMotion,
            onClick = onOpenAppSettings,
            modifier = Modifier.fillMaxWidth()
        )
    } else if (bluetoothOn && wifiReady) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            InlineFixPill(
                icon = Icons.Rounded.Bluetooth,
                label = "Bluetooth On",
                isReady = true,
                readyColor = mintAccent,
                alertColor = amberAccent,
                palette = palette,
                reducedMotion = reducedMotion,
                onClick = null,
                modifier = Modifier.weight(1f)
            )
            InlineFixPill(
                icon = Icons.Rounded.Wifi,
                label = wifiReadyLabel,
                isReady = true,
                readyColor = mintAccent,
                alertColor = amberAccent,
                palette = palette,
                reducedMotion = reducedMotion,
                onClick = null,
                modifier = Modifier.weight(1f)
            )
        }
    } else {
        Column(
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            InlineFixPill(
                icon = if (bluetoothOn) Icons.Rounded.Bluetooth else Icons.Rounded.BluetoothDisabled,
                label = if (bluetoothOn) "Bluetooth On" else "Turn on Bluetooth",
                isReady = bluetoothOn,
                readyColor = mintAccent,
                alertColor = amberAccent,
                palette = palette,
                reducedMotion = reducedMotion,
                onClick = if (bluetoothOn) null else onTurnOnBluetooth,
                modifier = Modifier.fillMaxWidth()
            )
            InlineFixPill(
                icon = if (wifiReady) Icons.Rounded.Wifi else Icons.Rounded.WifiOff,
                label = if (wifiReady) wifiReadyLabel else "Turn on Wi-Fi",
                isReady = wifiReady,
                readyColor = mintAccent,
                alertColor = amberAccent,
                palette = palette,
                reducedMotion = reducedMotion,
                onClick = if (wifiReady) null else onTurnOnWifi,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

// MARK: - Bottom Action Dock

@Composable
private fun OnboardingBottomDock(
    presentation: OnboardingPresentation,
    roseAccent: Color,
    mintAccent: Color,
    amberAccent: Color,
    palette: GlassPalette,
    reducedMotion: Boolean,
    tactile: TactileEngine,
    onPrimaryClick: () -> Unit,
    onSecondarySkipClick: () -> Unit
) {
    val primaryFillTarget = when (presentation.step) {
        OnboardingStep.NEARBY_AND_ALERTS -> when (presentation.step1Outcome) {
            Step1PermissionOutcome.GRANTED -> mintAccent
            Step1PermissionOutcome.PERMANENTLY_DENIED -> amberAccent
            else -> roseAccent
        }
        OnboardingStep.NOTIFICATION_ACCESS -> if (presentation.step2Granted) mintAccent else roseAccent
        OnboardingStep.READY_TO_LINK -> if (presentation.step3Kind == Step3ReadinessKind.LINKED) mintAccent else roseAccent
    }
    val primaryFill by animateColorAsState(
        targetValue = primaryFillTarget,
        animationSpec = tween(320),
        label = "primaryCtaFill"
    )
    val primaryInk = if (palette.isDark) Color(0xFF140A0D) else Color.White

    val ctaInteraction = remember { MutableInteractionSource() }
    val ctaPressed by ctaInteraction.collectIsPressedAsState()
    val ctaScale by animateFloatAsState(
        targetValue = if (ctaPressed && !reducedMotion) 0.96f else 1f,
        animationSpec = MotionTokens.snappy(),
        label = "primaryCtaScale"
    )

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp)
                .scale(ctaScale)
                .clip(RoundedCornerShape(28.dp))
                .background(primaryFill)
                .border(
                    width = 1.dp,
                    color = Color.White.copy(alpha = if (palette.isDark) 0.24f else 0.18f),
                    shape = RoundedCornerShape(28.dp)
                )
                .semantics {
                    contentDescription = presentation.primaryCtaLabel
                    role = Role.Button
                }
                .clickable(
                    interactionSource = ctaInteraction,
                    indication = null,
                    enabled = true
                ) {
                    onPrimaryClick()
                }
                .padding(horizontal = 22.dp)
        ) {
            Text(
                text = presentation.primaryCtaLabel,
                style = MaterialTheme.typography.titleMedium.copy(
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold
                ),
                color = primaryInk,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.width(8.dp))
            Icon(
                imageVector = if (
                    (presentation.step == OnboardingStep.NEARBY_AND_ALERTS && presentation.step1CtaAction == Step1CtaAction.OPEN_APP_SETTINGS) ||
                    (presentation.step == OnboardingStep.NOTIFICATION_ACCESS && !presentation.step2Granted)
                ) {
                    Icons.AutoMirrored.Rounded.OpenInNew
                } else {
                    Icons.AutoMirrored.Rounded.ArrowForward
                },
                contentDescription = null,
                tint = primaryInk,
                modifier = Modifier.size(18.dp)
            )
        }

        // Calm secondary "Skip for now" link on Steps 1 & 2 (so user never feels locked in)
        if (presentation.canSkipCurrentStep) {
            Spacer(Modifier.height(6.dp))
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .defaultMinSize(minWidth = 120.dp, minHeight = 44.dp)
                    .clip(CircleShape)
                    .semantics {
                        contentDescription = "Skip for now"
                        role = Role.Button
                    }
                    .clickable {
                        tactile.tick()
                        onSecondarySkipClick()
                    }
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            ) {
                Text(
                    text = "Skip for now",
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium
                    ),
                    color = palette.inkSecondary
                )
            }
        } else {
            Spacer(Modifier.height(10.dp))
            Text(
                text = if (presentation.step3Kind == Step3ReadinessKind.LINKED) {
                    "Everything is synced and ready"
                } else {
                    "You can connect your Mac anytime from Home"
                },
                style = MaterialTheme.typography.labelSmall,
                color = palette.inkSecondary,
                textAlign = TextAlign.Center
            )
        }
    }
}

// MARK: - Reusable Studio Subcomponents

@Composable
private fun GuidancePillBanner(
    icon: ImageVector,
    text: String,
    tint: Color,
    palette: GlassPalette
) {
    val shape = RoundedCornerShape(16.dp)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
        modifier = Modifier
            .clip(shape)
            .background(
                if (palette.isDark) tint.copy(alpha = 0.14f) else palette.plate
            )
            .border(1.dp, tint.copy(alpha = 0.42f), shape)
            .padding(horizontal = 14.dp, vertical = 10.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(16.dp)
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium.copy(
                fontSize = 13.5.sp,
                fontWeight = FontWeight.Medium
            ),
            color = palette.inkPrimary,
            maxLines = 2
        )
    }
}

@Composable
private fun InlineFixPill(
    icon: ImageVector,
    label: String,
    isReady: Boolean,
    readyColor: Color,
    alertColor: Color,
    palette: GlassPalette,
    reducedMotion: Boolean,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed && onClick != null && !reducedMotion) 0.96f else 1f,
        animationSpec = MotionTokens.snappy(),
        label = "fixPillScale"
    )

    val shape = RoundedCornerShape(18.dp)
    val bgColor = when {
        isReady -> if (palette.isDark) readyColor.copy(alpha = 0.14f) else palette.plate
        else -> alertColor
    }
    val borderColor = if (isReady) readyColor.copy(alpha = 0.42f) else alertColor
    val contentTint = when {
        isReady -> readyColor
        palette.isDark -> Color(0xFF1F0F04)
        else -> Color.White
    }
    val textColor = when {
        isReady -> palette.inkPrimary
        palette.isDark -> Color(0xFF1F0F04)
        else -> Color.White
    }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
        modifier = modifier
            .defaultMinSize(minHeight = 48.dp)
            .scale(scale)
            .clip(shape)
            .background(bgColor)
            .border(1.dp, borderColor, shape)
            .then(
                if (onClick != null) {
                    Modifier
                        .semantics {
                            contentDescription = label
                            role = Role.Button
                        }
                        .clickable(interactionSource = interaction, indication = null) { onClick() }
                } else {
                    Modifier.semantics { contentDescription = label }
                }
            )
            .padding(horizontal = 12.dp, vertical = 11.dp)
    ) {
        Icon(
            imageVector = if (isReady) Icons.Rounded.CheckCircle else icon,
            contentDescription = null,
            tint = contentTint,
            modifier = Modifier.size(16.dp)
        )
        Spacer(Modifier.width(7.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium.copy(
                fontFamily = FontFamily.SansSerif,
                fontSize = 13.sp,
                fontWeight = if (isReady) FontWeight.SemiBold else FontWeight.Bold,
                letterSpacing = 0.sp
            ),
            color = textColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

// MARK: - Saveable State & System Settings Intent Helpers

private val OnboardingSessionSaver: Saver<OnboardingSessionState, Any> = listSaver(
    save = { s ->
        listOf(
            s.currentStep.ordinal,
            s.isReplay,
            s.step1Outcome.ordinal,
            s.permissionRequestAttempts,
            s.step2Skipped,
            s.step2JustGranted,
            s.step2RestrictedHelpExpanded,
            s.enteredStep3AlreadyConnected,
            s.completed
        )
    },
    restore = { list ->
        val stepOrd = (list[0] as? Int)?.coerceIn(0, OnboardingStep.entries.lastIndex) ?: 0
        val outcomeOrd = (list[2] as? Int)?.coerceIn(0, Step1PermissionOutcome.entries.lastIndex) ?: 0
        OnboardingSessionState(
            currentStep = OnboardingStep.entries[stepOrd],
            isReplay = list[1] as? Boolean ?: false,
            step1Outcome = Step1PermissionOutcome.entries[outcomeOrd],
            permissionRequestAttempts = list[3] as? Int ?: 0,
            step2Skipped = list[4] as? Boolean ?: false,
            step2JustGranted = list[5] as? Boolean ?: false,
            step2RestrictedHelpExpanded = list[6] as? Boolean ?: false,
            pendingAutoAdvanceTarget = null,
            enteredStep3AlreadyConnected = list[7] as? Boolean ?: false,
            autoCompleteOnLinkPending = false,
            completed = list[8] as? Boolean ?: false
        )
    }
)

private tailrec fun Context.findHostActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findHostActivity()
    else -> null
}

private fun launchNotificationListenerSettings(context: Context) {
    val componentName = ComponentName(context, OtpNotificationListener::class.java).flattenToString()
    val highlightArgs = Bundle().apply {
        putString(":settings:fragment_args_key", componentName)
    }
    val highlighted = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).apply {
        putExtra(":settings:fragment_args_key", componentName)
        putExtra(":settings:show_fragment_args", highlightArgs)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    if (runCatching { context.startActivity(highlighted) }.isSuccess) return

    val fallback = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { context.startActivity(fallback) }
}

private fun launchAppSettings(context: Context) {
    val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
        data = Uri.fromParts("package", context.packageName, null)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    runCatching { context.startActivity(intent) }
}

private fun launchEnableBluetooth(context: Context) {
    val hasConnect = Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
        ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.BLUETOOTH_CONNECT
        ) == PackageManager.PERMISSION_GRANTED
    if (hasConnect) {
        val enableIntent = Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (enableIntent.resolveActivity(context.packageManager) != null &&
            runCatching { context.startActivity(enableIntent) }.isSuccess
        ) {
            return
        }
    }
    runCatching {
        context.startActivity(
            Intent(Settings.ACTION_BLUETOOTH_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }
}

private fun launchEnableWifi(context: Context) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        val wifiPanel = Intent(Settings.Panel.ACTION_WIFI)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (wifiPanel.resolveActivity(context.packageManager) != null &&
            runCatching { context.startActivity(wifiPanel) }.isSuccess
        ) {
            return
        }
        val netPanel = Intent(Settings.Panel.ACTION_INTERNET_CONNECTIVITY)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (netPanel.resolveActivity(context.packageManager) != null &&
            runCatching { context.startActivity(netPanel) }.isSuccess
        ) {
            return
        }
    }
    runCatching {
        context.startActivity(
            Intent(Settings.ACTION_WIFI_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }
}
