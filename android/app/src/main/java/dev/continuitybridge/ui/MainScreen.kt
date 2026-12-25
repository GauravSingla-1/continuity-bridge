package dev.continuitybridge.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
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
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import dev.continuitybridge.core.ActivityKind
import dev.continuitybridge.core.BridgeUiState
import dev.continuitybridge.core.ConnectionReadiness
import dev.continuitybridge.core.HotspotStatus
import dev.continuitybridge.core.ReadinessAction
import dev.continuitybridge.core.ReadinessTint
import dev.continuitybridge.ui.components.ActiveHotspotPill
import dev.continuitybridge.ui.components.ClipboardBridgeCard
import dev.continuitybridge.ui.components.ContinuityBrandMark
import dev.continuitybridge.ui.components.FloatingRewardToast
import dev.continuitybridge.ui.components.FullScreenSettingsPage
import dev.continuitybridge.ui.components.MotionTokens
import dev.continuitybridge.ui.components.RadioWarningPill
import dev.continuitybridge.ui.components.RollingMetricText
import dev.continuitybridge.ui.components.SendToMacHeroCard
import dev.continuitybridge.ui.components.TactileEngine
import dev.continuitybridge.ui.components.rememberReducedMotion
import dev.continuitybridge.ui.components.rememberTactileEngine
import dev.continuitybridge.ui.theme.GlassPalette
import dev.continuitybridge.ui.theme.LocalGlassPalette
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * Android MacBook Companion & Sender Screen:
 * - Physical metaphor: an anodized aluminum MacBook resting on Warm Frosted Glass showing your
 *   MacBook's live battery ring & giant rolling tabular % (never mirrors phone battery).
 * - Driven truthfully by [ConnectionReadinessValidator]: never claims "Waiting" when Bluetooth,
 *   Wi-Fi, or Nearby permissions are off; provides 1-tap system actions for every blocked/degraded state.
 * - Zero idle hotspot slider and zero bottom clutter — clean 3-card Apple Studio hierarchy.
 * - Dedicated full-screen Settings page with Apple-style horizontal push/pop transition & BackHandler.
 */
