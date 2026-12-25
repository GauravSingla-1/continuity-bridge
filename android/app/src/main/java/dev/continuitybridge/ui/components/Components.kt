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
import androidx.compose.animation.core.Animatable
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
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentPasteGo
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.LaptopMac
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material.icons.rounded.WifiTethering
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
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
import dev.continuitybridge.ui.theme.BridgeColors
import dev.continuitybridge.ui.theme.LocalGlassPalette
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.hypot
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
    private val context: Context,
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
    color: Color = BridgeColors.InkPrimary,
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

@Composable
fun MachinedPlate(
    modifier: Modifier = Modifier,
    accentBorder: Color? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val palette = LocalGlassPalette.current
    val shape = RoundedCornerShape(24.dp)
    val rimBrush = Brush.linearGradient(
        colors = listOf(
            accentBorder?.copy(alpha = 0.55f) ?: palette.rimHighlight,
            Color.Transparent,
            palette.rimShadow
        ),
        start = Offset(0f, 0f),
        end = Offset(600f, 600f)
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
 * Calm, tactile Hero Transceiver Deck — zero jargon, oversized status,
 * live Wi-Fi / Bluetooth connection badge, and draggable magnetic puck.
 */
@Composable
fun TransceiverHeroDeck(
    state: BridgeUiState,
    accent: Color,
    reducedMotion: Boolean,
    tactile: TactileEngine,
    onPulseBeacon: () -> Unit,
    modifier: Modifier = Modifier
) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val isActiveOnScreen = lifecycleState.isAtLeast(Lifecycle.State.STARTED)

    val puckOffsetX = remember { Animatable(0f) }
    val puckOffsetY = remember { Animatable(0f) }
    var isHolding by remember { mutableStateOf(false) }

    val pressScale by animateFloatAsState(
        targetValue = if (isHolding) 0.94f else 1f,
        animationSpec = MotionTokens.snappy(),
        label = "puckScale"
    )

    val waveProgress = if (!reducedMotion && isActiveOnScreen) {
        val infinite = rememberInfiniteTransition(label = "rfWave")
        infinite.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(2500, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "wave"
        ).value
    } else {
        0.35f
    }

    val heroWord = when {
        state.hotspotStatus == HotspotStatus.ACTIVE -> "BEAMING"
        state.isConnected -> "LINKED"
        else -> "READY"
    }

    val transportLabel = when (state.transport) {
        LinkTransport.WIFI -> "WI-FI"
        LinkTransport.BLE -> "BLUETOOTH"
        LinkTransport.WIFI_AND_BLE -> "WI-FI + BT"
        LinkTransport.NONE -> "WAITING FOR MAC"
    }

    val subline = when {
        state.hotspotStatus == HotspotStatus.ACTIVE ->
            "Sharing internet${state.hotspotSsid?.let { " · $it" } ?: ""}"
        state.isConnected ->
            "Connected to ${state.peerName ?: "your Mac"}"
        state.localWifiIp != null ->
            "Keep your Mac nearby with Bluetooth or Wi-Fi on"
        else ->
            "Turn on Bluetooth or Wi-Fi to link your Mac"
    }

    MachinedPlate(
        accentBorder = accent.copy(alpha = 0.45f),
        modifier = modifier
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = 16.dp, top = 18.dp, bottom = 18.dp)
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(accent)
                    )
                    Text(
                        text = transportLabel,
                        style = MaterialTheme.typography.labelMedium,
                        color = accent
                    )
                }

                Spacer(Modifier.height(6.dp))

                AnimatedContent(
                    targetState = heroWord,
                    transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(160)) },
                    label = "heroStatus"
                ) { word ->
                    Text(
                        text = word,
                        style = MaterialTheme.typography.displayLarge,
                        maxLines = 1,
                        softWrap = false
                    )
                }

                Spacer(Modifier.height(8.dp))

                Text(
                    text = subline,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 2
                )

                Spacer(Modifier.height(12.dp))

                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TelemetryBadge(
                        label = if (state.isCharging) "CHARGING" else "BATTERY",
                        value = "${state.batteryPct}%",
                        reducedMotion = reducedMotion
                    )
                }
            }

            Spacer(Modifier.width(10.dp))

            val maxDragPx = with(density) { 18.dp.toPx() }
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(102.dp)
                    .semantics {
                        contentDescription = "Connection puck. Tap or drag to refresh connection to Mac."
                        role = Role.Button
                    }
                    .pointerInput(Unit) {
                        detectTapGestures(
                            onPress = {
                                isHolding = true
                                tactile.tick()
                                tryAwaitRelease()
                                isHolding = false
                                tactile.confirm()
                                onPulseBeacon()
                            }
                        )
                    }
                    .pointerInput(Unit) {
                        detectDragGestures(
                            onDragStart = {
                                isHolding = true
                                tactile.tick()
                            },
                            onDrag = { change, dragAmount ->
                                change.consume()
                                val nx = puckOffsetX.value + dragAmount.x
                                val ny = puckOffsetY.value + dragAmount.y
                                val dist = hypot(nx.toDouble(), ny.toDouble()).toFloat()
                                val clampedScale = if (dist > maxDragPx) maxDragPx / dist else 1f
                                scope.launch {
                                    puckOffsetX.snapTo(nx * clampedScale)
                                    puckOffsetY.snapTo(ny * clampedScale)
                                }
                            },
                            onDragEnd = {
                                isHolding = false
                                tactile.confirm()
                                onPulseBeacon()
                                scope.launch { puckOffsetX.animateTo(0f, MotionTokens.heavy()) }
                                scope.launch { puckOffsetY.animateTo(0f, MotionTokens.heavy()) }
                            },
                            onDragCancel = {
                                isHolding = false
                                scope.launch { puckOffsetX.animateTo(0f, MotionTokens.heavy()) }
                                scope.launch { puckOffsetY.animateTo(0f, MotionTokens.heavy()) }
                            }
                        )
                    }
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val center = Offset(size.width / 2f, size.height / 2f)
                    val baseR = size.minDimension * 0.30f
                    val rippleR = baseR + waveProgress * (size.minDimension * 0.21f)
                    drawCircle(
                        color = accent.copy(alpha = (1f - waveProgress) * 0.42f),
                        radius = rippleR,
                        center = center,
                        style = Stroke(width = 1.5.dp.toPx())
                    )
                    drawCircle(
                        color = BridgeColors.TrackRecessed,
                        radius = size.minDimension * 0.42f,
                        center = center
                    )
                    drawCircle(
                        color = accent.copy(alpha = 0.28f),
                        radius = size.minDimension * 0.42f,
                        center = center,
                        style = Stroke(width = 1.dp.toPx())
                    )
                }

                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .offset {
                            if (reducedMotion) IntOffset.Zero
                            else IntOffset(puckOffsetX.value.roundToInt(), puckOffsetY.value.roundToInt())
                        }
                        .scale(if (reducedMotion) 1f else pressScale)
                        .size(64.dp)
                        .clip(CircleShape)
                        .background(
                            Brush.linearGradient(
                                colors = listOf(Color(0xFF2B313B), Color(0xFF171A20)),
                                start = Offset(0f, 0f),
                                end = Offset(120f, 120f)
                            )
                        )
                        .border(
                            width = 1.5.dp,
                            brush = Brush.linearGradient(
                                listOf(accent.copy(alpha = 0.85f), Color.White.copy(alpha = 0.12f))
                            ),
                            shape = CircleShape
                        )
                ) {
                    Icon(
                        imageVector = if (state.isConnected) Icons.Rounded.LaptopMac else Icons.Rounded.Wifi,
                        contentDescription = null,
                        tint = accent,
                        modifier = Modifier.size(28.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun TelemetryBadge(
    label: String,
    value: String,
    valueColor: Color = BridgeColors.InkPrimary,
    reducedMotion: Boolean
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(BridgeColors.TrackRecessed)
            .padding(horizontal = 8.dp, vertical = 4.dp)
    ) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = BridgeColors.InkTertiary)
        RollingMetricText(
            text = value,
            style = MaterialTheme.typography.labelMedium,
            color = valueColor,
            reducedMotion = reducedMotion
        )
    }
}

