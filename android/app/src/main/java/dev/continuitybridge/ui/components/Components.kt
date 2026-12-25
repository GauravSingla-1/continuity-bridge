package dev.continuitybridge.ui.components

import android.content.Context
import android.media.AudioManager
import android.os.Build
import android.provider.Settings
import android.view.HapticFeedbackConstants
import android.view.SoundEffectConstants
import android.view.View
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentPasteGo
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.material.icons.rounded.WifiTethering
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import dev.continuitybridge.core.ActivityEntry
import dev.continuitybridge.core.ActivityKind
import dev.continuitybridge.core.BridgeUiState
import dev.continuitybridge.core.HotspotStatus
import dev.continuitybridge.core.LinkTransport
import dev.continuitybridge.core.ReadinessAction
import dev.continuitybridge.core.ReadinessWarning
import dev.continuitybridge.ui.theme.LocalGlassPalette
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/** Motion tokens synchronized with tactile-delight-ui/references/motion-recipes.md */
object MotionTokens {
    fun <T> snappy() = spring<T>(dampingRatio = 0.72f, stiffness = 500f)
    fun <T> smooth() = spring<T>(dampingRatio = 0.81f, stiffness = 260f)
    fun <T> playful() = spring<T>(dampingRatio = 0.45f, stiffness = 400f)
    fun <T> heavy() = spring<T>(dampingRatio = 0.82f, stiffness = 80f)
}

@Composable
fun rememberReducedMotion(): Boolean {
    val context = LocalContext.current
    return remember(context) {
        runCatching {
            Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
        }.getOrDefault(false)
    }
}

class TactileEngine(
    private val view: View,
    context: Context,
    var soundEnabled: Boolean
) {
    private val audioManager: AudioManager? = context.getSystemService(AudioManager::class.java)

    fun tick() {
        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        playSoftClick()
    }

    fun confirm() {
        val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            HapticFeedbackConstants.CONFIRM
        } else {
            HapticFeedbackConstants.LONG_PRESS
        }
        view.performHapticFeedback(code)
        playSoftClick()
    }

    fun reject() {
        val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            HapticFeedbackConstants.REJECT
        } else {
            HapticFeedbackConstants.LONG_PRESS
        }
        view.performHapticFeedback(code)
    }

    private fun playSoftClick() {
        if (!soundEnabled) return
        val ringerMode = audioManager?.ringerMode ?: AudioManager.RINGER_MODE_SILENT
        if (ringerMode == AudioManager.RINGER_MODE_NORMAL) {
            audioManager?.playSoundEffect(SoundEffectConstants.CLICK, 0.35f)
        }
    }
}

@Composable
fun rememberTactileEngine(soundEnabled: Boolean): TactileEngine {
    val view = LocalView.current
    val context = LocalContext.current
    val engine = remember(view, context) { TactileEngine(view, context, soundEnabled) }
    engine.soundEnabled = soundEnabled
    return engine
}

@Composable
fun RollingMetricText(
    text: String,
    style: TextStyle,
    color: Color = LocalGlassPalette.current.inkPrimary,
    reducedMotion: Boolean = false,
    modifier: Modifier = Modifier
) {
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        text.forEachIndexed { idx, ch ->
            AnimatedContent(
                targetState = ch,
                transitionSpec = {
                    if (reducedMotion) {
                        fadeIn(tween(160)) togetherWith fadeOut(tween(160))
                    } else {
                        (slideInVertically(MotionTokens.smooth()) { it / 2 } + fadeIn(tween(160))) togetherWith
                            (slideOutVertically(MotionTokens.smooth()) { -it / 2 } + fadeOut(tween(140)))
                    }
                },
                label = "digit_$idx"
            ) { c ->
                Text(
                    text = c.toString(),
                    style = style.copy(fontFeatureSettings = "tnum"),
                    color = color
                )
            }
        }
    }
}

/**
 * Canonical Continuity interlocking-rings brand mark (26×18dp default):
 * Matches macOS AppIcon, Menu Bar, Android Launcher, and Notification geometry exactly:
 * offset = 0.58 * R, stroke = 0.31 * R, dotR = 0.16 * R, TOP = Right over Left, BOTTOM = Left over Right.
 */
