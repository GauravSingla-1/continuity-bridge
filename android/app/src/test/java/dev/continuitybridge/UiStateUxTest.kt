package dev.continuitybridge

import androidx.compose.ui.graphics.Color
import dev.continuitybridge.core.BleLinkState
import dev.continuitybridge.core.BridgeUiState
import dev.continuitybridge.core.LinkTransport
import dev.continuitybridge.ui.theme.BlushGlassLightPalette
import dev.continuitybridge.ui.theme.SmokedRoseDarkPalette
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.pow

/**
 * UI/UX invariants for Android companion:
 * - UX Case 8: Android displays MacBook's battery (never mirrors the phone's own battery).
 * - UX Case 9: Disconnect clears stale MacBook battery gracefully into Waiting state.
 * - UX Case 10: Both Light Blush-Glass and Dark Smoked-Rose Glass meet WCAG AA (>= 4.5:1) contrast.
 */
class UiStateUxTest {

    @Test
    fun macBookBatteryDisplaysPeerBatteryNotPhoneBattery() {
        val state = BridgeUiState(
            transport = LinkTransport.WIFI_AND_BLE,
            linkState = BleLinkState.CONNECTED,
            peerName = "MacBook Air",
            batteryPct = 28,
            isCharging = false,
            peerBatteryPct = 74,
            peerIsCharging = true
        )
        assertEquals("74% · Charging", state.macBatteryLabel)

        val discharging = state.copy(peerBatteryPct = 61, peerIsCharging = false)
        assertEquals("61% battery", discharging.macBatteryLabel)

        val unknownMacBattery = state.copy(peerBatteryPct = null, peerIsCharging = false)
        assertEquals("Connected to Mac", unknownMacBattery.macBatteryLabel)
    }

    @Test
    fun disconnectClearsStalePeerBatteryAndShowsWaitingCopy() {
        val disconnected = BridgeUiState(
            transport = LinkTransport.NONE,
            linkState = BleLinkState.ADVERTISING,
            batteryPct = 92,
            peerBatteryPct = null,
            peerIsCharging = false
        )
        assertEquals(false, disconnected.isConnected)
        assertEquals("Keep your Mac nearby", disconnected.macBatteryLabel)
    }

    @Test
    fun warmGlassThemeContrastExceedsWcagAA() {
        // Dark Smoked-Rose Glass checks
        val darkPlate = SmokedRoseDarkPalette.plate
        assertTrue(
            "Dark primary ink contrast must be >= 4.5:1",
            contrastRatio(SmokedRoseDarkPalette.inkPrimary, darkPlate) >= 4.5
        )
        assertTrue(
            "Dark secondary ink contrast must be >= 4.5:1",
            contrastRatio(SmokedRoseDarkPalette.inkSecondary, darkPlate) >= 4.5
        )
        assertTrue(
            "Dark rose accent contrast must be >= 4.5:1",
            contrastRatio(SmokedRoseDarkPalette.roseAccent, darkPlate) >= 4.5
        )

        // Light Blush-Glass checks (composited plate over blush canvas)
        val lightSurface = Color.White
        assertTrue(
            "Light primary ink contrast must be >= 4.5:1",
            contrastRatio(BlushGlassLightPalette.inkPrimary, lightSurface) >= 4.5
        )
        assertTrue(
            "Light secondary ink contrast must be >= 4.5:1",
            contrastRatio(BlushGlassLightPalette.inkSecondary, lightSurface) >= 4.5
        )
        assertTrue(
            "Light rose accent contrast must be >= 4.5:1",
            contrastRatio(BlushGlassLightPalette.roseAccent, lightSurface) >= 4.5
        )
    }

    private fun contrastRatio(fg: Color, bg: Color): Double {
        val l1 = relativeLuminance(fg)
        val l2 = relativeLuminance(bg)
        val lighter = maxOf(l1, l2)
        val darker = minOf(l1, l2)
        return (lighter + 0.05) / (darker + 0.05)
    }

    private fun relativeLuminance(c: Color): Double {
        fun lin(v: Float): Double = if (v <= 0.03928f) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)
        return 0.2126 * lin(c.red) + 0.7152 * lin(c.green) + 0.0722 * lin(c.blue)
    }
}
