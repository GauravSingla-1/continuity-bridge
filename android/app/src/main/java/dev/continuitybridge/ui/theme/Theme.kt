package dev.continuitybridge.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * Tactile anodized transceiver palette:
 * Deep matte surfaces, warm ceramic bone ink, safety-orange setup accent,
 * and signal-mint live link accent. Zero generic SaaS purple/blue gradients.
 */
object BridgeColors {
    // Adaptive canvas foundations
    val CanvasStandby = Color(0xFF0C0E11)
    val CanvasAttention = Color(0xFF15100C)
    val CanvasLinked = Color(0xFF091712)
    val CanvasBeaming = Color(0xFF0A2116)

    // Machined surfaces
    val Plate = Color(0xFF15181D)
    val PlateElevated = Color(0xFF1D2229)
    val TrackRecessed = Color(0xFF0A0C0F)
    val RimHighlight = Color(0x26FFFFFF)
    val RimShadow = Color(0x66000000)
    val Hairline = Color(0x18FFFFFF)

    // Confident signal accents
    val SignalMint = Color(0xFF2CE584)
    val SignalLime = Color(0xFF56FF9A)
    val SafetyOrange = Color(0xFFFF7A1A)
    val SignalCyan = Color(0xFF47C1FF)
    val SignalRed = Color(0xFFFF4D4F)
    val Ceramic = Color(0xFFF3F0E8)
    val CeramicRidge = Color(0xFFD6D1C6)

    // High-contrast ink (WCAG AA+ on every adaptive surface)
    val InkPrimary = Color(0xFFF5F3EE)
    val InkSecondary = Color(0xFFA9A69E)
    val InkTertiary = Color(0xFF6F6D67)
}

private val TransceiverDarkScheme = darkColorScheme(
    primary = BridgeColors.SignalMint,
    onPrimary = Color(0xFF041A0E),
    secondary = BridgeColors.SafetyOrange,
    onSecondary = Color(0xFF1A0B00),
    tertiary = BridgeColors.SignalCyan,
    background = BridgeColors.CanvasStandby,
    onBackground = BridgeColors.InkPrimary,
    surface = BridgeColors.Plate,
    onSurface = BridgeColors.InkPrimary,
    surfaceVariant = BridgeColors.PlateElevated,
    onSurfaceVariant = BridgeColors.InkSecondary,
    outline = BridgeColors.Hairline,
    error = BridgeColors.SignalRed
)

private val TransceiverTypography = Typography(
    displayLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Black,
        fontSize = 46.sp,
        lineHeight = 46.sp,
        letterSpacing = (-2.0).sp,
        fontFeatureSettings = "tnum",
        color = BridgeColors.InkPrimary
    ),
    headlineLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 24.sp,
        lineHeight = 28.sp,
        letterSpacing = (-0.6).sp,
        color = BridgeColors.InkPrimary
    ),
    titleLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 20.sp,
        lineHeight = 24.sp,
        letterSpacing = (-0.4).sp,
        color = BridgeColors.InkPrimary
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 15.5.sp,
        lineHeight = 20.sp,
        letterSpacing = (-0.2).sp,
        color = BridgeColors.InkPrimary
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 13.5.sp,
        lineHeight = 18.5.sp,
        color = BridgeColors.InkSecondary
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.SemiBold,
        fontSize = 11.5.sp,
        letterSpacing = 0.8.sp,
        fontFeatureSettings = "tnum",
        color = BridgeColors.InkSecondary
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        letterSpacing = 0.4.sp,
        fontFeatureSettings = "tnum",
        color = BridgeColors.InkTertiary
    )
)

@Composable
fun ContinuityBridgeTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = TransceiverDarkScheme,
        typography = TransceiverTypography,
        content = content
    )
}