@Composable
fun ContinuityBrandMark(
    accent: Color,
    isActive: Boolean,
    reducedMotion: Boolean,
    modifier: Modifier = Modifier
) {
    val palette = LocalGlassPalette.current
    val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val isActiveOnScreen = lifecycleState.isAtLeast(Lifecycle.State.STARTED)

    val dotPulse = if (isActive && !reducedMotion && isActiveOnScreen) {
        val inf = rememberInfiniteTransition(label = "brandNodePulse")
        inf.animateFloat(
            initialValue = 0.85f,
            targetValue = 1.22f,
            animationSpec = infiniteRepeatable(
                animation = tween(1800, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "nodeScale"
        ).value
    } else {
        1f
    }

    Canvas(modifier = modifier.size(width = 26.dp, height = 18.dp)) {
        val cx = size.width / 2f
        val cy = size.height / 2f
        val r = size.height * 0.38f
        val offset = r * 0.58f
        val sw = r * 0.31f
        val leftCx = cx - offset
        val rightCx = cx + offset
        val strokeStyle = Stroke(width = sw, cap = StrokeCap.Round)

        // Left ring (Mac — palette.inkPrimary): open gap ±25° around -54.5° (top crossover under Right ring)
        drawArc(
            color = palette.inkPrimary,
            startAngle = -29.5f,
            sweepAngle = 310f,
            useCenter = false,
            topLeft = Offset(leftCx - r, cy - r),
            size = Size(r * 2f, r * 2f),
            style = strokeStyle
        )
        // Right ring (Phone — animated heroAccent): open gap ±25° around +125.5° (bottom crossover under Left ring)
        drawArc(
            color = accent,
            startAngle = 150.5f,
            sweepAngle = 310f,
            useCenter = false,
            topLeft = Offset(rightCx - r, cy - r),
            size = Size(r * 2f, r * 2f),
            style = strokeStyle
        )
        // Center bridge signal node
        drawCircle(
            color = accent,
            radius = r * 0.165f * dotPulse,
            center = Offset(cx, cy)
        )
    }
}

@Composable
fun MachinedPlate(
    modifier: Modifier = Modifier,
    accentBorder: Color? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val palette = LocalGlassPalette.current
    val shape = RoundedCornerShape(26.dp)
    val rimBrush = Brush.linearGradient(
        colors = listOf(
            accentBorder?.copy(alpha = 0.55f) ?: palette.rimHighlight,
            palette.hairline,
            palette.rimShadow
        ),
        start = Offset(0f, 0f),
        end = Offset(700f, 700f)
    )
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(palette.plate)
            .border(width = 1.dp, brush = rimBrush, shape = shape),
        content = content
    )
}

/**
 * Compact live emerald pill rendered ONLY while Mac is actively using or starting this phone's Hotspot.
 * Never shown when Hotspot is idle.
 */
@Composable
fun ActiveHotspotPill(
    status: HotspotStatus,
    ssid: String?,
    reducedMotion: Boolean,
    tactile: TactileEngine,
    onStopHotspot: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalGlassPalette.current
    val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val isActiveOnScreen = lifecycleState.isAtLeast(Lifecycle.State.STARTED)
    val isStarting = status == HotspotStatus.STARTING

    val pulseAlpha = if (!reducedMotion && isActiveOnScreen) {
        val infinite = rememberInfiniteTransition(label = "hotspotDot")
        infinite.animateFloat(
            initialValue = 0.45f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(1100, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "dotAlpha"
        ).value
    } else {
        1f
    }

    val stopInteraction = remember { MutableInteractionSource() }
    val stopPressed by stopInteraction.collectIsPressedAsState()
    val stopScale by animateFloatAsState(
        targetValue = if (stopPressed && !reducedMotion) 0.94f else 1f,
        animationSpec = MotionTokens.snappy(),
        label = "stopScale"
    )

    val shape = RoundedCornerShape(22.dp)
    val containerBg = if (palette.isDark) {
        palette.signalMint.copy(alpha = 0.14f)
    } else {
        palette.signalMint.copy(alpha = 0.10f)
    }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(containerBg)
            .border(1.dp, palette.signalMint.copy(alpha = 0.46f), shape)
            .padding(start = 14.dp, end = 10.dp, top = 10.dp, bottom = 10.dp)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(32.dp)
                .clip(CircleShape)
                .background(palette.signalMint.copy(alpha = 0.18f))
        ) {
            Icon(
                imageVector = Icons.Rounded.WifiTethering,
                contentDescription = null,
                tint = palette.signalMint,
                modifier = Modifier.size(18.dp)
            )
        }
        Spacer(Modifier.width(11.dp))
        Column(modifier = Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .clip(CircleShape)
                        .background(palette.signalMint.copy(alpha = pulseAlpha))
                )
                Text(
                    text = if (isStarting) "Starting Hotspot…" else "Hotspot active",
                    style = MaterialTheme.typography.titleMedium.copy(fontSize = 14.sp),
                    color = palette.inkPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Text(
                text = ssid?.takeIf { it.isNotBlank() } ?: "Shared with Mac",
                style = MaterialTheme.typography.labelSmall,
                color = palette.signalMint,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.width(8.dp))
        if (isStarting) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .clip(CircleShape)
                    .background(palette.signalMint.copy(alpha = if (palette.isDark) 0.16f else 0.12f))
                    .border(1.dp, palette.signalMint.copy(alpha = 0.30f), CircleShape)
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            ) {
                Text(
                    text = "Starting",
                    style = MaterialTheme.typography.labelMedium,
                    color = palette.signalMint
                )
            }
        } else {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .scale(stopScale)
                    .defaultMinSize(minHeight = 40.dp)
                    .clip(CircleShape)
                    .background(palette.signalMint)
                    .semantics {
                        contentDescription = "Stop Hotspot"
                        role = Role.Button
                    }
                    .clickable(
                        interactionSource = stopInteraction,
                        indication = null
                    ) {
                        tactile.confirm()
                        onStopHotspot()
                    }
                    .padding(horizontal = 16.dp, vertical = 9.dp)
            ) {
                Text(
                    text = "Stop",
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                    color = if (palette.isDark) Color(0xFF041A0E) else Color.White
                )
            }
        }
    }
}

/**
 * Compact amber warning pill shown directly below MacBookHeroCard when linked over a degraded
 * transport (e.g., BLE-only while Wi-Fi is off).
 */