/**
 * Zero-extra-app Slide-to-Beam Instant Hotspot physical latch.
 * Works immediately without Shizuku: opens Samsung Hotspot or toggles directly if privileged.
 */
@Composable
fun SlideToBeamHotspotLatch(
    status: HotspotStatus,
    ssid: String?,
    readyForSilentControl: Boolean,
    reducedMotion: Boolean,
    tactile: TactileEngine,
    onToggleHotspot: () -> Unit,
    modifier: Modifier = Modifier
) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current

    val isOn = status == HotspotStatus.ACTIVE
    val isBusy = status == HotspotStatus.STARTING || status == HotspotStatus.STOPPING

    val targetFraction = when (status) {
        HotspotStatus.ACTIVE -> 1f
        HotspotStatus.STARTING -> 0.80f
        HotspotStatus.STOPPING -> 0.25f
        else -> 0f
    }
    val progress = remember { Animatable(targetFraction) }
    var lastDetent by remember { mutableIntStateOf(0) }

    LaunchedEffect(targetFraction) {
        if (reducedMotion) {
            progress.snapTo(targetFraction)
        } else {
            progress.animateTo(targetFraction, MotionTokens.heavy())
        }
    }

    val palette = LocalGlassPalette.current
    val trackGlow by animateColorAsState(
        targetValue = if (isOn) palette.signalMint else palette.signalMint.copy(alpha = 0.72f),
        animationSpec = tween(420),
        label = "latchGlow"
    )

    val subtitle = when (status) {
        HotspotStatus.ACTIVE -> ssid ?: "Connected"
        HotspotStatus.STARTING -> "Activating…"
        HotspotStatus.STOPPING -> "Turning off…"
        HotspotStatus.ERROR -> "Check connection"
        HotspotStatus.OFF -> if (readyForSilentControl) "Ready" else "Slide to share"
    }

    val busyAngle = if (isBusy && !reducedMotion) {
        val inf = rememberInfiniteTransition(label = "latchGlowAngle")
        inf.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(tween(2000, easing = LinearEasing)),
            label = "angle"
        ).value
    } else {
        0f
    }

    MachinedPlate(
        accentBorder = if (isOn) palette.signalMint else null,
        modifier = modifier
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    "Instant Hotspot",
                    style = MaterialTheme.typography.titleMedium,
                    color = palette.inkPrimary,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    subtitle,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (isOn) palette.signalMint else palette.inkTertiary,
                    maxLines = 1
                )
            }

            Spacer(Modifier.height(14.dp))

            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(58.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(palette.trackRecessed)
                    .then(
                        if (isBusy && !reducedMotion) {
                            Modifier.drawWithContent {
                                drawContent()
                                rotate(busyAngle) {
                                    drawRoundRect(
                                        brush = Brush.sweepGradient(
                                            listOf(
                                                palette.signalMint.copy(alpha = 0.1f),
                                                palette.signalMint,
                                                Color.White.copy(alpha = 0.8f),
                                                palette.signalMint.copy(alpha = 0.1f)
                                            )
                                        ),
                                        cornerRadius = CornerRadius(18.dp.toPx()),
                                        style = Stroke(width = 2.dp.toPx())
                                    )
                                }
                            }
                        } else {
                            Modifier.border(1.dp, palette.hairline, RoundedCornerShape(18.dp))
                        }
                    )
                    .semantics {
                        contentDescription = if (isOn) "Hotspot on. Slide or tap to turn off." else "Hotspot off. Slide or tap to share internet."
                        role = Role.Switch
                    }
                    .clickable(enabled = !isBusy) {
                        tactile.confirm()
                        onToggleHotspot()
                    }
            ) {
                val thumbWidthDp = 74.dp
                val padDp = 5.dp
                val maxTravelPx = with(density) { (maxWidth - thumbWidthDp - padDp * 2).toPx().coerceAtLeast(1f) }
                val fillFraction = progress.value.coerceIn(0f, 1f)

                Canvas(modifier = Modifier.fillMaxSize()) {
                    val fillW = (size.width * (0.14f + fillFraction * 0.86f)).coerceAtMost(size.width)
                    if (fillFraction > 0.02f) {
                        drawRoundRect(
                            brush = Brush.horizontalGradient(
                                colors = listOf(
                                    trackGlow.copy(alpha = 0.62f + fillFraction * 0.24f),
                                    trackGlow.copy(alpha = 0.80f + fillFraction * 0.18f)
                                )
                            ),
                            topLeft = Offset.Zero,
                            size = Size(fillW, size.height),
                            cornerRadius = CornerRadius(18.dp.toPx())
                        )
                    }
                    for (i in 1..7) {
                        val x = size.width * (i / 8f)
                        drawLine(
                            color = Color.White.copy(alpha = if (i / 8f <= fillFraction) 0.24f else 0.08f),
                            start = Offset(x, size.height * 0.35f),
                            end = Offset(x, size.height * 0.65f),
                            strokeWidth = 1.dp.toPx()
                        )
                    }
                }

                val labelOnLeft = isOn || status == HotspotStatus.STARTING
                Text(
                    text = when {
                        isBusy -> if (status == HotspotStatus.STARTING) "TURNING ON…" else "TURNING OFF…"
                        isOn -> "ACTIVE · SLIDE OFF"
                        else -> "SLIDE TO SHARE →"
                    },
                    style = MaterialTheme.typography.labelMedium,
                    color = if (labelOnLeft) Color(0xFF041A0E) else BridgeColors.InkSecondary,
                    modifier = Modifier
                        .align(if (labelOnLeft) Alignment.CenterStart else Alignment.CenterEnd)
                        .padding(horizontal = 20.dp)
                )

                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .padding(padDp)
                        .offset { IntOffset((progress.value.coerceIn(0f, 1f) * maxTravelPx).roundToInt(), 0) }
                        .width(thumbWidthDp)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(14.dp))
                        .background(Brush.verticalGradient(listOf(BridgeColors.Ceramic, BridgeColors.CeramicRidge)))
                        .border(1.dp, Color.White.copy(alpha = 0.7f), RoundedCornerShape(14.dp))
                        .pointerInput(isOn, isBusy, maxTravelPx) {
                            if (isBusy) return@pointerInput
                            val tracker = VelocityTracker()
                            detectHorizontalDragGestures(
                                onDragStart = {
                                    tracker.resetTracking()
                                    lastDetent = (progress.value * 4).roundToInt()
                                    tactile.tick()
                                },
                                onHorizontalDrag = { change, dragAmount ->
                                    change.consume()
                                    tracker.addPosition(change.uptimeMillis, change.position)
                                    val next = (progress.value + dragAmount / maxTravelPx).coerceIn(0f, 1f)
                                    val detent = (next * 4).roundToInt()
                                    if (detent != lastDetent) {
                                        lastDetent = detent
                                        tactile.tick()
                                    }
                                    scope.launch { progress.snapTo(next) }
                                },
                                onDragEnd = {
                                    val vx = tracker.calculateVelocity().x
                                    val projected = (progress.value + (vx * 0.14f) / maxTravelPx).coerceIn(0f, 1f)
                                    val wantOn = projected >= 0.5f
                                    if (wantOn != isOn) {
                                        tactile.confirm()
                                        scope.launch { progress.animateTo(if (wantOn) 1f else 0f, MotionTokens.heavy()) }
                                        onToggleHotspot()
                                    } else {
                                        scope.launch { progress.animateTo(if (isOn) 1f else 0f, MotionTokens.heavy()) }
                                    }
                                },
                                onDragCancel = {
                                    scope.launch { progress.animateTo(if (isOn) 1f else 0f, MotionTokens.heavy()) }
                                }
                            )
                        }
                ) {
                    Canvas(modifier = Modifier.size(width = 28.dp, height = 22.dp)) {
                        val count = 4
                        val spacing = size.width / (count - 1)
                        for (i in 0 until count) {
                            val x = i * spacing
                            drawLine(Color(0xFF8C877C), Offset(x, 0f), Offset(x, size.height), 2.dp.toPx())
                            drawLine(Color.White.copy(alpha = 0.85f), Offset(x + 1.5.dp.toPx(), 0f), Offset(x + 1.5.dp.toPx(), size.height), 1.dp.toPx())
                        }
                    }
                }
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
    trailingActionLabel: String? = null,
    onTrailingAction: (() -> Unit)? = null,
    onCheckedChange: (Boolean) -> Unit
) {
    val thumbProgress by animateFloatAsState(
        targetValue = if (checked) 1f else 0f,
        animationSpec = MotionTokens.snappy(),
        label = "pillThumb"
    )
    val trackColor by animateColorAsState(
        targetValue = if (checked) BridgeColors.SignalMint else BridgeColors.TrackRecessed,
        animationSpec = tween(240),
        label = "pillTrack"
    )

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable {
                tactile.tick()
                onCheckedChange(!checked)
            }
            .padding(horizontal = 16.dp, vertical = 14.dp)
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
        Spacer(Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(subtitle, style = MaterialTheme.typography.bodyMedium, maxLines = 2)
        }
        if (trailingActionLabel != null && onTrailingAction != null) {
            Spacer(Modifier.width(8.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier
                    .clip(CircleShape)
                    .background(BridgeColors.SignalCyan.copy(alpha = 0.16f))
                    .clickable {
                        tactile.confirm()
                        onTrailingAction()
                    }
                    .padding(horizontal = 10.dp, vertical = 6.dp)
            ) {
                Icon(Icons.AutoMirrored.Rounded.Send, contentDescription = null, tint = BridgeColors.SignalCyan, modifier = Modifier.size(13.dp))
                Text(trailingActionLabel, style = MaterialTheme.typography.labelMedium, color = BridgeColors.SignalCyan)
            }
        }
        Spacer(Modifier.width(10.dp))
        Box(
            modifier = Modifier
                .size(width = 50.dp, height = 28.dp)
                .clip(CircleShape)
                .background(trackColor)
                .border(1.dp, Color.White.copy(alpha = if (checked) 0.2f else 0.1f), CircleShape)
                .padding(3.dp)
        ) {
            val density = LocalDensity.current
            val travelPx = with(density) { 22.dp.toPx() }
            Box(
                modifier = Modifier
                    .offset { IntOffset((thumbProgress * travelPx).roundToInt(), 0) }
                    .size(22.dp)
                    .clip(CircleShape)
                    .background(BridgeColors.Ceramic)
            )
        }
    }
}

