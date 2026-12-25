package dev.continuitybridge.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import dev.continuitybridge.core.BridgeUiState
import dev.continuitybridge.core.HotspotStatus
import dev.continuitybridge.ui.components.BeamFileCard
import dev.continuitybridge.ui.components.FloatingRewardToast
import dev.continuitybridge.ui.components.RollingMetricText
import dev.continuitybridge.ui.components.SettingsAndActivitySheet
import dev.continuitybridge.ui.components.SlideToBeamHotspotLatch
import dev.continuitybridge.ui.components.rememberReducedMotion
import dev.continuitybridge.ui.components.rememberTactileEngine
import dev.continuitybridge.ui.theme.BridgeColors

/**
 * Minimalist anodized transceiver screen for Android.
 * Removes permanent settings toggle clutter (Universal Clipboard & 2FA live quietly inside Settings),
 * eliminates duplicate status boxes, and lets the hero state + ceramic slide-to-beam latch breathe.
 */
@Composable
fun MainScreen(
    state: BridgeUiState,
    onPulseBeacon: () -> Unit,
    onToggleHotspot: () -> Unit,
    onPushClipboard: () -> Unit,
    onToggleClipboard: (Boolean) -> Unit,
    onToggleOtp: (Boolean) -> Unit,
    onToggleSounds: (Boolean) -> Unit,
    onSendFileClick: () -> Unit,
    onPairBluetooth: () -> Unit,
    onOtpListenerAction: () -> Unit,
    onBatteryAction: () -> Unit,
    onCopyActivity: (String) -> Unit,
    onShowToast: (String, Boolean) -> Unit
) {
    var showSettingsSheet by remember { mutableStateOf(false) }

    val reducedMotion = rememberReducedMotion()
    val tactile = rememberTactileEngine(soundEnabled = state.soundEffectsEnabled)
    val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val isActiveOnScreen = lifecycleState.isAtLeast(Lifecycle.State.STARTED)

    val canvasTop by animateColorAsState(
        targetValue = when {
            state.hotspotStatus == HotspotStatus.ACTIVE -> BridgeColors.CanvasBeaming
            state.isConnected -> BridgeColors.CanvasLinked
            else -> BridgeColors.CanvasStandby
        },
        animationSpec = tween(680),
        label = "canvasTop"
    )
    val heroAccent by animateColorAsState(
        targetValue = when {
            state.hotspotStatus == HotspotStatus.ACTIVE -> BridgeColors.SignalLime
            state.isConnected -> BridgeColors.SignalMint
            else -> BridgeColors.SignalCyan
        },
        animationSpec = tween(550),
        label = "heroAccent"
    )

    val waveProgress = if (!reducedMotion && isActiveOnScreen && (state.hotspotStatus == HotspotStatus.ACTIVE || state.hotspotStatus == HotspotStatus.STARTING || !state.isConnected)) {
        val infinite = rememberInfiniteTransition(label = "heroRfWave")
        infinite.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(2600, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "wave"
        ).value
    } else {
        0.35f
    }

    val heroWord = when {
        state.hotspotStatus == HotspotStatus.ACTIVE -> "Beaming"
        state.hotspotStatus == HotspotStatus.STARTING -> "Starting"
        state.isConnected -> "Linked"
        else -> "Waiting"
    }

    val heroSubtitle = when {
        state.hotspotStatus == HotspotStatus.ACTIVE ->
            state.hotspotSsid ?: "Sharing internet"
        state.isConnected ->
            state.peerName ?: "Connected to Mac"
        else ->
            "Keep your Mac nearby"
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(canvasTop, BridgeColors.CanvasStandby)))
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(20.dp),
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 22.dp, vertical = 14.dp)
        ) {
            // 1. Quiet Whisper Top Bar
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(heroAccent)
                )
                Spacer(Modifier.width(9.dp))
                Text(
                    text = "Continuity",
                    style = MaterialTheme.typography.titleMedium,
                    color = BridgeColors.InkPrimary,
                    modifier = Modifier.weight(1f)
                )
                RollingMetricText(
                    text = "${state.batteryPct}%",
                    style = MaterialTheme.typography.labelMedium,
                    color = BridgeColors.InkSecondary,
                    reducedMotion = reducedMotion
                )
                Spacer(Modifier.width(12.dp))
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(BridgeColors.Plate)
                        .border(1.dp, BridgeColors.RimHighlight, CircleShape)
                        .clickable {
                            tactile.tick()
                            showSettingsSheet = true
                        }
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Tune,
                        contentDescription = "Settings",
                        tint = BridgeColors.InkPrimary,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            // 2. Open Serene Hero Canvas (Tap to gently pulse/refresh Mac link)
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(172.dp)
                    .semantics {
                        contentDescription = "$heroWord. $heroSubtitle. Tap to refresh connection."
                        role = Role.Button
                    }
                    .clickable {
                        tactile.confirm()
                        onPulseBeacon()
                    }
            ) {
                if (!reducedMotion && (state.hotspotStatus == HotspotStatus.ACTIVE || state.hotspotStatus == HotspotStatus.STARTING || !state.isConnected)) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val center = Offset(size.width / 2f, size.height / 2f)
                        val r1 = size.minDimension * (0.28f + waveProgress * 0.34f)
                        val r2 = size.minDimension * (0.28f + ((waveProgress + 0.5f) % 1f) * 0.34f)
                        drawCircle(
                            color = heroAccent.copy(alpha = (1f - waveProgress) * 0.24f),
                            radius = r1,
                            center = center,
                            style = Stroke(width = 1.2.dp.toPx())
                        )
                        drawCircle(
                            color = heroAccent.copy(alpha = (1f - ((waveProgress + 0.5f) % 1f)) * 0.24f),
                            radius = r2,
                            center = center,
                            style = Stroke(width = 1.2.dp.toPx())
                        )
                    }
                }

                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    AnimatedContent(
                        targetState = heroWord,
                        transitionSpec = { fadeIn(tween(240)) togetherWith fadeOut(tween(160)) },
                        label = "heroStatus"
                    ) { word ->
                        Text(
                            text = word,
                            style = MaterialTheme.typography.displayLarge,
                            color = BridgeColors.InkPrimary,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = heroSubtitle,
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (state.hotspotStatus == HotspotStatus.ACTIVE) heroAccent else BridgeColors.InkSecondary
                    )
                }
            }

            // 3. Signature Machined Ceramic Slide-to-Beam Latch
            SlideToBeamHotspotLatch(
                status = state.hotspotStatus,
                ssid = state.hotspotSsid,
                readyForSilentControl = state.backgroundBridgeReady,
                reducedMotion = reducedMotion,
                tactile = tactile,
                onToggleHotspot = onToggleHotspot
            )

            // 4. Tactile Send Photo / File Card (with animated sweeping beam glow while transferring)
            BeamFileCard(
                progress = state.activeTransferProgress,
                label = state.activeTransferLabel,
                connected = state.isConnected,
                reducedMotion = reducedMotion,
                tactile = tactile,
                onClick = {
                    if (!state.isConnected) {
                        onShowToast("Connect to your Mac first", true)
                    } else {
                        onSendFileClick()
                    }
                }
            )

            // 5. Quiet Armed Capability Whisper (opens Settings if tapped)
            Row(
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .clickable {
                        tactile.tick()
                        showSettingsSheet = true
                    }
                    .padding(vertical = 8.dp)
            ) {
                val activeFeatures = buildList {
                    if (state.clipboardSyncEnabled) add("Clipboard")
                    if (state.otpSyncEnabled && state.notificationListenerEnabled) add("2FA")
                    add("File Drop")
                }.joinToString("  ·  ")
                Text(
                    text = activeFeatures,
                    style = MaterialTheme.typography.labelSmall,
                    color = BridgeColors.InkTertiary
                )
            }

            Spacer(Modifier.height(48.dp))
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

        if (showSettingsSheet) {
            SettingsAndActivitySheet(
                state = state,
                tactile = tactile,
                onToggleClipboard = onToggleClipboard,
                onPushClipboard = onPushClipboard,
                onToggleOtp = { enabled ->
                    if (enabled && !state.notificationListenerEnabled) {
                        onOtpListenerAction()
                    } else {
                        onToggleOtp(enabled)
                    }
                },
                onPairBluetooth = {
                    showSettingsSheet = false
                    onPairBluetooth()
                },
                onOtpListenerAction = onOtpListenerAction,
                onBatteryAction = onBatteryAction,
                onToggleSounds = onToggleSounds,
                onCopyActivity = onCopyActivity,
                onDismiss = { showSettingsSheet = false }
            )
        }
    }
}