@Composable
fun RadioWarningPill(
    warning: ReadinessWarning,
    reducedMotion: Boolean,
    tactile: TactileEngine,
    onAction: (ReadinessAction) -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalGlassPalette.current
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val ctaScale by animateFloatAsState(
        targetValue = if (pressed && !reducedMotion) 0.94f else 1f,
        animationSpec = MotionTokens.snappy(),
        label = "radioWarnScale"
    )

    val shape = RoundedCornerShape(22.dp)
    val bgTint = palette.safetyOrange.copy(alpha = if (palette.isDark) 0.14f else 0.09f)

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(bgTint)
            .border(1.dp, palette.safetyOrange.copy(alpha = 0.42f), shape)
            .padding(start = 14.dp, end = 10.dp, top = 11.dp, bottom = 11.dp)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(34.dp)
                .clip(CircleShape)
                .background(palette.safetyOrange.copy(alpha = if (palette.isDark) 0.20f else 0.14f))
        ) {
            Icon(
                imageVector = Icons.Rounded.WifiOff,
                contentDescription = null,
                tint = palette.safetyOrange,
                modifier = Modifier.size(17.dp)
            )
        }
        Spacer(Modifier.width(11.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = warning.title,
                style = MaterialTheme.typography.titleMedium.copy(fontSize = 14.sp),
                color = palette.inkPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = warning.subtitle,
                style = MaterialTheme.typography.bodyMedium.copy(fontSize = 12.5.sp),
                color = palette.inkSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.width(8.dp))
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .scale(ctaScale)
                .defaultMinSize(minHeight = 40.dp)
                .clip(CircleShape)
                .background(palette.safetyOrange)
                .semantics {
                    contentDescription = "${warning.ctaLabel}, ${warning.title}"
                    role = Role.Button
                }
                .clickable(
                    interactionSource = interaction,
                    indication = null
                ) {
                    tactile.confirm()
                    onAction(warning.action)
                }
                .padding(horizontal = 14.dp, vertical = 9.dp)
        ) {
            Text(
                text = warning.ctaLabel,
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                color = if (palette.isDark) Color(0xFF1F0E03) else Color.White
            )
        }
    }
}

/**
 * Hero Mobile → Mac Sender Card:
 * - Tactile glass drop-pad with spring press feedback (disabled while mid-transfer so taps cannot abort).
 * - Sweeping rose-cyan-mint glow border + animated liquid fill + rolling % while beaming.
 * - Micro-reward emerald completion pop ONLY when a transfer actually completed cleanly (never on timeout/error).
 */