@Composable
fun MainScreen(
    state: BridgeUiState,
    onPulseBeacon: () -> Unit,
    onReadinessAction: (ReadinessAction) -> Unit,
    onToggleHotspot: () -> Unit,
    onPushClipboard: () -> Boolean,
    onToggleClipboard: (Boolean) -> Unit,
    onToggleNotifications: (Boolean) -> Unit,
    onToggleOtp: (Boolean) -> Unit,
    onToggleSounds: (Boolean) -> Unit,
    onSendFileClick: () -> Unit,
    onPairBluetooth: () -> Unit,
    onOtpListenerAction: () -> Unit,
    onBatteryAction: () -> Unit,
    onReplaySetup: () -> Unit,
    onCopyActivity: (String) -> Unit,
    onShowToast: (String, Boolean) -> Unit
) {
    var showSettings by rememberSaveable { mutableStateOf(false) }

    val palette = LocalGlassPalette.current
    val reducedMotion = rememberReducedMotion()
    val tactile = rememberTactileEngine(soundEnabled = state.soundEffectsEnabled)
    val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val isActiveOnScreen = lifecycleState.isAtLeast(Lifecycle.State.STARTED)

    BackHandler(enabled = showSettings) {
        tactile.tick()
        showSettings = false
    }

    val readiness = state.readiness
    val hotspotLive = state.hotspotStatus == HotspotStatus.ACTIVE || state.hotspotStatus == HotspotStatus.STARTING

    val canvasTop by animateColorAsState(
        targetValue = when {
            hotspotLive -> palette.canvasBeaming
            readiness.tint == ReadinessTint.AMBER -> if (palette.isDark) Color(0xFF211611) else Color(0xFFF9ECE5)
            state.isConnected -> palette.canvasLinked
            else -> palette.canvasStandby
        },
        animationSpec = tween(680),
        label = "canvasTop"
    )
    val heroAccent by animateColorAsState(
        targetValue = when (readiness.tint) {
            ReadinessTint.AMBER -> palette.safetyOrange
            ReadinessTint.MINT -> palette.signalMint
            ReadinessTint.ROSE -> palette.roseAccent
            ReadinessTint.WAITING -> palette.signalCyan
        },
        animationSpec = tween(550),
        label = "heroAccent"
    )

    val pulseProgress = if (!reducedMotion && isActiveOnScreen && ((!state.isConnected && !readiness.isBlocked) || hotspotLive)) {
        val infinite = rememberInfiniteTransition(label = "macPulse")
        infinite.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(2600, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "pulse"
        ).value
    } else {
        0.32f
    }

    val canvasBottom = if (palette.isDark) Color(0xFF0C090C) else palette.canvasStandby

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(canvasTop, canvasBottom)))
    ) {
        // Subtle ambient studio backlight behind the MacBook hero
        Canvas(modifier = Modifier.fillMaxSize()) {
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        heroAccent.copy(alpha = if (palette.isDark) 0.14f else 0.09f),
                        Color.Transparent
                    ),
                    center = Offset(size.width * 0.5f, size.height * 0.22f),
                    radius = size.width * 0.72f
                ),
                radius = size.width * 0.72f,
                center = Offset(size.width * 0.5f, size.height * 0.22f)
            )
        }

        AnimatedContent(
            targetState = showSettings,
            transitionSpec = {
                if (reducedMotion) {
                    fadeIn(tween(160)) togetherWith fadeOut(tween(160))
                } else if (targetState) {
                    // Home -> Settings: Apple-style horizontal push
                    (slideInHorizontally(MotionTokens.smooth()) { it } + fadeIn(tween(180))) togetherWith
                        (slideOutHorizontally(MotionTokens.smooth()) { -it / 4 } + fadeOut(tween(180)))
                } else {
                    // Settings -> Home: Apple-style horizontal pop
                    (slideInHorizontally(MotionTokens.smooth()) { -it / 4 } + fadeIn(tween(180))) togetherWith
                        (slideOutHorizontally(MotionTokens.smooth()) { it } + fadeOut(tween(180)))
                }
            },
            label = "screenNavigation"
        ) { inSettings ->
            if (inSettings) {
                FullScreenSettingsPage(
                    state = state,
                    canvasTop = canvasTop,
                    canvasBottom = canvasBottom,
                    reducedMotion = reducedMotion,
                    tactile = tactile,
                    onBack = { showSettings = false },
                    onToggleClipboard = onToggleClipboard,
                    onToggleNotifications = { enabled ->
                        if (enabled && !state.notificationListenerEnabled) {
                            onOtpListenerAction()
                        } else {
                            onToggleNotifications(enabled)
                        }
                    },
                    onToggleOtp = { enabled ->
                        if (enabled && !state.notificationListenerEnabled) {
                            onOtpListenerAction()
                        } else {
                            onToggleOtp(enabled)
                        }
                    },
                    onPairBluetooth = onPairBluetooth,
                    onOtpListenerAction = onOtpListenerAction,
                    onBatteryAction = onBatteryAction,
                    onReplaySetup = {
                        showSettings = false
                        onReplaySetup()
                    },
                    onToggleSounds = onToggleSounds,
                    onCopyActivity = onCopyActivity
                )
            } else {
                CompanionHomePage(
                    state = state,
                    readiness = readiness,
                    hotspotLive = hotspotLive,
                    heroAccent = heroAccent,
                    palette = palette,
                    pulseProgress = pulseProgress,
                    reducedMotion = reducedMotion,
                    tactile = tactile,
                    onOpenSettings = { showSettings = true },
                    onPulseBeacon = onPulseBeacon,
                    onReadinessAction = onReadinessAction,
                    onToggleHotspot = onToggleHotspot,
                    onSendFileClick = onSendFileClick,
                    onPushClipboard = onPushClipboard,
                    onCopyActivity = onCopyActivity,
                    onShowToast = onShowToast
                )
            }
        }

        FloatingRewardToast(
            message = state.toastMessage,
            isError = state.toastIsError,
            reducedMotion = reducedMotion,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 14.dp)
        )
    }
}

