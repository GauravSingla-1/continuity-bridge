package dev.continuitybridge.ui.components

import android.graphics.Bitmap
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentPasteGo
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.LaptopMac
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.WifiTethering
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import dev.continuitybridge.core.ActivityEntry
import dev.continuitybridge.core.ActivityKind
import dev.continuitybridge.core.BleLinkState
import dev.continuitybridge.core.BridgeUiState
import dev.continuitybridge.core.ShizukuHealth
import dev.continuitybridge.ui.theme.BridgeColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Calm, spacious Apple-style device presence ring.
 * Gently breathes when connected or searching — zero technical jargon.
 */
@Composable
fun DevicePresenceHero(
    linkState: BleLinkState,
    peerName: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val haptic = LocalHapticFeedback.current
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.96f else 1f,
        animationSpec = spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMediumLow),
        label = "heroScale"
    )

    val tint by animateColorAsState(
        targetValue = when (linkState) {
            BleLinkState.CONNECTED -> BridgeColors.Green
            BleLinkState.ADVERTISING, BleLinkState.CONNECTING -> BridgeColors.Blue
            BleLinkState.ERROR -> BridgeColors.Amber
            BleLinkState.IDLE -> BridgeColors.TextTertiary
        },
        animationSpec = tween(500, easing = FastOutSlowInEasing),
        label = "heroTint"
    )

    val infinite = rememberInfiniteTransition(label = "breathing")
    val breathe by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(2600, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "breathe"
    )

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier
            .fillMaxWidth()
            .clickable(interactionSource = interactionSource, indication = null) {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onClick()
            }
            .padding(vertical = 18.dp)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(132.dp)
                .scale(scale)
        ) {
            Canvas(modifier = Modifier.matchParentSize()) {
                val center = Offset(size.width / 2f, size.height / 2f)
                val coreRadius = size.minDimension * 0.34f

                // Soft breathing aura
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            tint.copy(alpha = 0.24f + breathe * 0.12f),
                            Color.Transparent
                        ),
                        center = center,
                        radius = size.minDimension * (0.48f + breathe * 0.04f)
                    ),
                    radius = size.minDimension * 0.52f,
                    center = center
                )

                // Subtle single halo ring
                if (linkState == BleLinkState.CONNECTED || linkState == BleLinkState.ADVERTISING) {
                    drawCircle(
                        color = tint.copy(alpha = 0.22f + breathe * 0.18f),
                        radius = coreRadius + (6.dp.toPx() + breathe * 6.dp.toPx()),
                        center = center,
                        style = Stroke(width = 1.5.dp.toPx())
                    )
                }

                // Clean elevated sphere
                drawCircle(
                    color = BridgeColors.SurfaceElevated,
                    radius = coreRadius,
                    center = center
                )
                drawCircle(
                    color = tint.copy(alpha = 0.45f),
                    radius = coreRadius,
                    center = center,
                    style = Stroke(width = 1.2.dp.toPx())
                )
            }

            Icon(
                imageVector = if (linkState == BleLinkState.CONNECTED) Icons.Rounded.LaptopMac else Icons.Rounded.Link,
                contentDescription = "Mac connection",
                tint = tint,
                modifier = Modifier.size(34.dp)
            )
        }

        Spacer(Modifier.height(10.dp))

        AnimatedContent(
            targetState = linkState,
            transitionSpec = { fadeIn(tween(240)) togetherWith fadeOut(tween(180)) },
            label = "peerLabel"
        ) { state ->
            Text(
                text = when (state) {
                    BleLinkState.CONNECTED -> peerName ?: "MacBook"
                    BleLinkState.ADVERTISING -> "Ready for Mac"
                    BleLinkState.CONNECTING -> "Connecting…"
                    BleLinkState.ERROR -> "Bluetooth Off"
                    BleLinkState.IDLE -> "Tap to Connect"
                },
                style = MaterialTheme.typography.titleLarge
            )
        }

        Spacer(Modifier.height(4.dp))

        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(tint)
            )
            Text(
                text = when (linkState) {
                    BleLinkState.CONNECTED -> "Connected"
                    BleLinkState.ADVERTISING -> "Discoverable nearby"
                    BleLinkState.CONNECTING -> "Pairing securely"
                    BleLinkState.ERROR -> "Enable Bluetooth to link"
                    BleLinkState.IDLE -> "Not connected"
                },
                style = MaterialTheme.typography.bodyMedium
            )
        }
    }
}

/**
 * Clean Apple-style grouped surface card with soft rounded corners.
 */
@Composable
fun GroupedCard(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(BridgeColors.Surface),
        content = content
    )
}