@Composable
fun SendToMacHeroCard(
    progress: Float?,
    label: String?,
    connected: Boolean,
    lastError: String?,
    toastIsError: Boolean,
    latestCompletedTransferTimestampMs: Long?,
    reducedMotion: Boolean,
    tactile: TactileEngine,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalGlassPalette.current
    val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val isActiveOnScreen = lifecycleState.isAtLeast(Lifecycle.State.STARTED)

    val isTransferring = progress != null || label != null
    var wasTransferring by remember { mutableStateOf(false) }
    var transferStartSeenCompletedTs by remember { mutableLongStateOf(0L) }
    var showReward by remember { mutableStateOf(false) }

    LaunchedEffect(isTransferring, latestCompletedTransferTimestampMs) {
        if (isTransferring && !wasTransferring) {
            transferStartSeenCompletedTs = latestCompletedTransferTimestampMs ?: 0L
            showReward = false
        } else if (wasTransferring && !isTransferring) {
            val completedNewTransfer = (latestCompletedTransferTimestampMs ?: 0L) > transferStartSeenCompletedTs
            if (completedNewTransfer && lastError == null && !toastIsError) {
                showReward = true
                tactile.confirm()
                delay(1_700L)
                showReward = false
            }
        }
        wasTransferring = isTransferring
    }

    val animatedProgress by animateFloatAsState(
        targetValue = (progress ?: 0f).coerceIn(0f, 1f),
        animationSpec = MotionTokens.smooth(),
        label = "beamProgress"
    )

    val interaction = remember { MutableInteractionSource() }
    val isPressed by interaction.collectIsPressedAsState()
    val cardScale by animateFloatAsState(
        targetValue = when {
            reducedMotion -> 1f
            isPressed && !isTransferring -> 0.972f
            showReward -> 1.02f
            else -> 1f
        },
        animationSpec = if (showReward) MotionTokens.playful() else MotionTokens.snappy(),
        label = "sendCardScale"
    )

    val sweepAngle = if (isTransferring && !reducedMotion && isActiveOnScreen) {
        val inf = rememberInfiniteTransition(label = "beamBorderSpin")
        inf.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(tween(2200, easing = LinearEasing)),
            label = "sweepAngle"
        ).value
    } else {
        0f
    }

    val idleBorderTint by animateColorAsState(
        targetValue = when {
            showReward -> palette.signalMint.copy(alpha = 0.78f)
            connected -> palette.roseAccent.copy(alpha = 0.34f)
            else -> palette.rimHighlight
        },
        animationSpec = tween(420),
        label = "sendBorder"
    )

    val shape = RoundedCornerShape(26.dp)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .graphicsLayer {
                scaleX = cardScale
                scaleY = cardScale
                translationY = if (isPressed && !isTransferring && !reducedMotion) 2.dp.toPx() else 0f
            }
            .clip(shape)
            .background(palette.plate)
            .then(
                if (isTransferring) {
                    Modifier.drawWithContent {
                        drawContent()
                        if (!reducedMotion) {
                            rotate(sweepAngle) {
                                drawRoundRect(
                                    brush = Brush.sweepGradient(
                                        listOf(
                                            palette.roseAccent,
                                            palette.signalCyan,
                                            palette.signalMint,
                                            palette.roseAccent
                                        )
                                    ),
                                    cornerRadius = CornerRadius(26.dp.toPx()),
                                    style = Stroke(width = 2.4.dp.toPx())
                                )
                            }
                        } else {
                            drawRoundRect(
                                color = palette.signalCyan,
                                cornerRadius = CornerRadius(26.dp.toPx()),
                                style = Stroke(width = 2.dp.toPx())
                            )
                        }
                    }
                } else {
                    Modifier.border(
                        width = if (showReward) 1.5.dp else 1.dp,
                        brush = Brush.linearGradient(
                            listOf(idleBorderTint, palette.rimHighlight, palette.hairline)
                        ),
                        shape = shape
                    )
                }
            )
            .semantics {
                contentDescription = if (isTransferring) {
                    "Sending ${label ?: "file"} to Mac, ${(animatedProgress * 100).roundToInt()} percent"
                } else {
                    "Send Photo or File to Mac. Tap to choose files."
                }
                role = Role.Button
            }
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = !isTransferring,
                onClick = {
                    tactile.confirm()
                    onClick()
                }
            )
    ) {
        // Subtle live progress wash filling across the glass card while beaming
        if (isTransferring) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(
                        Brush.horizontalGradient(
                            colorStops = arrayOf(
                                0f to palette.roseAccent.copy(alpha = if (palette.isDark) 0.16f else 0.10f),
                                animatedProgress.coerceIn(0.08f, 1f) to palette.signalCyan.copy(alpha = if (palette.isDark) 0.14f else 0.09f),
                                (animatedProgress + 0.08f).coerceAtMost(1f) to Color.Transparent,
                                1f to Color.Transparent
                            )
                        )
                    )
            )
        } else if (showReward) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(palette.signalMint.copy(alpha = if (palette.isDark) 0.11f else 0.08f))
            )
        }

        Column(modifier = Modifier.padding(horizontal = 18.dp, vertical = 18.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                val badgeTint = when {
                    showReward -> palette.signalMint
                    isTransferring -> palette.signalCyan
                    else -> palette.roseAccent
                }
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(46.dp)
                        .clip(RoundedCornerShape(15.dp))
                        .background(badgeTint.copy(alpha = if (palette.isDark) 0.18f else 0.12f))
                        .border(1.dp, badgeTint.copy(alpha = 0.28f), RoundedCornerShape(15.dp))
                ) {
                    AnimatedContent(
                        targetState = when {
                            showReward -> 2
                            isTransferring -> 1
                            else -> 0
                        },
                        transitionSpec = {
                            if (reducedMotion) {
                                fadeIn(tween(160)) togetherWith fadeOut(tween(160))
                            } else {
                                (scaleIn(MotionTokens.playful(), initialScale = 0.72f) + fadeIn(tween(160))) togetherWith
                                    (scaleOut(MotionTokens.snappy(), targetScale = 0.78f) + fadeOut(tween(120)))
                            }
                        },
                        label = "sendBadgeIcon"
                    ) { iconMode ->
                        Icon(
                            imageVector = when (iconMode) {
                                2 -> Icons.Rounded.Check
                                1 -> Icons.Rounded.ArrowUpward
                                else -> Icons.Rounded.FileUpload
                            },
                            contentDescription = null,
                            tint = badgeTint,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }

                Spacer(Modifier.width(14.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = when {
                            showReward -> "Beamed to Mac"
                            isTransferring -> label ?: "Beaming file…"
                            else -> "Send Photo or File"
                        },
                        style = MaterialTheme.typography.titleMedium,
                        color = palette.inkPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = when {
                            showReward -> "Saved to Mac Downloads"
                            isTransferring -> "Saving to Mac Downloads"
                            connected -> "Photos, videos & docs"
                            else -> "Link Mac to beam files"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.inkSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Spacer(Modifier.width(10.dp))

                when {
                    isTransferring -> {
                        RollingMetricText(
                            text = "${(animatedProgress * 100).roundToInt()}%",
                            style = MaterialTheme.typography.titleLarge,
                            color = palette.signalCyan,
                            reducedMotion = reducedMotion
                        )
                    }
                    showReward -> {
                        Box(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(palette.signalMint.copy(alpha = 0.16f))
                                .padding(horizontal = 11.dp, vertical = 6.dp)
                        ) {
                            Text(
                                text = "SENT",
                                style = MaterialTheme.typography.labelMedium,
                                color = palette.signalMint
                            )
                        }
                    }
                    else -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(palette.plateElevated)
                                .border(1.dp, palette.hairline, CircleShape)
                                .padding(horizontal = 12.dp, vertical = 7.dp)
                        ) {
                            Text(
                                text = "Choose",
                                style = MaterialTheme.typography.labelMedium,
                                color = palette.inkPrimary
                            )
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                                contentDescription = null,
                                tint = palette.roseAccent,
                                modifier = Modifier.size(13.dp)
                            )
                        }
                    }
                }
            }

            AnimatedVisibility(visible = isTransferring) {
                Column {
                    Spacer(Modifier.height(14.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(CircleShape)
                            .background(palette.trackRecessed)
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(animatedProgress.coerceIn(0.05f, 1f))
                                .fillMaxHeight()
                                .clip(CircleShape)
                                .background(
                                    Brush.horizontalGradient(
                                        listOf(palette.roseAccent, palette.signalCyan, palette.signalMint)
                                    )
                                )
                        )
                    }
                }
            }
        }
    }
}