@Composable
fun BeamFileCard(
    progress: Float?,
    label: String?,
    connected: Boolean,
    reducedMotion: Boolean,
    tactile: TactileEngine,
    onClick: () -> Unit
) {
    val isTransferring = progress != null && label != null
    val angle = if (isTransferring && !reducedMotion) {
        val inf = rememberInfiniteTransition(label = "beamGlow")
        inf.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(tween(2200, easing = LinearEasing)),
            label = "beamAngle"
        ).value
    } else {
        0f
    }

    val shape = RoundedCornerShape(24.dp)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .then(
                if (isTransferring) {
                    Modifier.drawWithContent {
                        drawContent()
                        rotate(angle) {
                            drawRoundRect(
                                brush = Brush.sweepGradient(
                                    listOf(
                                        BridgeColors.SignalMint,
                                        BridgeColors.SignalCyan,
                                        BridgeColors.SafetyOrange,
                                        BridgeColors.SignalMint
                                    )
                                ),
                                cornerRadius = CornerRadius(24.dp.toPx()),
                                style = Stroke(width = 2.5.dp.toPx())
                            )
                        }
                    }
                } else {
                    Modifier.border(1.dp, BridgeColors.RimHighlight, shape)
                }
            )
            .background(BridgeColors.Plate)
            .clickable {
                tactile.confirm()
                onClick()
            }
            .padding(16.dp)
    ) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(38.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(BridgeColors.SignalCyan.copy(alpha = 0.16f))
                ) {
                    Icon(Icons.Rounded.FileUpload, contentDescription = null, tint = BridgeColors.SignalCyan, modifier = Modifier.size(20.dp))
                }
                Spacer(Modifier.width(14.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (isTransferring) label.orEmpty() else "Send Photo or File",
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = when {
                            isTransferring -> "Saving straight to Mac Downloads"
                            connected -> "Encrypted handoff to Mac · also in Share menu"
                            else -> "Link Mac to beam photos and files"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 2
                    )
                }
                if (isTransferring) {
                    RollingMetricText(
                        text = "${((progress ?: 0f) * 100).roundToInt()}%",
                        style = MaterialTheme.typography.labelMedium,
                        color = BridgeColors.SignalCyan,
                        reducedMotion = reducedMotion
                    )
                } else {
                    Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = BridgeColors.InkTertiary, modifier = Modifier.size(20.dp))
                }
            }

            if (isTransferring) {
                Spacer(Modifier.height(12.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(CircleShape)
                        .background(BridgeColors.TrackRecessed)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth((progress ?: 0f).coerceIn(0.05f, 1f))
                            .fillMaxHeight()
                            .clip(CircleShape)
                            .background(Brush.horizontalGradient(listOf(BridgeColors.SignalCyan, BridgeColors.SignalMint)))
                    )
                }
            }
        }
    }
}