/**
 * Standard Apple Settings-style icon badge (colored rounded square + white glyph).
 */
@Composable
fun AppIconBadge(
    icon: ImageVector,
    color: Color,
    modifier: Modifier = Modifier
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(34.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(color)
    ) {
        Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(19.dp))
    }
}

@Composable
fun ToggleControlRow(
    icon: ImageVector,
    iconBg: Color,
    title: String,
    subtitle: String,
    checked: Boolean,
    enabled: Boolean = true,
    onCheckedChange: (Boolean) -> Unit
) {
    val haptic = LocalHapticFeedback.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled) {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onCheckedChange(!checked)
            }
            .padding(horizontal = 16.dp, vertical = 14.dp)
    ) {
        AppIconBadge(icon = icon, color = iconBg)
        Spacer(Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(subtitle, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(10.dp))
        Switch(
            checked = checked,
            enabled = enabled,
            onCheckedChange = {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onCheckedChange(it)
            },
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = BridgeColors.Green,
                uncheckedThumbColor = Color.White,
                uncheckedTrackColor = Color(0xFF39393D),
                uncheckedBorderColor = Color.Transparent,
                checkedBorderColor = Color.Transparent
            )
        )
    }
}

@Composable
fun ActionRow(
    icon: ImageVector,
    iconBg: Color,
    title: String,
    subtitle: String,
    onClick: () -> Unit
) {
    val haptic = LocalHapticFeedback.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                onClick()
            }
            .padding(horizontal = 16.dp, vertical = 14.dp)
    ) {
        AppIconBadge(icon = icon, color = iconBg)
        Spacer(Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(subtitle, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Icon(
            imageVector = Icons.Rounded.ChevronRight,
            contentDescription = null,
            tint = BridgeColors.TextTertiary,
            modifier = Modifier.size(20.dp)
        )
    }
}

@Composable
fun RowHairline() {
    HorizontalDivider(
        color = BridgeColors.Hairline,
        thickness = 0.7.dp,
        modifier = Modifier.padding(start = 64.dp)
    )
}

@Composable
fun SetupPromptPill(
    remainingCount: Int,
    onClick: () -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(BridgeColors.Amber.copy(alpha = 0.14f))
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 13.dp)
    ) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(BridgeColors.Amber)
        )
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text("Finish Setup", style = MaterialTheme.typography.titleMedium, color = BridgeColors.TextPrimary)
            Text(
                "$remainingCount quick ${if (remainingCount == 1) "step" else "steps"} to enable Hotspot & 2FA",
                style = MaterialTheme.typography.bodyMedium,
                color = BridgeColors.Amber.copy(alpha = 0.9f)
            )
        }
        Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = BridgeColors.Amber)
    }
}

@Composable
fun TransferProgressBanner(progress: Float, label: String) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(BridgeColors.SurfaceElevated)
            .padding(14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.FileUpload, contentDescription = null, tint = BridgeColors.Blue, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(label, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("${(progress * 100).toInt()}%", style = MaterialTheme.typography.labelMedium, color = BridgeColors.Blue)
        }
        Spacer(Modifier.height(8.dp))
        LinearProgressIndicator(
            progress = { progress.coerceIn(0f, 1f) },
            color = BridgeColors.Blue,
            trackColor = Color(0xFF2C2C2E),
            modifier = Modifier
                .fillMaxWidth()
                .height(5.dp)
                .clip(RoundedCornerShape(3.dp))
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SetupAndSettingsSheet(
    state: BridgeUiState,
    onShizukuAction: () -> Unit,
    onOtpListenerAction: () -> Unit,
    onBatteryAction: () -> Unit,
    onCopyActivity: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = BridgeColors.Surface,
        contentColor = BridgeColors.TextPrimary
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 8.dp)
        ) {
            Text("Setup & Details", style = MaterialTheme.typography.titleLarge)
            Text(
                "Grant these once so your Samsung phone works smoothly in the background.",
                style = MaterialTheme.typography.bodyMedium
            )

            GroupedCard {
                SetupStepRow(
                    title = "1. Shizuku Access",
                    subtitle = when (state.shizukuHealth) {
                        ShizukuHealth.READY -> "Connected · Instant Hotspot & Clipboard ready"
                        ShizukuHealth.PERMISSION_NEEDED -> "Tap to allow Shizuku permission"
                        ShizukuHealth.UNAVAILABLE -> "Open Shizuku → Start via Wireless Debugging"
                    },
                    done = state.shizukuHealth == ShizukuHealth.READY,
                    onClick = onShizukuAction
                )
                RowHairline()
                SetupStepRow(
                    title = "2. 2FA Code Access",
                    subtitle = if (state.notificationListenerEnabled) "Enabled · SMS codes forward to Mac" else "Tap to allow reading OTP notifications",
                    done = state.notificationListenerEnabled,
                    onClick = onOtpListenerAction
                )
                RowHairline()
                SetupStepRow(
                    title = "3. Unrestricted Battery",
                    subtitle = if (state.batteryOptimizationIgnored) "Enabled · Won't sleep on Samsung OneUI" else "Tap so Samsung doesn't pause the link",
                    done = state.batteryOptimizationIgnored,
                    onClick = onBatteryAction
                )
            }

            if (state.activityFeed.isNotEmpty()) {
                Spacer(Modifier.height(4.dp))
                Text("Recent Activity", style = MaterialTheme.typography.labelMedium)
                GroupedCard {
                    state.activityFeed.take(5).forEachIndexed { idx, entry ->
                        if (idx > 0) RowHairline()
                        ActivityRowCompact(entry = entry, onCopy = onCopyActivity)
                    }
                }
            }

            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun SetupStepRow(
    title: String,
    subtitle: String,
    done: Boolean,
    onClick: () -> Unit
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp)
    ) {
        Icon(
            imageVector = if (done) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
            contentDescription = null,
            tint = if (done) BridgeColors.Green else BridgeColors.Amber,
            modifier = Modifier.size(22.dp)
        )
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(subtitle, style = MaterialTheme.typography.bodyMedium)
        }
        if (!done) {
            Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = BridgeColors.TextTertiary)
        }
    }
}