/**
 * Clean, minimal Clipboard Bridge Card:
 * - 1-tap "Send Clipboard to Mac" primary action (pulses green ONLY when actually sent).
 * - Up to 3 deduplicated recent synced clips & 2FA OTPs immediately visible below with full-row 1-tap Copy.
 */
@Composable
fun ClipboardBridgeCard(
    connected: Boolean,
    clipboardSyncEnabled: Boolean,
    recentClips: List<ActivityEntry>,
    reducedMotion: Boolean,
    tactile: TactileEngine,
    onPushClipboard: () -> Boolean,
    onCopyClip: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalGlassPalette.current
    var justSentPulse by remember { mutableStateOf(false) }

    LaunchedEffect(justSentPulse) {
        if (justSentPulse) {
            delay(1_200L)
            justSentPulse = false
        }
    }

    val sendInteraction = remember { MutableInteractionSource() }
    val sendPressed by sendInteraction.collectIsPressedAsState()
    val sendScale by animateFloatAsState(
        targetValue = if (sendPressed && !reducedMotion) 0.97f else 1f,
        animationSpec = MotionTokens.snappy(),
        label = "sendClipScale"
    )

    val buttonBg by animateColorAsState(
        targetValue = when {
            justSentPulse -> palette.signalMint.copy(alpha = if (palette.isDark) 0.22f else 0.14f)
            connected && clipboardSyncEnabled -> palette.roseAccent.copy(alpha = if (palette.isDark) 0.18f else 0.11f)
            else -> palette.plateElevated
        },
        animationSpec = tween(260),
        label = "clipBtnBg"
    )
    val buttonBorder by animateColorAsState(
        targetValue = when {
            justSentPulse -> palette.signalMint.copy(alpha = 0.55f)
            connected && clipboardSyncEnabled -> palette.roseAccent.copy(alpha = 0.40f)
            else -> palette.hairline
        },
        animationSpec = tween(260),
        label = "clipBtnBorder"
    )
    val buttonInk = when {
        justSentPulse -> palette.signalMint
        connected && clipboardSyncEnabled -> palette.roseAccent
        else -> palette.inkSecondary
    }

    MachinedPlate(modifier = modifier) {
        Column(modifier = Modifier.padding(18.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = "Clipboard Bridge",
                    style = MaterialTheme.typography.titleMedium,
                    color = palette.inkPrimary,
                    modifier = Modifier.weight(1f)
                )
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(
                            if (clipboardSyncEnabled) {
                                palette.signalMint.copy(alpha = if (palette.isDark) 0.15f else 0.10f)
                            } else {
                                palette.trackRecessed
                            }
                        )
                        .padding(horizontal = 9.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = if (clipboardSyncEnabled) "AUTO" else "PAUSED",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (clipboardSyncEnabled) palette.signalMint else palette.inkTertiary
                    )
                }
            }

            Spacer(Modifier.height(14.dp))

            // 1-Tap Send Clipboard to Mac (only confirms green when push actually succeeds)
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 48.dp)
                    .scale(sendScale)
                    .clip(RoundedCornerShape(16.dp))
                    .background(buttonBg)
                    .border(1.dp, buttonBorder, RoundedCornerShape(16.dp))
                    .semantics {
                        contentDescription = "Send Clipboard to Mac"
                        role = Role.Button
                    }
                    .clickable(
                        interactionSource = sendInteraction,
                        indication = null
                    ) {
                        val sent = onPushClipboard()
                        if (sent) {
                            tactile.confirm()
                            justSentPulse = true
                        } else {
                            tactile.reject()
                        }
                    }
                    .padding(horizontal = 16.dp, vertical = 14.dp)
            ) {
                Icon(
                    imageVector = if (justSentPulse) Icons.Rounded.Check else Icons.Rounded.ContentPasteGo,
                    contentDescription = null,
                    tint = buttonInk,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(9.dp))
                Text(
                    text = if (justSentPulse) "Sent to Mac" else "Send Clipboard to Mac",
                    style = MaterialTheme.typography.titleMedium.copy(fontSize = 14.5.sp),
                    color = if ((connected && clipboardSyncEnabled) || justSentPulse) palette.inkPrimary else palette.inkSecondary
                )
            }

            Spacer(Modifier.height(14.dp))

            if (recentClips.isEmpty()) {
                Text(
                    text = "Copy on your Mac or tap above — recent clips & 2FA codes appear here for 1-tap copy.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = palette.inkTertiary
                )
            } else {
                Text(
                    text = "RECENT CLIPS & 2FA",
                    style = MaterialTheme.typography.labelSmall,
                    color = palette.inkTertiary
                )
                Spacer(Modifier.height(6.dp))
                recentClips.take(3).forEachIndexed { idx, entry ->
                    if (idx > 0) {
                        HorizontalDivider(
                            color = palette.hairline,
                            thickness = 0.8.dp,
                            modifier = Modifier.padding(vertical = 2.dp)
                        )
                    }
                    InlineRecentClipRow(
                        entry = entry,
                        reducedMotion = reducedMotion,
                        tactile = tactile,
                        onCopy = onCopyClip
                    )
                }
            }
        }
    }
}

