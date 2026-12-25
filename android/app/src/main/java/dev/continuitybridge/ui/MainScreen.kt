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
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.ContentPasteGo
import androidx.compose.material.icons.rounded.FileUpload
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import dev.continuitybridge.core.BridgeUiState
import dev.continuitybridge.core.HotspotStatus
import dev.continuitybridge.core.LinkTransport
import dev.continuitybridge.ui.components.FloatingRewardToast
import dev.continuitybridge.ui.components.RollingMetricText
import dev.continuitybridge.ui.components.SettingsAndActivitySheet
import dev.continuitybridge.ui.components.SlideToBeamHotspotLatch
import dev.continuitybridge.ui.components.rememberReducedMotion
import dev.continuitybridge.ui.components.rememberTactileEngine
import dev.continuitybridge.ui.theme.GlassPalette
import dev.continuitybridge.ui.theme.LocalGlassPalette

/**
 * Warm Glass mobile companion screen designed specifically for Android → Mac:
 * - Features a live MacBook silhouette displaying your MacBook's real battery & charging ring (never mirrors phone battery).
 * - Adapts seamlessly between Warm Blush Porcelain Glass (light) and Smoked Rose Glass (dark).
 * - Keeps the main surface serene: MacBook status card, ceramic Slide-to-Beam latch, and 2-tile Share/Clipboard dock.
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

    val palette = LocalGlassPalette.current
    val reducedMotion = rememberReducedMotion()
    val tactile = rememberTactileEngine(soundEnabled = state.soundEffectsEnabled)
    val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val isActiveOnScreen = lifecycleState.isAtLeast(Lifecycle.State.STARTED)

    val canvasTop by animateColorAsState(
        targetValue = when {
            state.hotspotStatus == HotspotStatus.ACTIVE -> palette.canvasBeaming
            state.isConnected -> palette.canvasLinked
            else -> palette.canvasStandby
        },
        animationSpec = tween(680),
        label = "canvasTop"
    )
    val heroAccent by animateColorAsState(
        targetValue = when {
            state.hotspotStatus == HotspotStatus.ACTIVE -> palette.signalMint
            state.isConnected -> palette.roseAccent
            else -> palette.signalCyan
        },
        animationSpec = tween(550),
        label = "heroAccent"
    )

    val pulseProgress = if (!reducedMotion && isActiveOnScreen && (!state.isConnected || state.hotspotStatus == HotspotStatus.ACTIVE || state.hotspotStatus == HotspotStatus.STARTING)) {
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
        0.35f
    }

    val transportBadge = when {
        state.hotspotStatus == HotspotStatus.ACTIVE -> "BEAMING"
        state.transport == LinkTransport.WIFI_AND_BLE -> "LINKED · WI-FI + BT"
        state.transport == LinkTransport.WIFI -> "LINKED · WI-FI"
        state.transport == LinkTransport.BLE -> "LINKED · BLUETOOTH"
        else -> "WAITING FOR MAC"
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(canvasTop, palette.canvasStandby)))
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(18.dp),
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 14.dp)
        ) {
            // 1. Whisper Top Bar (no duplicate phone battery)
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
                    color = palette.inkPrimary,
                    modifier = Modifier.weight(1f)
                )
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(palette.plate)
                        .border(1.dp, palette.rimHighlight, CircleShape)
                        .clickable {
                            tactile.tick()
                            showSettingsSheet = true
                        }
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Tune,
                        contentDescription = "Settings",
                        tint = palette.inkPrimary,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            // 2. Physical MacBook Device Hero Card (Shows MacBook's Live Battery Ring!)
            MacBookHeroCard(
                macName = state.peerName?.takeIf { it.isNotBlank() } ?: "MacBook",
                transportBadge = transportBadge,
                macBatteryPct = state.peerBatteryPct,
                macIsCharging = state.peerIsCharging,
                macBatteryLabel = state.macBatteryLabel,
                connected = state.isConnected,
                accent = heroAccent,
                palette = palette,
                pulseProgress = pulseProgress,
                reducedMotion = reducedMotion,
                onTapRefresh = {
                    tactile.confirm()
                    onPulseBeacon()
                }
            )

            // 3. Signature Machined Ceramic Slide-to-Beam Latch
            SlideToBeamHotspotLatch(
                status = state.hotspotStatus,
                ssid = state.hotspotSsid,
                readyForSilentControl = state.backgroundBridgeReady,
                reducedMotion = reducedMotion,
                tactile = tactile,
                onToggleHotspot = onToggleHotspot
            )

            // 4. Compact 2-Tile Mobile → Mac Action Dock
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                GlassActionTile(
                    icon = Icons.Rounded.FileUpload,
                    iconTint = heroAccent,
                    title = if (state.activeTransferLabel != null) "Beaming…" else "Send File",
                    subtitle = state.activeTransferLabel ?: "Photos & files",
                    palette = palette,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        tactile.confirm()
                        if (!state.isConnected) {
                            onShowToast("Connect to your Mac first", true)
                        } else {
                            onSendFileClick()
                        }
                    }
                )
                GlassActionTile(
                    icon = Icons.Rounded.ContentPasteGo,
                    iconTint = palette.signalCyan,
                    title = "Send Clip",
                    subtitle = if (state.isConnected) "Push to Mac" else "Offline",
                    palette = palette,
                    modifier = Modifier.weight(1f),
                    onClick = {
                        tactile.confirm()
                        onPushClipboard()
                    }
                )
            }

            // 5. Quiet Armed Capability Whisper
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
                    .padding(vertical = 6.dp)
            ) {
                val activeFeatures = buildList {
                    if (state.clipboardSyncEnabled) add("Clipboard")
                    if (state.otpSyncEnabled && state.notificationListenerEnabled) add("2FA")
                    add("File Drop")
                }.joinToString("  ·  ")
                Text(
                    text = activeFeatures,
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.inkTertiary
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

@Composable
private fun MacBookHeroCard(
    macName: String,
    transportBadge: String,
    macBatteryPct: Int?,
    macIsCharging: Boolean,
    macBatteryLabel: String,
    connected: Boolean,
    accent: Color,
    palette: GlassPalette,
    pulseProgress: Float,
    reducedMotion: Boolean,
    onTapRefresh: () -> Unit
) {
    val shape = RoundedCornerShape(28.dp)
    val ringColor = when {
        macIsCharging -> palette.signalMint
        (macBatteryPct ?: 100) <= 20 -> palette.signalRed
        else -> accent
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(palette.plate)
            .border(
                width = 1.dp,
                brush = Brush.linearGradient(
                    listOf(accent.copy(alpha = 0.40f), palette.rimHighlight, palette.hairline)
                ),
                shape = shape
            )
            .semantics {
                contentDescription = "$macName, $transportBadge, $macBatteryLabel. Tap to refresh."
                role = Role.Button
            }
            .clickable(onClick = onTapRefresh)
            .padding(20.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(18.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            // Physical MacBook Silhouette with Live Battery Ring on its Display
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.size(width = 104.dp, height = 84.dp)
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val lidW = size.width * 0.80f
                    val lidH = size.height * 0.68f
                    val lidLeft = (size.width - lidW) / 2f
                    val lidTop = size.height * 0.08f
                    val screenInset = 4.dp.toPx()

                    // Subtle ambient halo behind the MacBook
                    if (!reducedMotion && connected) {
                        drawCircle(
                            color = accent.copy(alpha = (1f - pulseProgress) * 0.14f),
                            radius = size.minDimension * (0.42f + pulseProgress * 0.16f),
                            center = Offset(size.width / 2f, lidTop + lidH / 2f)
                        )
                    }

                    // Anodized MacBook lid chassis
                    drawRoundRect(
                        color = if (palette.isDark) Color(0xFF3A3035) else Color(0xFFD6C7C6),
                        topLeft = Offset(lidLeft, lidTop),
                        size = Size(lidW, lidH),
                        cornerRadius = CornerRadius(9.dp.toPx())
                    )
                    // Inner glass display
                    drawRoundRect(
                        color = if (palette.isDark) Color(0xFF140F13) else Color(0xFF23181D),
                        topLeft = Offset(lidLeft + screenInset, lidTop + screenInset),
                        size = Size(lidW - screenInset * 2, lidH - screenInset * 2),
                        cornerRadius = CornerRadius(6.dp.toPx())
                    )
                    // Slim aluminum wedge base
                    val baseY = lidTop + lidH + 2.dp.toPx()
                    drawRoundRect(
                        color = if (palette.isDark) Color(0xFF564A50) else Color(0xFFC4B3B2),
                        topLeft = Offset(size.width * 0.03f, baseY),
                        size = Size(size.width * 0.94f, 5.5.dp.toPx()),
                        cornerRadius = CornerRadius(3.dp.toPx())
                    )

                    // Live MacBook battery progress ring centered inside the MacBook screen
                    val ringCenter = Offset(size.width / 2f, lidTop + lidH / 2f)
                    val ringR = lidH * 0.30f
                    drawCircle(
                        color = Color.White.copy(alpha = 0.14f),
                        radius = ringR,
                        center = ringCenter,
                        style = Stroke(width = 3.2.dp.toPx())
                    )
                    val sweep = if (connected && macBatteryPct != null) {
                        (macBatteryPct.coerceIn(0, 100) / 100f) * 360f
                    } else if (connected) {
                        270f
                    } else {
                        90f
                    }
                    drawArc(
                        color = ringColor,
                        startAngle = -90f,
                        sweepAngle = sweep,
                        useCenter = false,
                        topLeft = Offset(ringCenter.x - ringR, ringCenter.y - ringR),
                        size = Size(ringR * 2, ringR * 2),
                        style = Stroke(width = 3.2.dp.toPx(), cap = StrokeCap.Round)
                    )
                }

                // Battery bolt or tiny live % inside MacBook screen
                if (macIsCharging && connected) {
                    Icon(
                        imageVector = Icons.Rounded.Bolt,
                        contentDescription = "Charging",
                        tint = ringColor,
                        modifier = Modifier
                            .padding(bottom = 12.dp)
                            .size(16.dp)
                    )
                }
            }

            // Right telemetry column: MacBook name + Giant MacBook battery %
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = transportBadge,
                    style = MaterialTheme.typography.labelSmall,
                    color = accent,
                    maxLines = 1
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = macName,
                    style = MaterialTheme.typography.titleMedium,
                    color = palette.inkPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(6.dp))
                if (connected && macBatteryPct != null) {
                    RollingMetricText(
                        text = "$macBatteryPct%",
                        style = MaterialTheme.typography.displayLarge,
                        color = palette.inkPrimary,
                        reducedMotion = reducedMotion
                    )
                } else {
                    AnimatedContent(
                        targetState = if (connected) "Linked" else "Waiting",
                        transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(160)) },
                        label = "macHeroWord"
                    ) { word ->
                        Text(
                            text = word,
                            style = MaterialTheme.typography.displayLarge,
                            color = palette.inkPrimary,
                            maxLines = 1
                        )
                    }
                }
                Spacer(Modifier.height(2.dp))
                Text(
                    text = macBatteryLabel,
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.inkSecondary,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
private fun GlassActionTile(
    icon: ImageVector,
    iconTint: Color,
    title: String,
    subtitle: String,
    palette: GlassPalette,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(22.dp)
    Column(
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = modifier
            .clip(shape)
            .background(palette.plate)
            .border(1.dp, palette.rimHighlight, shape)
            .clickable(onClick = onClick)
            .padding(16.dp)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(36.dp)
                .clip(RoundedCornerShape(11.dp))
                .background(iconTint.copy(alpha = 0.16f))
        ) {
            Icon(icon, contentDescription = null, tint = iconTint, modifier = Modifier.size(19.dp))
        }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = palette.inkPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = palette.inkSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