@Composable
private fun CompanionHomePage(
    state: BridgeUiState,
    readiness: ConnectionReadiness,
    hotspotLive: Boolean,
    heroAccent: Color,
    palette: GlassPalette,
    pulseProgress: Float,
    reducedMotion: Boolean,
    tactile: TactileEngine,
    onOpenSettings: () -> Unit,
    onPulseBeacon: () -> Unit,
    onReadinessAction: (ReadinessAction) -> Unit,
    onToggleHotspot: () -> Unit,
    onSendFileClick: () -> Unit,
    onPushClipboard: () -> Boolean,
    onCopyActivity: (String) -> Unit,
    onShowToast: (String, Boolean) -> Unit
) {
    val recentClips = remember(state.activityFeed) {
        state.activityFeed
            .filter { it.kind == ActivityKind.CLIPBOARD || it.kind == ActivityKind.OTP }
            .distinctBy { (it.copyableText ?: it.subtitle).trim() }
            .take(3)
    }

    val latestCompletedTransferTs = remember(state.activityFeed) {
        state.activityFeed
            .firstOrNull { it.kind == ActivityKind.FILE_TRANSFER && it.title.startsWith("Sent ") }
            ?.timestampMs
    }

    val settingsInteraction = remember { MutableInteractionSource() }
    val settingsPressed by settingsInteraction.collectIsPressedAsState()
    val settingsScale by animateFloatAsState(
        targetValue = if (settingsPressed && !reducedMotion) 0.92f else 1f,
        animationSpec = MotionTokens.snappy(),
        label = "settingsBtnScale"
    )

    val activeRadioWarning = readiness.warning?.takeIf { !hotspotLive }

    Column(
        verticalArrangement = Arrangement.spacedBy(16.dp),
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 20.dp, vertical = 12.dp)
    ) {
        // 1. Serene Whisper Top Bar with unified ContinuityBrandMark (zero duplicate phone battery)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            ContinuityBrandMark(
                accent = heroAccent,
                isActive = state.isConnected || hotspotLive,
                reducedMotion = reducedMotion
            )
            Spacer(Modifier.width(9.dp))
            Text(
                text = "Continuity",
                style = MaterialTheme.typography.titleMedium,
                color = palette.inkPrimary,
                modifier = Modifier.weight(1f)
            )
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .scale(settingsScale)
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(palette.plate)
                    .border(1.dp, palette.rimHighlight, CircleShape)
                    .semantics {
                        contentDescription = "Open Settings"
                        role = Role.Button
                    }
                    .clickable(
                        interactionSource = settingsInteraction,
                        indication = null
                    ) {
                        tactile.tick()
                        onOpenSettings()
                    }
            ) {
                Icon(
                    imageVector = Icons.Rounded.Tune,
                    contentDescription = "Settings",
                    tint = palette.inkPrimary,
                    modifier = Modifier.size(19.dp)
                )
            }
        }

        // 2. Conditional Compact Live Emerald Pill — ONLY when Mac is actively using or starting Hotspot
        AnimatedVisibility(
            visible = hotspotLive,
            enter = if (reducedMotion) fadeIn(tween(180)) else expandVertically(MotionTokens.smooth()) + fadeIn(tween(200)),
            exit = if (reducedMotion) fadeOut(tween(160)) else shrinkVertically(MotionTokens.smooth()) + fadeOut(tween(160))
        ) {
            ActiveHotspotPill(
                status = state.hotspotStatus,
                ssid = state.hotspotSsid,
                reducedMotion = reducedMotion,
                tactile = tactile,
                onStopHotspot = onToggleHotspot
            )
        }

        // 3. Hero Object: Tactile MacBook Hardware Silhouette Card (live MacBook battery or truthful radio alert)
        MacBookHeroCard(
            macName = state.peerName?.takeIf { it.isNotBlank() } ?: "MacBook",
            readiness = readiness,
            macBatteryPct = state.peerBatteryPct,
            macIsCharging = state.peerIsCharging,
            macBatteryLabel = state.macBatteryLabel,
            connected = state.isConnected,
            accent = heroAccent,
            palette = palette,
            pulseProgress = pulseProgress,
            reducedMotion = reducedMotion,
            tactile = tactile,
            onPulseRefresh = onPulseBeacon,
            onReadinessAction = onReadinessAction
        )

        // 3b. Conditional Compact Amber Warning Pill when linked BLE-only with Wi-Fi off
        AnimatedVisibility(
            visible = activeRadioWarning != null,
            enter = if (reducedMotion) fadeIn(tween(180)) else expandVertically(MotionTokens.smooth()) + fadeIn(tween(200)),
            exit = if (reducedMotion) fadeOut(tween(160)) else shrinkVertically(MotionTokens.smooth()) + fadeOut(tween(160))
        ) {
            activeRadioWarning?.let { warning ->
                RadioWarningPill(
                    warning = warning,
                    reducedMotion = reducedMotion,
                    tactile = tactile,
                    onAction = onReadinessAction
                )
            }
        }

        // 4. Primary Control #1: Prominent Tactile Send Photo / File to Mac Card
        SendToMacHeroCard(
            progress = state.activeTransferProgress,
            label = state.activeTransferLabel,
            connected = state.isConnected,
            lastError = state.lastError,
            toastIsError = state.toastIsError,
            latestCompletedTransferTimestampMs = latestCompletedTransferTs,
            reducedMotion = reducedMotion,
            tactile = tactile,
            onClick = {
                if (!state.isConnected) {
                    if (readiness.isBlocked) {
                        onReadinessAction(readiness.action)
                    } else {
                        onShowToast("Connect to your Mac first", true)
                    }
                } else if (!state.wifiOn && !hotspotLive) {
                    onReadinessAction(ReadinessAction.ENABLE_WIFI)
                } else {
                    onSendFileClick()
                }
            }
        )

        // 5. Primary Control #2: Minimal Clipboard Bridge Card with 1-tap Send + up to 3 recent clips/OTPs
        ClipboardBridgeCard(
            connected = state.isConnected,
            clipboardSyncEnabled = state.clipboardSyncEnabled,
            recentClips = recentClips,
            reducedMotion = reducedMotion,
            tactile = tactile,
            onPushClipboard = onPushClipboard,
            onCopyClip = onCopyActivity
        )

        // Serene bottom air (no ugly capability footer) with clearance for FloatingRewardToast
        Spacer(Modifier.height(28.dp))
    }
}