@Composable
private fun InlineRecentClipRow(
    entry: ActivityEntry,
    reducedMotion: Boolean,
    tactile: TactileEngine,
    onCopy: (String) -> Unit
) {
    val palette = LocalGlassPalette.current
    val isOtp = entry.kind == ActivityKind.OTP
    val copyText = entry.copyableText
    var justCopied by remember(entry.id) { mutableStateOf(false) }

    LaunchedEffect(justCopied) {
        if (justCopied) {
            delay(1_400L)
            justCopied = false
        }
    }

    val timeText = remember(entry.timestampMs) {
        SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(entry.timestampMs))
    }
    val tint = if (isOtp) palette.safetyOrange else palette.signalCyan

    val primaryDisplay = if (isOtp) {
        copyText ?: entry.title
    } else {
        copyText ?: entry.subtitle
    }
    val metaDisplay = if (isOtp) {
        "${entry.subtitle} · $timeText"
    } else {
        "${if (entry.isOutgoing) "Sent to Mac" else "From Mac"} · $timeText"
    }

    fun triggerCopy() {
        val payload = copyText ?: return
        tactile.confirm()
        justCopied = true
        onCopy(payload)
    }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 54.dp)
            .clip(RoundedCornerShape(14.dp))
            .then(
                if (copyText != null) {
                    Modifier
                        .semantics {
                            contentDescription = "Copy ${if (isOtp) "code $copyText" else primaryDisplay}"
                            role = Role.Button
                        }
                        .clickable { triggerCopy() }
                } else {
                    Modifier
                }
            )
            .padding(vertical = 8.dp)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(34.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(tint.copy(alpha = if (palette.isDark) 0.16f else 0.12f))
        ) {
            Icon(
                imageVector = if (isOtp) Icons.Rounded.Key else Icons.Rounded.ContentPasteGo,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.size(16.dp)
            )
        }
        Spacer(Modifier.width(11.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = primaryDisplay,
                style = if (isOtp) {
                    MaterialTheme.typography.titleMedium.copy(
                        fontFamily = FontFamily.Monospace,
                        letterSpacing = 1.4.sp,
                        fontFeatureSettings = "tnum"
                    )
                } else {
                    MaterialTheme.typography.titleMedium.copy(fontSize = 14.sp)
                },
                color = palette.inkPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = metaDisplay,
                style = MaterialTheme.typography.labelSmall,
                color = palette.inkTertiary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (copyText != null) {
            Spacer(Modifier.width(8.dp))
            val pillColor by animateColorAsState(
                targetValue = if (justCopied) {
                    palette.signalMint.copy(alpha = if (palette.isDark) 0.22f else 0.13f)
                } else {
                    palette.plateElevated
                },
                animationSpec = tween(200),
                label = "copyPillBg"
            )
            val pillScale by animateFloatAsState(
                targetValue = if (justCopied && !reducedMotion) 1.05f else 1f,
                animationSpec = MotionTokens.playful(),
                label = "copyPillScale"
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier
                    .scale(pillScale)
                    .defaultMinSize(minHeight = 36.dp)
                    .clip(CircleShape)
                    .background(pillColor)
                    .border(
                        1.dp,
                        if (justCopied) palette.signalMint.copy(alpha = 0.5f) else palette.hairline,
                        CircleShape
                    )
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            ) {
                Icon(
                    imageVector = if (justCopied) Icons.Rounded.Check else Icons.Rounded.ContentCopy,
                    contentDescription = null,
                    tint = if (justCopied) palette.signalMint else palette.inkPrimary,
                    modifier = Modifier.size(13.dp)
                )
                Text(
                    text = if (justCopied) "Copied" else "Copy",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (justCopied) palette.signalMint else palette.inkPrimary
                )
            }
        }
    }
}

@Composable
fun TactileToggleRow(
    icon: ImageVector,
    iconTint: Color,
    title: String,
    subtitle: String,
    checked: Boolean,
    tactile: TactileEngine,
    onCheckedChange: (Boolean) -> Unit
) {
    val palette = LocalGlassPalette.current
    val thumbProgress by animateFloatAsState(
        targetValue = if (checked) 1f else 0f,
        animationSpec = MotionTokens.snappy(),
        label = "pillThumb"
    )
    val trackColor by animateColorAsState(
        targetValue = if (checked) palette.roseAccent else palette.trackRecessed,
        animationSpec = tween(240),
        label = "pillTrack"
    )

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .semantics {
                contentDescription = "$title, ${if (checked) "on" else "off"}"
                role = Role.Switch
            }
            .clickable {
                tactile.tick()
                onCheckedChange(!checked)
            }
            .padding(horizontal = 16.dp, vertical = 15.dp)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(38.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(iconTint.copy(alpha = if (palette.isDark) 0.16f else 0.12f))
        ) {
            Icon(icon, contentDescription = null, tint = iconTint, modifier = Modifier.size(19.dp))
        }
        Spacer(Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = palette.inkPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(1.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = palette.inkSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.width(12.dp))
        Box(
            modifier = Modifier
                .size(width = 50.dp, height = 28.dp)
                .clip(CircleShape)
                .background(trackColor)
                .border(
                    1.dp,
                    if (checked) palette.roseAccent.copy(alpha = 0.45f) else palette.hairline,
                    CircleShape
                )
                .padding(3.dp)
        ) {
            val density = LocalDensity.current
            val travelPx = with(density) { 22.dp.toPx() }
            Box(
                modifier = Modifier
                    .offset { IntOffset((thumbProgress * travelPx).roundToInt(), 0) }
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(palette.ceramic)
            )
        }
    }
}

@Composable
fun RowHairline() {
    HorizontalDivider(
        color = LocalGlassPalette.current.hairline,
        thickness = 0.8.dp,
        modifier = Modifier.padding(start = 68.dp, end = 16.dp)
    )
}

