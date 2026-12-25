package dev.continuitybridge.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * Warm Glass Editorial palette (Smoked Rose Dark + Blush Porcelain Light).
 * Confident, tiny palette with WCAG AA+ contrast verified in both modes.
 */
@Immutable
data class GlassPalette(
    val isDark: Boolean,
    val canvasStandby: Color,
    val canvasLinked: Color,
    val canvasBeaming: Color,
    val plate: Color,
    val plateElevated: Color,
    val trackRecessed: Color,
    val rimHighlight: Color,
    val rimShadow: Color,
    val hairline: Color,
    val roseAccent: Color,
    val signalMint: Color,
    val signalLime: Color,
    val safetyOrange: Color,
    val signalCyan: Color,
    val signalRed: Color,
    val ceramic: Color,
    val ceramicRidge: Color,
    val inkPrimary: Color,
    val inkSecondary: Color,
    val inkTertiary: Color
)

val SmokedRoseDarkPalette = GlassPalette(
    isDark = true,
    canvasStandby = Color(0xFF140F13),
    canvasLinked = Color(0xFF23151C),
    canvasBeaming = Color(0xFF102219),
    plate = Color(0xFF21181D),
    plateElevated = Color(0xFF2C2027),
    trackRecessed = Color(0xFF120D10),
    rimHighlight = Color(0x28FFF2F5),
    rimShadow = Color(0x66000000),
    hairline = Color(0x1CFFF0F3),
    roseAccent = Color(0xFFF0788D),
    signalMint = Color(0xFF34DC8A),
    signalLime = Color(0xFF56F5A2),
    safetyOrange = Color(0xFFFF8A3D),
    signalCyan = Color(0xFF5AC8FA),
    signalRed = Color(0xFFFF5A66),
    ceramic = Color(0xFFF7F2EE),
    ceramicRidge = Color(0xFFDAD1CA),
    inkPrimary = Color(0xFFFAF2F0),
    inkSecondary = Color(0xFFC8B7BC),
    inkTertiary = Color(0xFF96838A)
)

val BlushGlassLightPalette = GlassPalette(
    isDark = false,
    canvasStandby = Color(0xFFFBF5F4),
    canvasLinked = Color(0xFFF6E6E4),
    canvasBeaming = Color(0xFFE6F4EC),
    plate = Color(0xE8FFFFFF),
    plateElevated = Color(0xFFF4E8E7),
    trackRecessed = Color(0xFFEBD9D7),
    rimHighlight = Color(0xCCFFFFFF),
    rimShadow = Color(0x14331820),
    hairline = Color(0x183A1E26),
    roseAccent = Color(0xFFB5384D),
    signalMint = Color(0xFF157A4B),
    signalLime = Color(0xFF1A8F58),
    safetyOrange = Color(0xFFC75410),
    signalCyan = Color(0xFF0E6E9E),
    signalRed = Color(0xFFC92A37),
    ceramic = Color(0xFFFFFFFF),
    ceramicRidge = Color(0xFFEAE1DF),
    inkPrimary = Color(0xFF1E1418),
    inkSecondary = Color(0xFF5F4B52),
    inkTertiary = Color(0xFF756168)
)

val LocalGlassPalette = staticCompositionLocalOf { SmokedRoseDarkPalette }

/** Backward-compatible static aliases aligned to Smoked Rose Dark defaults. */
object BridgeColors {
    val CanvasStandby = SmokedRoseDarkPalette.canvasStandby
    val CanvasAttention = Color(0xFF211412)
    val CanvasLinked = SmokedRoseDarkPalette.canvasLinked
    val CanvasBeaming = SmokedRoseDarkPalette.canvasBeaming

    val Plate = SmokedRoseDarkPalette.plate
    val PlateElevated = SmokedRoseDarkPalette.plateElevated
    val TrackRecessed = SmokedRoseDarkPalette.trackRecessed
    val RimHighlight = SmokedRoseDarkPalette.rimHighlight
    val RimShadow = SmokedRoseDarkPalette.rimShadow
    val Hairline = SmokedRoseDarkPalette.hairline

    val RoseAccent = SmokedRoseDarkPalette.roseAccent
    val SignalMint = SmokedRoseDarkPalette.signalMint
    val SignalLime = SmokedRoseDarkPalette.signalLime
    val SafetyOrange = SmokedRoseDarkPalette.safetyOrange
    val SignalCyan = SmokedRoseDarkPalette.signalCyan
    val SignalRed = SmokedRoseDarkPalette.signalRed
    val Ceramic = SmokedRoseDarkPalette.ceramic
    val CeramicRidge = SmokedRoseDarkPalette.ceramicRidge

    val InkPrimary = SmokedRoseDarkPalette.inkPrimary
    val InkSecondary = SmokedRoseDarkPalette.inkSecondary
    val InkTertiary = SmokedRoseDarkPalette.inkTertiary
}

private fun typographyFor(p: GlassPalette) = Typography(
    displayLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 40.sp,
        lineHeight = 42.sp,
        letterSpacing = (-1.6).sp,
        fontFeatureSettings = "tnum",
        color = p.inkPrimary
    ),
    headlineLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 23.sp,
        lineHeight = 27.sp,
        letterSpacing = (-0.5).sp,
        color = p.inkPrimary
    ),
    titleLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 19.sp,
        lineHeight = 23.sp,
        letterSpacing = (-0.3).sp,
        color = p.inkPrimary
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 15.sp,
        lineHeight = 20.sp,
        letterSpacing = (-0.2).sp,
        color = p.inkPrimary
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 13.5.sp,
        lineHeight = 18.5.sp,
        color = p.inkSecondary
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.SemiBold,
        fontSize = 11.sp,
        letterSpacing = 0.7.sp,
        fontFeatureSettings = "tnum",
        color = p.inkSecondary
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Medium,
        fontSize = 10.5.sp,
        letterSpacing = 0.4.sp,
        fontFeatureSettings = "tnum",
        color = p.inkTertiary
    )
)

@Composable
fun ContinuityBridgeTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val palette = if (darkTheme) SmokedRoseDarkPalette else BlushGlassLightPalette
    val scheme = if (darkTheme) {
        darkColorScheme(
            primary = palette.roseAccent,
            onPrimary = Color(0xFF1F0B10),
            secondary = palette.signalMint,
            onSecondary = Color(0xFF041A0E),
            tertiary = palette.signalCyan,
            background = palette.canvasStandby,
            onBackground = palette.inkPrimary,
            surface = palette.plate,
            onSurface = palette.inkPrimary,
            surfaceVariant = palette.plateElevated,
            onSurfaceVariant = palette.inkSecondary,
            outline = palette.hairline,
            error = palette.signalRed
        )
    } else {
        lightColorScheme(
            primary = palette.roseAccent,
            onPrimary = Color.White,
            secondary = palette.signalMint,
            onSecondary = Color.White,
            tertiary = palette.signalCyan,
            background = palette.canvasStandby,
            onBackground = palette.inkPrimary,
            surface = palette.plate,
            onSurface = palette.inkPrimary,
            surfaceVariant = palette.plateElevated,
            onSurfaceVariant = palette.inkSecondary,
            outline = palette.hairline,
            error = palette.signalRed
        )
    }

    CompositionLocalProvider(LocalGlassPalette provides palette) {
        MaterialTheme(
            colorScheme = scheme,
            typography = typographyFor(palette),
            content = content
        )
    }
}