@Composable
fun RowHairline() {
    HorizontalDivider(
        color = LocalGlassPalette.current.hairline,
        thickness = 0.8.dp,
        modifier = Modifier.padding(start = 66.dp, end = 16.dp)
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
        val accent = if (isError) BridgeColors.SafetyOrange else BridgeColors.SignalMint
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .clip(CircleShape)
                .background(Color(0xF2111418))
                .border(1.dp, accent.copy(alpha = 0.5f), CircleShape)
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
                color = BridgeColors.InkPrimary,
                maxLines = 2
            )
        }
    }
}

/**
 * Clean Settings sheet — houses Universal Clipboard, 2FA Auto-Fill, sounds, setup checks, and recent activity.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsAndActivitySheet(
    state: BridgeUiState,
    tactile: TactileEngine,
    onToggleClipboard: (Boolean) -> Unit,
    onPushClipboard: () -> Unit,
    onToggleOtp: (Boolean) -> Unit,
    onPairBluetooth: () -> Unit,
    onOtpListenerAction: () -> Unit,
    onBatteryAction: () -> Unit,
    onToggleSounds: (Boolean) -> Unit,
    onCopyActivity: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val palette = LocalGlassPalette.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = palette.canvasStandby,
        contentColor = palette.inkPrimary
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 6.dp)
        ) {
            Text("Settings", style = MaterialTheme.typography.titleLarge)

            MachinedPlate {
                TactileToggleRow(
                    icon = Icons.Rounded.ContentPasteGo,
                    iconTint = BridgeColors.SignalCyan,
                    title = "Universal Clipboard",
                    subtitle = if (state.backgroundBridgeReady) {
                        "Two-way copy & paste in any app"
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
                    onCheckedChange = onToggleOtp
                )
                RowHairline()
                TactileToggleRow(
                    icon = Icons.AutoMirrored.Rounded.VolumeUp,
                    iconTint = BridgeColors.InkPrimary,
                    title = "Tactile Sounds",
                    subtitle = "Subtle audio clicks on controls",
                    checked = state.soundEffectsEnabled,
                    tactile = tactile,
                    onCheckedChange = onToggleSounds
                )
            }

            MachinedPlate {
                SetupStepRow(
                    title = "Keep Running in Background",
                    subtitle = if (state.batteryOptimizationIgnored) "Unrestricted · Stays connected" else "Allow unrestricted battery",
                    actionChip = if (state.batteryOptimizationIgnored) null else "Allow",
                    done = state.batteryOptimizationIgnored,
                    tactile = tactile,
                    onClick = onBatteryAction
                )
                RowHairline()
                SetupStepRow(
                    title = "Bluetooth Link",
                    subtitle = "Pair Mac once so Hotspot works offline",
                    actionChip = "Bluetooth",
                    done = state.transport == LinkTransport.BLE || state.transport == LinkTransport.WIFI_AND_BLE,
                    tactile = tactile,
                    onClick = onPairBluetooth
                )
                if (!state.notificationListenerEnabled) {
                    RowHairline()
                    SetupStepRow(
                        title = "2FA Code Access",
                        subtitle = "Allow reading SMS verification codes",
                        actionChip = "Enable",
                        done = false,
                        tactile = tactile,
                        onClick = onOtpListenerAction
                    )
                }
            }

            if (state.activityFeed.isNotEmpty()) {
                Spacer(Modifier.height(2.dp))
                Text("RECENT ACTIVITY", style = MaterialTheme.typography.labelMedium)
                MachinedPlate {
                    state.activityFeed.take(6).forEachIndexed { idx, entry ->
                        if (idx > 0) RowHairline()
                        ActivityRowCompact(entry = entry, tactile = tactile, onCopy = onCopyActivity)
                    }
                }
            }

            Spacer(Modifier.height(28.dp))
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
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable {
                tactile.confirm()
                onClick()
            }
            .padding(horizontal = 16.dp, vertical = 14.dp)
    ) {
        Icon(
            imageVector = if (done) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
            contentDescription = null,
            tint = if (done) BridgeColors.SignalMint else BridgeColors.InkTertiary,
            modifier = Modifier.size(22.dp)
        )
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(subtitle, style = MaterialTheme.typography.bodyMedium)
        }
        if (actionChip != null) {
            Spacer(Modifier.width(10.dp))
            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(BridgeColors.SignalCyan.copy(alpha = 0.16f))
                    .padding(horizontal = 12.dp, vertical = 6.dp)
            ) {
                Text(actionChip, style = MaterialTheme.typography.labelMedium, color = BridgeColors.SignalCyan)
            }
        }
    }
}

@Composable
private fun ActivityRowCompact(entry: ActivityEntry, tactile: TactileEngine, onCopy: (String) -> Unit) {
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
            .clickable(enabled = entry.copyableText != null) {
                tactile.tick()
                entry.copyableText?.let(onCopy)
            }
            .padding(horizontal = 16.dp, vertical = 11.dp)
    ) {
        Icon(icon, contentDescription = null, tint = BridgeColors.InkSecondary, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(entry.title, style = MaterialTheme.typography.titleMedium, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(entry.subtitle, style = MaterialTheme.typography.bodyMedium, fontSize = 12.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (entry.copyableText != null) {
            Icon(Icons.Rounded.ContentCopy, contentDescription = "Copy", tint = BridgeColors.InkTertiary, modifier = Modifier.size(15.dp))
            Spacer(Modifier.width(8.dp))
        }
        Text(timeText, style = MaterialTheme.typography.labelSmall)
    }
}
