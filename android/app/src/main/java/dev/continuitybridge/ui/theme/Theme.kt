package dev.continuitybridge.ui.theme

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat

/**
 * Warm Glass Editorial palette (Smoked Rose-Obsidian Dark + Blush-Porcelain Light).
 * Confident, tiny palette with WCAG AA (>= 4.5:1) contrast verified on all ink & accent pairs.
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
    canvasBeaming = Color(0xFF0E2219),
    plate = Color(0xFF21181D),
    plateElevated = Color(0xFF2D2128),
    trackRecessed = Color(0xFF130E11),
    rimHighlight = Color(0x2EFFF4F6),
    rimShadow = Color(0x66000000),
    hairline = Color(0x1EFFF0F3),
    roseAccent = Color(0xFFF0788D),
    signalMint = Color(0xFF34DC8A),
    signalLime = Color(0xFF56F5A2),
    safetyOrange = Color(0xFFFF964F),
    signalCyan = Color(0xFF64D2FF),
    signalRed = Color(0xFFFF6470),
    ceramic = Color(0xFFF7F2EE),
    ceramicRidge = Color(0xFFDAD1CA),
    inkPrimary = Color(0xFFFAF2F0),
    inkSecondary = Color(0xFFCBBBC0),
    inkTertiary = Color(0xFF9F8C93)
)

val BlushGlassLightPalette = GlassPalette(
    isDark = false,
    canvasStandby = Color(0xFFFBF5F4),
    canvasLinked = Color(0xFFF6E7E5),
    canvasBeaming = Color(0xFFE5F4EC),
    plate = Color(0xF0FFFFFF),
    plateElevated = Color(0xFFF4E7E5),
    trackRecessed = Color(0xFFEEDCD9),
    rimHighlight = Color(0xEEFFFFFF),
    rimShadow = Color(0x16331820),
    hairline = Color(0x1A3A1E26),
    roseAccent = Color(0xFFB5384D),
    signalMint = Color(0xFF0E693F),
    signalLime = Color(0xFF137C4C),
    safetyOrange = Color(0xFF9E3C04),
    signalCyan = Color(0xFF0E6E9E),
    signalRed = Color(0xFFC42634),
    ceramic = Color(0xFFFFFFFF),
    ceramicRidge = Color(0xFFEAE1DF),
    inkPrimary = Color(0xFF1E1418),
    inkSecondary = Color(0xFF5D4950),
    inkTertiary = Color(0xFF6F5B62)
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
        fontSize = 52.sp,
        lineHeight = 54.sp,
        letterSpacing = (-2.2).sp,
        fontFeatureSettings = "tnum",
        color = p.inkPrimary
    ),
    headlineLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 26.sp,
        lineHeight = 30.sp,
        letterSpacing = (-0.6).sp,
        color = p.inkPrimary
    ),
    titleLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 20.sp,
        lineHeight = 24.sp,
        letterSpacing = (-0.35).sp,
        color = p.inkPrimary
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 15.5.sp,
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
        letterSpacing = 0.45.sp,
        fontFeatureSettings = "tnum",
        color = p.inkTertiary
    )
)

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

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

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = view.context.findActivity()?.window ?: return@SideEffect
            WindowCompat.setDecorFitsSystemWindows(window, false)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                window.isNavigationBarContrastEnforced = false
            }
            val controller = WindowCompat.getInsetsController(window, window.decorView)
            controller.isAppearanceLightStatusBars = !darkTheme
            controller.isAppearanceLightNavigationBars = !darkTheme
        }
    }

    CompositionLocalProvider(LocalGlassPalette provides palette) {
        MaterialTheme(
            colorScheme = scheme,
            typography = typographyFor(palette),
            content = content
        )
    }
}