@Composable
fun FloatingRewardToast(
    message: String?,
    isError: Boolean,
    reducedMotion: Boolean,
    modifier: Modifier = Modifier
) {
    AnimatedVisibility(
        visible = message != null,
        enter = if (reducedMotion) fadeIn(tween(160)) else slideInVertically(MotionTokens.snappy()) { it } + fadeIn(tween(160)),
        exit = if (reducedMotion) fadeOut(tween(160)) else slideOutVertically(MotionTokens.snappy()) { it / 2 } + fadeOut(tween(160)),
        modifier = modifier
    ) {
        val accent = if (isError) Color(0xFFFF964F) else Color(0xFF34DC8A)
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .clip(CircleShape)
                .background(Color(0xF2141013))
                .border(1.dp, accent.copy(alpha = 0.55f), CircleShape)
                .padding(horizontal = 16.dp, vertical = 11.dp)
        ) {
            Icon(
                imageVector = if (isError) Icons.Rounded.ErrorOutline else Icons.Rounded.Check,
                contentDescription = null,
                tint = accent,
                modifier = Modifier.size(16.dp)
            )
            Text(
                text = message.orEmpty(),
                style = MaterialTheme.typography.bodyMedium,
                color = Color(0xFFFAF2F0),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/**
 * Dedicated Full-Screen Settings Page:
 * - Opaque Warm Glass backdrop so slides over Home never bleed through.
 * - Effective permission-aware toggles for Phone Notifications & 2FA Auto-Fill.
 * - Generous bottom clearance so FloatingRewardToast never overlaps bottom rows.
 */
@Composable
fun FullScreenSettingsPage(
    state: BridgeUiState,
    canvasTop: Color,
    canvasBottom: Color,
    reducedMotion: Boolean,
    tactile: TactileEngine,
    onBack: () -> Unit,
    onToggleClipboard: (Boolean) -> Unit,
    onToggleNotifications: (Boolean) -> Unit,
    onToggleOtp: (Boolean) -> Unit,
    onPairBluetooth: () -> Unit,
    onOtpListenerAction: () -> Unit,
    onBatteryAction: () -> Unit,
    onReplaySetup: () -> Unit,
    onToggleSounds: (Boolean) -> Unit,
    onCopyActivity: (String) -> Unit
) {
    val palette = LocalGlassPalette.current
    val backInteraction = remember { MutableInteractionSource() }
    val backPressed by backInteraction.collectIsPressedAsState()
    val backScale by animateFloatAsState(
        targetValue = if (backPressed && !reducedMotion) 0.94f else 1f,
        animationSpec = MotionTokens.snappy(),
        label = "backScale"
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(canvasTop, canvasBottom)))
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        // Dedicated Apple-style top navigation bar with crisp `< Back` button
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .scale(backScale)
                    .defaultMinSize(minHeight = 44.dp)
                    .clip(CircleShape)
                    .background(palette.plate)
                    .border(1.dp, palette.rimHighlight, CircleShape)
                    .semantics {
                        contentDescription = "Back to Home"
                        role = Role.Button
                    }
                    .clickable(
                        interactionSource = backInteraction,
                        indication = null
                    ) {
                        tactile.tick()
                        onBack()
                    }
                    .padding(start = 10.dp, end = 16.dp, top = 10.dp, bottom = 10.dp)
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowLeft,
                    contentDescription = null,
                    tint = palette.roseAccent,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(Modifier.width(2.dp))
                Text(
                    text = "Back",
                    style = MaterialTheme.typography.titleMedium.copy(fontSize = 14.5.sp),
                    color = palette.inkPrimary
                )
            }

            Spacer(Modifier.width(14.dp))

            Text(
                text = "Settings",
                style = MaterialTheme.typography.titleLarge,
                color = palette.inkPrimary,
                modifier = Modifier.weight(1f)
            )
        }

        Column(
            verticalArrangement = Arrangement.spacedBy(16.dp),
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 10.dp)
        ) {
            Text(
                text = "SYNC & CONTROLS",
                style = MaterialTheme.typography.labelMedium,
                color = palette.inkTertiary,
                modifier = Modifier.padding(start = 6.dp)
            )

            MachinedPlate {
                TactileToggleRow(
                    icon = Icons.Rounded.ContentPasteGo,
                    iconTint = palette.signalCyan,
                    title = "Universal Clipboard",
                    subtitle = if (state.backgroundBridgeReady) {
                        "Two-way copy & paste"
                    } else {
                        "Copy on Mac, paste on phone"
                    },
                    checked = state.clipboardSyncEnabled,
                    tactile = tactile,
                    onCheckedChange = onToggleClipboard
                )
                RowHairline()
                TactileToggleRow(
                    icon = Icons.Rounded.NotificationsActive,
                    iconTint = palette.roseAccent,
                    title = "Phone Notifications",
                    subtitle = if (state.notificationListenerEnabled) {
                        "Mirror alerts & messages to Mac"
                    } else {
                        "Enable Notification Access first"
                    },
                    checked = state.notificationSyncEnabled && state.notificationListenerEnabled,
                    tactile = tactile,
                    onCheckedChange = onToggleNotifications
                )
                RowHairline()
                TactileToggleRow(
                    icon = Icons.Rounded.Key,
                    iconTint = palette.safetyOrange,
                    title = "2FA Auto-Fill",
                    subtitle = if (state.notificationListenerEnabled) {
                        "SMS codes beam straight to Mac"
                    } else {
                        "Enable Notification Access first"
                    },
                    checked = state.otpSyncEnabled && state.notificationListenerEnabled,
                    tactile = tactile,
                    onCheckedChange = onToggleOtp
                )
                RowHairline()
                TactileToggleRow(
                    icon = Icons.AutoMirrored.Rounded.VolumeUp,
                    iconTint = palette.roseAccent,
                    title = "Tactile Sounds",
                    subtitle = "Subtle clicks on controls",
                    checked = state.soundEffectsEnabled,
                    tactile = tactile,
                    onCheckedChange = onToggleSounds
                )
            }

            Text(
                text = "SYSTEM & LINK",
                style = MaterialTheme.typography.labelMedium,
                color = palette.inkTertiary,
                modifier = Modifier.padding(start = 6.dp, top = 4.dp)
            )

            MachinedPlate {
                SetupStepRow(
                    title = "Keep Running in Background",
                    subtitle = if (state.batteryOptimizationIgnored) {
                        "Unrestricted · Stays linked to Mac"
                    } else {
                        "Allow unrestricted battery"
                    },
                    actionChip = if (state.batteryOptimizationIgnored) null else "Allow",
                    done = state.batteryOptimizationIgnored,
                    tactile = tactile,
                    onClick = onBatteryAction
                )
                RowHairline()
                val btLinked = state.transport == LinkTransport.BLE || state.transport == LinkTransport.WIFI_AND_BLE
                SetupStepRow(
                    title = "Bluetooth Link",
                    subtitle = if (btLinked) {
                        "Linked · Works offline"
                    } else {
                        "Pair Mac for offline Hotspot"
                    },
                    actionChip = "Bluetooth",
                    done = btLinked,
                    tactile = tactile,
                    onClick = onPairBluetooth
                )
                RowHairline()
                SetupStepRow(
                    title = "Notification Access",
                    subtitle = if (state.notificationListenerEnabled) {
                        "Enabled · Messages & 2FA mirror"
                    } else {
                        "Allow mirroring alerts & 2FA codes"
                    },
                    actionChip = if (state.notificationListenerEnabled) null else "Enable",
                    done = state.notificationListenerEnabled,
                    tactile = tactile,
                    onClick = onOtpListenerAction
                )
                RowHairline()
                SetupStepRow(
                    title = "Replay Setup",
                    subtitle = "Walk through 3-step Mac setup",
                    actionChip = "Open",
                    done = state.bluetoothPermissionGranted && state.notificationListenerEnabled,
                    tactile = tactile,
                    onClick = onReplaySetup
                )
            }

            if (state.activityFeed.isNotEmpty()) {
                Text(
                    text = "RECENT ACTIVITY",
                    style = MaterialTheme.typography.labelMedium,
                    color = palette.inkTertiary,
                    modifier = Modifier.padding(start = 6.dp, top = 4.dp)
                )
                MachinedPlate {
                    state.activityFeed.take(8).forEachIndexed { idx, entry ->
                        if (idx > 0) RowHairline()
                        ActivityRowCompact(entry = entry, tactile = tactile, onCopy = onCopyActivity)
                    }
                }
            }

            Spacer(Modifier.height(84.dp))
        }
    }
}