/**
 * Tactile MacBook Hardware Hero Card:
 * - Sculpted anodized MacBook silhouette with live glowing circular battery ring + charging bolt.
 * - Giant rolling tabular `%` for `peerBatteryPct` (NEVER falls back to phone battery).
 * - Truthful Radio/Permission Alert Mode: renders full-width 21sp headline, subtitle, and tactile
 *   amber CTA pill so "Turn on Bluetooth & Wi-Fi" never clips at 360dp / 1080px!
 * - Direct manipulation: tap or drag horizontally on the MacBook hardware to tilt in 3D and ping
 *   (vertical drag passes straight through to page scroll).
 */
@Composable
private fun MacBookHeroCard(
    macName: String,
    readiness: ConnectionReadiness,
    macBatteryPct: Int?,
    macIsCharging: Boolean,
    macBatteryLabel: String,
    connected: Boolean,
    accent: Color,
    palette: GlassPalette,
    pulseProgress: Float,
    reducedMotion: Boolean,
    tactile: TactileEngine,
    onPulseRefresh: () -> Unit,
    onReadinessAction: (ReadinessAction) -> Unit
) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val shape = RoundedCornerShape(30.dp)
    val isBlocked = readiness.isBlocked

    val ringColor by animateColorAsState(
        targetValue = when {
            isBlocked -> palette.safetyOrange.copy(alpha = 0.78f)
            macIsCharging && connected -> palette.signalMint
            connected && (macBatteryPct ?: 100) <= 20 -> palette.signalRed
            else -> accent
        },
        animationSpec = tween(420),
        label = "macRingColor"
    )

    val targetSweep = when {
        isBlocked -> 64f
        connected && macBatteryPct != null -> (macBatteryPct.coerceIn(0, 100) / 100f) * 360f
        connected -> 270f
        else -> 92f
    }
    val animatedSweep by animateFloatAsState(
        targetValue = targetSweep,
        animationSpec = MotionTokens.smooth(),
        label = "macRingSweep"
    )

    // Horizontal-only magnetic 3D tilt on MacBook hardware (never steals vertical scroll!)
    val dragX = remember { Animatable(0f) }
    val pingRipple = remember { Animatable(0f) }
    var isDraggingHardware by remember { mutableStateOf(false) }
    var crossedDetent by remember { mutableStateOf(false) }

    val cardInteraction = remember { MutableInteractionSource() }
    val isCardPressed by cardInteraction.collectIsPressedAsState()

    val ctaInteraction = remember { MutableInteractionSource() }
    val isCtaPressed by ctaInteraction.collectIsPressedAsState()
    val ctaScale by animateFloatAsState(
        targetValue = if (isCtaPressed && !reducedMotion) 0.95f else 1f,
        animationSpec = MotionTokens.snappy(),
        label = "heroCtaScale"
    )

    val cardScale by animateFloatAsState(
        targetValue = if ((isCardPressed || isDraggingHardware) && !reducedMotion) 0.982f else 1f,
        animationSpec = MotionTokens.snappy(),
        label = "macCardScale"
    )

    fun fireHeroAction() {
        if (isBlocked) {
            tactile.confirm()
            onReadinessAction(readiness.action)
            return
        }
        tactile.confirm()
        onPulseRefresh()
        if (!reducedMotion) {
            scope.launch {
                pingRipple.snapTo(0.01f)
                pingRipple.animateTo(1f, tween(620, easing = FastOutSlowInEasing))
                pingRipple.snapTo(0f)
            }
        }
    }

    val maxDragPx = with(density) { 26.dp.toPx() }
    val tiltY = if (reducedMotion) 0f else (dragX.value / maxDragPx) * 10f

    Column(
        verticalArrangement = Arrangement.spacedBy(if (isBlocked) 16.dp else 0.dp),
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer {
                cameraDistance = 14f * density.density
                scaleX = cardScale
                scaleY = cardScale
                rotationY = tiltY
            }
            .clip(shape)
            .background(
                Brush.linearGradient(
                    colors = if (palette.isDark) {
                        listOf(palette.plateElevated, palette.plate)
                    } else {
                        listOf(Color.White.copy(alpha = 0.96f), palette.plate)
                    },
                    start = Offset(0f, 0f),
                    end = Offset(700f, 520f)
                )
            )
            .border(
                width = 1.dp,
                brush = Brush.linearGradient(
                    listOf(
                        ringColor.copy(alpha = 0.44f),
                        palette.rimHighlight,
                        palette.hairline
                    )
                ),
                shape = shape
            )
            .semantics {
                contentDescription = if (isBlocked) {
                    "${readiness.badge}, ${readiness.title}. ${readiness.subtitle}. Tap to ${readiness.ctaLabel}."
                } else {
                    "$macName, ${readiness.badge}, $macBatteryLabel. Tap to ping Mac."
                }
                role = Role.Button
            }
            .clickable(
                interactionSource = cardInteraction,
                indication = null
            ) {
                fireHeroAction()
            }
            .padding(horizontal = 20.dp, vertical = 20.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            // Bespoke Physical MacBook Hardware Silhouette with Live Battery Ring (horizontal tilt object)
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(width = 108.dp, height = 86.dp)
                    .pointerInput(maxDragPx, isBlocked) {
                        detectHorizontalDragGestures(
                            onDragStart = {
                                isDraggingHardware = true
                                crossedDetent = false
                                tactile.tick()
                            },
                            onHorizontalDrag = { change, dragAmount ->
                                change.consume()
                                val next = (dragX.value + dragAmount).coerceIn(-maxDragPx, maxDragPx)
                                if (abs(next) >= maxDragPx * 0.55f && !crossedDetent) {
                                    crossedDetent = true
                                    tactile.tick()
                                }
                                scope.launch { dragX.snapTo(next) }
                            },
                            onDragEnd = {
                                isDraggingHardware = false
                                if (crossedDetent) {
                                    fireHeroAction()
                                }
                                scope.launch { dragX.animateTo(0f, MotionTokens.heavy()) }
                            },
                            onDragCancel = {
                                isDraggingHardware = false
                                scope.launch { dragX.animateTo(0f, MotionTokens.heavy()) }
                            }
                        )
                    }
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val lidW = size.width * 0.80f
                    val lidH = size.height * 0.67f
                    val lidLeft = (size.width - lidW) / 2f
                    val lidTop = size.height * 0.08f
                    val screenInset = 4.dp.toPx()
                    val displayCenter = Offset(size.width / 2f, lidTop + lidH / 2f)

                    // Ambient breathing halo behind the MacBook display (paused when blocked)
                    if (!reducedMotion && !isBlocked) {
                        val haloAlpha = if (connected) (1f - pulseProgress) * 0.16f else (1f - pulseProgress) * 0.24f
                        drawCircle(
                            color = ringColor.copy(alpha = haloAlpha),
                            radius = size.minDimension * (0.38f + pulseProgress * 0.20f),
                            center = displayCenter
                        )
                    }

                    // Active ping wave ripple on tap or drag detent release
                    if (pingRipple.value > 0.005f) {
                        val p = pingRipple.value
                        drawCircle(
                            color = ringColor.copy(alpha = (1f - p) * 0.55f),
                            radius = size.minDimension * (0.26f + p * 0.34f),
                            center = displayCenter,
                            style = Stroke(width = 2.dp.toPx())
                        )
                    }

                    // Soft under-desk shadow grounding the MacBook base
                    val baseY = lidTop + lidH + 2.dp.toPx()
                    drawRoundRect(
                        color = Color.Black.copy(alpha = if (palette.isDark) 0.42f else 0.12f),
                        topLeft = Offset(size.width * 0.06f, baseY + 4.dp.toPx()),
                        size = Size(size.width * 0.88f, 3.8.dp.toPx()),
                        cornerRadius = CornerRadius(4.dp.toPx())
                    )

                    // Anodized aluminum MacBook lid chassis (single top-left key light gradient)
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
                        cornerRadius = CornerRadius(9.dp.toPx())
                    )

                    // Inner OLED glass display
                    val screenLeft = lidLeft + screenInset
                    val screenTop = lidTop + screenInset
                    val screenW = lidW - screenInset * 2
                    val screenH = lidH - screenInset * 2
                    drawRoundRect(
                        brush = Brush.verticalGradient(
                            colors = listOf(Color(0xFF1A1318), Color(0xFF0E0A0D))
                        ),
                        topLeft = Offset(screenLeft, screenTop),
                        size = Size(screenW, screenH),
                        cornerRadius = CornerRadius(6.dp.toPx())
                    )

                    // Subtle MacBook camera notch at top center of bezel
                    val notchW = screenW * 0.20f
                    val notchH = 2.8.dp.toPx()
                    drawRoundRect(
                        color = Color(0xFF090709),
                        topLeft = Offset(size.width / 2f - notchW / 2f, screenTop),
                        size = Size(notchW, notchH),
                        cornerRadius = CornerRadius(1.5.dp.toPx())
                    )

                    // Brushed aluminum wedge base + subtle thumb indent lip
                    drawRoundRect(
                        brush = Brush.horizontalGradient(
                            colors = if (palette.isDark) {
                                listOf(Color(0xFF473D43), Color(0xFF6B5D65), Color(0xFF473D43))
                            } else {
                                listOf(Color(0xFFC2B3B1), Color(0xFFE7DDDC), Color(0xFFC2B3B1))
                            }
                        ),
                        topLeft = Offset(size.width * 0.02f, baseY),
                        size = Size(size.width * 0.96f, 5.5.dp.toPx()),
                        cornerRadius = CornerRadius(3.dp.toPx())
                    )
                    val lipW = size.width * 0.16f
                    drawRoundRect(
                        color = if (palette.isDark) Color(0xFF2B2328) else Color(0xFFA79796),
                        topLeft = Offset(size.width / 2f - lipW / 2f, baseY),
                        size = Size(lipW, 2.dp.toPx()),
                        cornerRadius = CornerRadius(1.5.dp.toPx())
                    )

                    // Live MacBook circular battery / status ring inside the OLED display
                    val ringR = screenH * 0.31f
                    drawCircle(
                        color = Color.White.copy(alpha = 0.14f),
                        radius = ringR,
                        center = displayCenter,
                        style = Stroke(width = 3.2.dp.toPx())
                    )
                    drawArc(
                        color = ringColor,
                        startAngle = -90f,
                        sweepAngle = animatedSweep,
                        useCenter = false,
                        topLeft = Offset(displayCenter.x - ringR, displayCenter.y - ringR),
                        size = Size(ringR * 2, ringR * 2),
                        style = Stroke(width = 3.2.dp.toPx(), cap = StrokeCap.Round)
                    )
                }

                // Live charging bolt centered inside the MacBook battery ring
                if (macIsCharging && connected && !isBlocked) {
                    Icon(
                        imageVector = Icons.Rounded.Bolt,
                        contentDescription = "MacBook Charging",
                        tint = ringColor,
                        modifier = Modifier
                            .padding(bottom = 14.dp)
                            .size(17.dp)
                    )
                }
            }

            // Right Hero Column
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = readiness.badge,
                    style = MaterialTheme.typography.labelSmall,
                    color = accent,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    text = macName,
                    style = MaterialTheme.typography.titleMedium,
                    color = palette.inkPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                if (!isBlocked) {
                    Spacer(Modifier.height(4.dp))
                    if (connected && macBatteryPct != null) {
                        val metricStyle = if (macBatteryPct >= 100) {
                            MaterialTheme.typography.displayLarge.copy(
                                fontSize = 44.sp,
                                lineHeight = 46.sp,
                                letterSpacing = (-1.8).sp
                            )
                        } else {
                            MaterialTheme.typography.displayLarge.copy(
                                fontSize = 50.sp,
                                lineHeight = 52.sp
                            )
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            RollingMetricText(
                                text = "$macBatteryPct%",
                                style = metricStyle,
                                color = palette.inkPrimary,
                                reducedMotion = reducedMotion
                            )
                            if (macIsCharging) {
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier
                                        .size(24.dp)
                                        .clip(CircleShape)
                                        .background(palette.signalMint.copy(alpha = if (palette.isDark) 0.20f else 0.14f))
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Bolt,
                                        contentDescription = "Charging",
                                        tint = palette.signalMint,
                                        modifier = Modifier.size(15.dp)
                                    )
                                }
                            }
                        }
                    } else {
                        AnimatedContent(
                            targetState = readiness.title,
                            transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(160)) },
                            label = "macHeroWord"
                        ) { word ->
                            Text(
                                text = word,
                                style = MaterialTheme.typography.headlineLarge,
                                color = palette.inkPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = when {
                            !connected -> readiness.subtitle
                            macBatteryPct == null -> "Connected · Tap to ping"
                            macIsCharging -> "Charging · Tap to ping"
                            else -> "On battery · Tap to ping"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.inkSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                } else {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = readiness.subtitle,
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.inkSecondary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        // Full-width Radio/Permission Alert Block when blocked — guarantees zero clipping at 360dp / 1080px
        if (isBlocked) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(palette.safetyOrange.copy(alpha = if (palette.isDark) 0.14f else 0.09f))
                    .border(1.dp, palette.safetyOrange.copy(alpha = 0.36f), RoundedCornerShape(18.dp))
                    .padding(start = 14.dp, end = 10.dp, top = 11.dp, bottom = 11.dp)
            ) {
                Text(
                    text = readiness.title,
                    style = MaterialTheme.typography.titleLarge.copy(
                        fontSize = 18.sp,
                        lineHeight = 22.sp,
                        fontWeight = FontWeight.Bold
                    ),
                    color = palette.inkPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )

                if (readiness.ctaLabel.isNotBlank()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier
                            .scale(ctaScale)
                            .defaultMinSize(minHeight = 40.dp)
                            .clip(CircleShape)
                            .background(palette.safetyOrange)
                            .semantics {
                                contentDescription = "${readiness.ctaLabel}, ${readiness.title}"
                                role = Role.Button
                            }
                            .clickable(
                                interactionSource = ctaInteraction,
                                indication = null
                            ) {
                                tactile.confirm()
                                onReadinessAction(readiness.action)
                            }
                            .padding(horizontal = 14.dp, vertical = 9.dp)
                    ) {
                        Text(
                            text = readiness.ctaLabel,
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                            color = if (palette.isDark) Color(0xFF1F0E03) else Color.White
                        )
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                            contentDescription = null,
                            tint = if (palette.isDark) Color(0xFF1F0E03) else Color.White,
                            modifier = Modifier.size(13.dp)
                        )
                    }
                }
            }
        }
    }
}