@Composable
private fun ActivityRowCompact(entry: ActivityEntry, onCopy: (String) -> Unit) {
    val timeText = remember(entry.timestampMs) {
        SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(entry.timestampMs))
    }
    val icon = when (entry.kind) {
        ActivityKind.HOTSPOT -> Icons.Rounded.WifiTethering
        ActivityKind.CLIPBOARD -> Icons.Rounded.ContentPasteGo
        ActivityKind.OTP -> Icons.Rounded.Key
        ActivityKind.FILE_TRANSFER -> Icons.Rounded.FileUpload
        ActivityKind.SYSTEM -> Icons.Rounded.Shield
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = entry.copyableText != null) { entry.copyableText?.let(onCopy) }
            .padding(horizontal = 16.dp, vertical = 11.dp)
    ) {
        Icon(icon, contentDescription = null, tint = BridgeColors.TextSecondary, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(entry.title, style = MaterialTheme.typography.titleMedium, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(entry.subtitle, style = MaterialTheme.typography.bodyMedium, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (entry.copyableText != null) {
            Icon(Icons.Rounded.ContentCopy, contentDescription = "Copy", tint = BridgeColors.TextTertiary, modifier = Modifier.size(15.dp))
            Spacer(Modifier.width(8.dp))
        }
        Text(timeText, style = MaterialTheme.typography.labelSmall)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QrPairingSheet(
    deviceName: String,
    pairingUri: String,
    onPairCompanion: () -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val qrBitmap = remember(pairingUri) { generateQrBitmap(pairingUri, 512) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = BridgeColors.Surface,
        contentColor = BridgeColors.TextPrimary
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 12.dp)
        ) {
            Text("Pair with Mac", style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(6.dp))
            Text(
                "Connect over Bluetooth once, then your phone stays linked automatically.",
                style = MaterialTheme.typography.bodyMedium
            )
            Spacer(Modifier.height(22.dp))

            if (qrBitmap != null) {
                Surface(shape = RoundedCornerShape(22.dp), color = Color.White) {
                    Image(
                        bitmap = qrBitmap.asImageBitmap(),
                        contentDescription = "Pairing QR Code",
                        modifier = Modifier
                            .size(204.dp)
                            .padding(14.dp)
                    )
                }
            }

            Spacer(Modifier.height(14.dp))
            Text(deviceName, style = MaterialTheme.typography.titleMedium, color = BridgeColors.TextSecondary)
            Spacer(Modifier.height(20.dp))

            Button(
                onClick = onPairCompanion,
                colors = ButtonDefaults.buttonColors(containerColor = BridgeColors.Blue, contentColor = Color.White),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
            ) {
                Text("Link Nearby Mac", fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
            }
            Spacer(Modifier.height(26.dp))
        }
    }
}

private fun generateQrBitmap(content: String, sizePx: Int): Bitmap? {
    if (content.isBlank()) return null
    return runCatching {
        val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, sizePx, sizePx)
        val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        for (x in 0 until sizePx) {
            for (y in 0 until sizePx) {
                bitmap.setPixel(x, y, if (matrix[x, y]) 0xFF000000.toInt() else 0xFFFFFFFF.toInt())
            }
        }
        bitmap
    }.getOrNull()
}