@Composable
private fun SetupStepRow(
    title: String,
    subtitle: String,
    actionChip: String?,
    done: Boolean,
    tactile: TactileEngine,
    onClick: () -> Unit
) {
    val palette = LocalGlassPalette.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (actionChip != null) {
                    Modifier.clickable {
                        tactile.confirm()
                        onClick()
                    }
                } else {
                    Modifier
                }
            )
            .padding(horizontal = 16.dp, vertical = 15.dp)
    ) {
        Icon(
            imageVector = if (done) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
            contentDescription = null,
            tint = if (done) palette.signalMint else palette.inkTertiary,
            modifier = Modifier.size(22.dp)
        )
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = palette.inkPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(1.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = palette.inkSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (actionChip != null) {
            Spacer(Modifier.width(10.dp))
            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(palette.roseAccent.copy(alpha = if (palette.isDark) 0.18f else 0.12f))
                    .border(1.dp, palette.roseAccent.copy(alpha = 0.28f), CircleShape)
                    .padding(horizontal = 13.dp, vertical = 7.dp)
            ) {
                Text(actionChip, style = MaterialTheme.typography.labelMedium, color = palette.roseAccent)
            }
        }
    }
}

@Composable
private fun ActivityRowCompact(entry: ActivityEntry, tactile: TactileEngine, onCopy: (String) -> Unit) {
    val palette = LocalGlassPalette.current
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
            .defaultMinSize(minHeight = 48.dp)
            .clickable(enabled = entry.copyableText != null) {
                tactile.tick()
                entry.copyableText?.let(onCopy)
            }
            .padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
        Icon(icon, contentDescription = null, tint = palette.inkSecondary, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = entry.title,
                style = MaterialTheme.typography.titleMedium.copy(fontSize = 14.sp),
                color = palette.inkPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = entry.subtitle,
                style = MaterialTheme.typography.bodyMedium.copy(fontSize = 12.5.sp),
                color = palette.inkSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (entry.copyableText != null) {
            Icon(
                imageVector = Icons.Rounded.ContentCopy,
                contentDescription = "Copy",
                tint = palette.inkTertiary,
                modifier = Modifier.size(15.dp)
            )
            Spacer(Modifier.width(8.dp))
        }
        Text(timeText, style = MaterialTheme.typography.labelSmall, color = palette.inkTertiary)
    }
}
