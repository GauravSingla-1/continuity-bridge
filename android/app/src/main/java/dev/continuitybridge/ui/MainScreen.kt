package dev.continuitybridge.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentPasteGo
import androidx.compose.material.icons.rounded.Key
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import dev.continuitybridge.core.BridgeUiState
import dev.continuitybridge.core.HotspotStatus
import dev.continuitybridge.ui.components.BeamFileCard
import dev.continuitybridge.ui.components.FloatingRewardToast
import dev.continuitybridge.ui.components.MachinedPlate
import dev.continuitybridge.ui.components.RowHairline
import dev.continuitybridge.ui.components.SettingsAndActivitySheet
import dev.continuitybridge.ui.components.SlideToBeamHotspotLatch
import dev.continuitybridge.ui.components.TactileToggleRow
import dev.continuitybridge.ui.components.TransceiverHeroDeck
import dev.continuitybridge.ui.components.rememberReducedMotion
import dev.continuitybridge.ui.components.rememberTactileEngine
import dev.continuitybridge.ui.theme.BridgeColors

/**
 * Calm, zero-extra-app Continuity deck for Samsung Galaxy:
 * Once started, works silently in the background — even with the phone locked in your pocket.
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

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(canvasTop, BridgeColors.CanvasStandby)))
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 18.dp, vertical = 12.dp)
        ) {
            // Minimal Header with unified ContinuityBridge brand mark
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                BrandMarkBadge(accent = heroAccent)
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Continuity",
                        style = MaterialTheme.typography.headlineLarge
                    )
                    Text(
                        text = state.localDeviceName.uppercase(),
                        style = MaterialTheme.typography.labelSmall,
                        color = BridgeColors.InkTertiary
                    )
                }
                HardwareIconButton(
                    icon = Icons.Rounded.Tune,
                    contentDescription = "Settings",
                    onClick = {
                        tactile.tick()
                        showSettingsSheet = true
                    }
                )
            }

            // Hero Deck (giant status + live battery + interactive magnetic puck)
            TransceiverHeroDeck(
                state = state,
                accent = heroAccent,
                reducedMotion = reducedMotion,
                tactile = tactile,
                onPulseBeacon = onPulseBeacon
            )

            // Signature Slide-to-Beam Instant Hotspot Latch (100% silent background toggle!)
            SlideToBeamHotspotLatch(
                status = state.hotspotStatus,
                ssid = state.hotspotSsid,
                readyForSilentControl = state.backgroundBridgeReady,
                reducedMotion = reducedMotion,
                tactile = tactile,
                onToggleHotspot = onToggleHotspot
            )

            // Clean Sync Controls
            MachinedPlate {
                TactileToggleRow(
                    icon = Icons.Rounded.ContentPasteGo,
                    iconTint = BridgeColors.SignalCyan,
                    title = "Universal Clipboard",
                    subtitle = if (state.backgroundBridgeReady) {
                        "Automatic two-way copy & paste in any app"
                    } else {
                        "Copy on Mac, paste here automatically"
                    },
                    checked = state.clipboardSyncEnabled,
                    tactile = tactile,
                    trailingActionLabel = if (!state.backgroundBridgeReady && state.isConnected) "Send" else null,
                    onTrailingAction = onPushClipboard,
                    onCheckedChange = onToggleClipboard
                )
                RowHairline()
                TactileToggleRow(
                    icon = Icons.Rounded.Key,
                    iconTint = BridgeColors.SafetyOrange,
                    title = "2FA Auto-Fill",
                    subtitle = if (state.notificationListenerEnabled) {
                        "SMS verification codes beam to Mac"
                    } else {
                        "Tap to allow SMS verification codes"
                    },
                    checked = state.otpSyncEnabled,
                    tactile = tactile,
                    onCheckedChange = { enabled ->
                        if (enabled && !state.notificationListenerEnabled) {
                            onOtpListenerAction()
                        } else {
                            onToggleOtp(enabled)
                        }
                    }
                )
            }

            // Send Photo / File Card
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

            Spacer(Modifier.height(64.dp))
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

@Composable
private fun BrandMarkBadge(accent: Color) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(40.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(
                Brush.linearGradient(
                    listOf(Color(0xFF212931), Color(0xFF0E1217))
                )
            )
            .border(1.dp, BridgeColors.RimHighlight, RoundedCornerShape(12.dp))
    ) {
        Canvas(modifier = Modifier.size(26.dp)) {
            val cy = size.height / 2f
            val offset = size.width * 0.19f
            val r = size.minDimension * 0.27f
            val sw = size.minDimension * 0.11f
            drawCircle(
                color = BridgeColors.Ceramic,
                radius = r,
                center = Offset(size.width / 2f - offset, cy),
                style = Stroke(width = sw)
            )
            drawCircle(
                color = accent,
                radius = r,
                center = Offset(size.width / 2f + offset, cy),
                style = Stroke(width = sw)
            )
            drawCircle(
                color = accent,
                radius = size.minDimension * 0.065f,
                center = Offset(size.width / 2f, cy)
            )
        }
    }
}

@Composable
private fun HardwareIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(44.dp)
            .clip(CircleShape)
            .background(BridgeColors.Plate)
            .border(1.dp, BridgeColors.RimHighlight, CircleShape)
            .clickable(onClick = onClick)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = BridgeColors.InkPrimary,
            modifier = Modifier.size(20.dp)
        )
    }
}
