package dev.continuitybridge.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentPasteGo
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.WifiTethering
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
import androidx.compose.ui.unit.dp
import dev.continuitybridge.core.BridgeUiState
import dev.continuitybridge.core.HotspotStatus
import dev.continuitybridge.core.ShizukuHealth
import dev.continuitybridge.ui.components.ActionRow
import dev.continuitybridge.ui.components.DevicePresenceHero
import dev.continuitybridge.ui.components.GroupedCard
import dev.continuitybridge.ui.components.QrPairingSheet
import dev.continuitybridge.ui.components.RowHairline
import dev.continuitybridge.ui.components.SetupAndSettingsSheet
import dev.continuitybridge.ui.components.SetupPromptPill
import dev.continuitybridge.ui.components.ToggleControlRow
import dev.continuitybridge.ui.components.TransferProgressBanner
import dev.continuitybridge.ui.theme.BridgeColors

/**
 * Minimal, Apple-inspired single-screen home:
 * 1. Quiet top bar (Title + QR + Settings)
 * 2. Spacious breathing Device Presence hero
 * 3. Optional one-line setup pill (disappears once setup completes)
 * 4. One grouped control card (Hotspot, Clipboard, 2FA Codes) + Send File card
 */
@Composable
fun MainScreen(
    state: BridgeUiState,
    onStartBridge: () -> Unit,
    onToggleHotspot: () -> Unit,
    onToggleClipboard: (Boolean) -> Unit,
    onToggleOtp: (Boolean) -> Unit,
    onSendFileClick: () -> Unit,
    onPairCompanion: () -> Unit,
    onShizukuAction: () -> Unit,
    onOtpListenerAction: () -> Unit,
    onBatteryAction: () -> Unit,
    onCopyActivity: (String) -> Unit
) {
    var showQrSheet by remember { mutableStateOf(false) }
    var showSetupSheet by remember { mutableStateOf(false) }

    val missingSteps = listOf(
        state.shizukuHealth == ShizukuHealth.READY,
        state.notificationListenerEnabled,
        state.batteryOptimizationIgnored
    ).count { !it }

    val isHotspotOn = state.hotspotStatus == HotspotStatus.ACTIVE
    val isHotspotBusy = state.hotspotStatus == HotspotStatus.STARTING || state.hotspotStatus == HotspotStatus.STOPPING

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(BridgeColors.Background)
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(16.dp),
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 14.dp)
        ) {
            // Minimal Top Bar
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = "Continuity",
                    style = MaterialTheme.typography.headlineLarge,
                    modifier = Modifier.weight(1f)
                )
                IconCircleButton(
                    icon = Icons.Rounded.QrCode2,
                    contentDescription = "Pair with Mac",
                    onClick = { showQrSheet = true }
                )
                Spacer(Modifier.width(10.dp))
                Box {
                    IconCircleButton(
                        icon = Icons.Rounded.Tune,
                        contentDescription = "Setup & Details",
                        onClick = { showSetupSheet = true }
                    )
                    if (missingSteps > 0) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .size(9.dp)
                                .clip(CircleShape)
                                .background(BridgeColors.Amber)
                        )
                    }
                }
            }

            // Spacious Hero Device Presence Ring
            DevicePresenceHero(
                linkState = state.linkState,
                peerName = state.peerName,
                onClick = onStartBridge
            )

            // Subtle Setup Pill (hidden automatically once all 3 steps are done)
            AnimatedVisibility(visible = missingSteps > 0, enter = fadeIn(), exit = fadeOut()) {
                SetupPromptPill(
                    remainingCount = missingSteps,
                    onClick = { showSetupSheet = true }
                )
            }

            // Active file transfer bar
            AnimatedVisibility(visible = state.activeTransferProgress != null && state.activeTransferLabel != null) {
                TransferProgressBanner(
                    progress = state.activeTransferProgress ?: 0f,
                    label = state.activeTransferLabel.orEmpty()
                )
            }

            // Primary Continuity Controls (Apple Settings Grouped Card)
            GroupedCard {
                ToggleControlRow(
                    icon = Icons.Rounded.WifiTethering,
                    iconBg = BridgeColors.Green,
                    title = "Instant Hotspot",
                    subtitle = when (state.hotspotStatus) {
                        HotspotStatus.ACTIVE -> state.hotspotSsid ?: "Active for Mac"
                        HotspotStatus.STARTING -> "Turning on…"
                        HotspotStatus.STOPPING -> "Turning off…"
                        HotspotStatus.ERROR -> "Check Shizuku in Setup"
                        HotspotStatus.OFF -> "Share internet automatically"
                    },
                    checked = isHotspotOn,
                    enabled = !isHotspotBusy,
                    onCheckedChange = { onToggleHotspot() }
                )
                RowHairline()
                ToggleControlRow(
                    icon = Icons.Rounded.ContentPasteGo,
                    iconBg = BridgeColors.Blue,
                    title = "Universal Clipboard",
                    subtitle = "Copy & paste between phone and Mac",
                    checked = state.clipboardSyncEnabled,
                    onCheckedChange = onToggleClipboard
                )
                RowHairline()
                ToggleControlRow(
                    icon = Icons.Rounded.Key,
                    iconBg = BridgeColors.Amber,
                    title = "2FA Auto-Fill",
                    subtitle = "Send SMS verification codes to Mac",
                    checked = state.otpSyncEnabled,
                    onCheckedChange = onToggleOtp
                )
            }

            // Single Clean Share Action
            GroupedCard {
                ActionRow(
                    icon = Icons.Rounded.FileUpload,
                    iconBg = BridgeColors.Indigo,
                    title = "Send Photo or File",
                    subtitle = "Fast Wi-Fi handoff straight to Mac Downloads",
                    onClick = onSendFileClick
                )
            }

            Spacer(Modifier.height(12.dp))
        }

        if (showQrSheet) {
            QrPairingSheet(
                deviceName = state.localDeviceName,
                pairingUri = state.pairingUri,
                onPairCompanion = {
                    showQrSheet = false
                    onPairCompanion()
                },
                onDismiss = { showQrSheet = false }
            )
        }

        if (showSetupSheet) {
            SetupAndSettingsSheet(
                state = state,
                onShizukuAction = onShizukuAction,
                onOtpListenerAction = onOtpListenerAction,
                onBatteryAction = onBatteryAction,
                onCopyActivity = onCopyActivity,
                onDismiss = { showSetupSheet = false }
            )
        }
    }
}

@Composable
private fun IconCircleButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    contentDescription: String,
    onClick: () -> Unit
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(38.dp)
            .clip(CircleShape)
            .background(BridgeColors.SurfaceElevated)
            .clickable(onClick = onClick)
    ) {
        Icon(icon, contentDescription = contentDescription, tint = BridgeColors.TextPrimary, modifier = Modifier.size(19.dp))
    }
}
