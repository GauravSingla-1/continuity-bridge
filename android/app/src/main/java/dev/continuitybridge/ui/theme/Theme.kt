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
 * Refined Apple-inspired dark palette: pure quiet backdrop, calm elevated surfaces,
 * hairline dividers, and deliberate semantic accents (System Blue, Green, Amber).
 */
object BridgeColors {
    val Background = Color(0xFF000000)
    val Surface = Color(0xFF141416)
    val SurfaceElevated = Color(0xFF1C1C1F)
    val Hairline = Color(0x1AFFFFFF)

    val Blue = Color(0xFF0A84FF)
    val Green = Color(0xFF30D158)
    val Indigo = Color(0xFF5E5CE6)
    val Amber = Color(0xFFFF9F0A)
    val Red = Color(0xFFFF453A)

    val TextPrimary = Color(0xFFFFFFFF)
    val TextSecondary = Color(0xFF98989F)
    val TextTertiary = Color(0xFF636366)
}

private val AppleDarkScheme = darkColorScheme(
    primary = BridgeColors.Blue,
    onPrimary = Color.White,
    secondary = BridgeColors.Green,
    onSecondary = Color.Black,
    tertiary = BridgeColors.Indigo,
    background = BridgeColors.Background,
    onBackground = BridgeColors.TextPrimary,
    surface = BridgeColors.Surface,
    onSurface = BridgeColors.TextPrimary,
    surfaceVariant = BridgeColors.SurfaceElevated,
    onSurfaceVariant = BridgeColors.TextSecondary,
    outline = BridgeColors.Hairline,
    error = BridgeColors.Red
)

private val AppleTypography = Typography(
    headlineLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 26.sp,
        letterSpacing = (-0.5).sp,
        color = BridgeColors.TextPrimary
    ),
    titleLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 21.sp,
        letterSpacing = (-0.3).sp,
        color = BridgeColors.TextPrimary
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 15.5.sp,
        letterSpacing = (-0.15).sp,
        color = BridgeColors.TextPrimary
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 13.5.sp,
        lineHeight = 19.sp,
        color = BridgeColors.TextSecondary
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        color = BridgeColors.TextSecondary
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 11.5.sp,
        color = BridgeColors.TextTertiary
    )
)

@Composable
fun ContinuityBridgeTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = AppleDarkScheme,
        typography = AppleTypography,
        content = content
    )
}
