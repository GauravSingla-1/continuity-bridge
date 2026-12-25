package dev.continuitybridge

import androidx.compose.ui.graphics.Color
import dev.continuitybridge.ble.PacketChunker
import dev.continuitybridge.ble.ReassembledMessage
import dev.continuitybridge.core.BleLinkState
import dev.continuitybridge.core.BridgeUiState
import dev.continuitybridge.core.ConnectionReadiness
import dev.continuitybridge.core.ConnectionReadinessInput
import dev.continuitybridge.core.ConnectionReadinessValidator
import dev.continuitybridge.core.CryptoBox
import dev.continuitybridge.core.DedupeCache
import dev.continuitybridge.core.HotspotStatus
import dev.continuitybridge.core.LinkTransport
import dev.continuitybridge.core.NotificationFilter
import dev.continuitybridge.core.OnboardingConstants
import dev.continuitybridge.core.OnboardingEvent
import dev.continuitybridge.core.OnboardingSnapshot
import dev.continuitybridge.core.OnboardingStateMachine
import dev.continuitybridge.core.OnboardingStep
import dev.continuitybridge.core.PhoneNotification
import dev.continuitybridge.core.PhoneNotificationCodec
import dev.continuitybridge.core.PhoneNotificationProcessor
import dev.continuitybridge.core.ProtocolConstants
import dev.continuitybridge.core.ReadinessAction
import dev.continuitybridge.core.ReadinessHotspotState
import dev.continuitybridge.core.ReadinessPlatform
import dev.continuitybridge.core.ReadinessSeverity
import dev.continuitybridge.core.ReadinessTint
import dev.continuitybridge.core.ReadinessWarningKind
import dev.continuitybridge.core.Step1CtaAction
import dev.continuitybridge.core.Step1PermissionOutcome
import dev.continuitybridge.core.Step3ReadinessKind
import dev.continuitybridge.core.TlvCodec
import dev.continuitybridge.core.TlvCodec.getBoolean
import dev.continuitybridge.core.TlvCodec.getString
import dev.continuitybridge.sync.OtpExtractor
import dev.continuitybridge.ui.theme.BlushGlassLightPalette
import dev.continuitybridge.ui.theme.SmokedRoseDarkPalette
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.nio.charset.StandardCharsets
import kotlin.math.pow

/**
 * Exhaustive Critical User Journey (CUJ) & Property-Based State-Machine Suite for Android.
 *
 * Coverage guarantees:
 * 1. 100% Cartesian Product Radio & Permission Matrix: 3,584 exact state tuples (0 skipped) across
 *    both Android & macOS platforms, every radio/permission/link combination, and all 7 hotspot states,
 *    plus full `BridgeUiState.readiness` & `macBatteryLabel` parity checks.
 * 2. 100% Cartesian Product Onboarding Matrix: 2,560 exact fresh/partial/completed/replay snapshots
 *    across API 30..36 + complete multi-step permission/radio/link/skip/back state-machine journeys.
 * 3. 6,000 Deterministic Seeded Stateful Multi-Step CUJ Journeys (~100,000+ transitions) spanning
 *    BT/Wi-Fi mid-session toggles, BLE-only Wi-Fi-off warnings, MacBook battery telemetry isolation,
 *    Android -> Mac Notification Mirroring (bursts, updates, out-of-order rejection, filters, 2-way
 *    dismiss, snapshot reconciliation, own-package & spam filtering), OTP extraction & false-positive
 *    guards, clipboard echo suppression, and multi-chunk BLE MTU-23..512 framing + AES-256-GCM.
 * 4. Full WCAG AA (>= 4.5:1) UI contrast audit across both Smoked Rose Dark & Blush Porcelain Light.
 */
class ExhaustiveCujMatrixTest {

    // MARK: - Deterministic Seeded PRNG (SplitMix64)

    private class SeededRng(private var state: Long) {
        fun nextLong(): Long {
            state += -0x61c8864680b583ebL // 0x9E3779B97F4A7C15
            var z = state
            z = (z xor (z ushr 30)) * -0x40a7b892e31b1a47L // 0xBF58476D1CE4E5B9
            z = (z xor (z ushr 27)) * -0x6b2fb644ecceee15L // 0x94D049BB133111EB
            return z xor (z ushr 31)
        }

        fun nextInt(bound: Int): Int {
            require(bound > 0)
            return ((nextLong() ushr 1) % bound.toLong()).toInt()
        }

        fun nextBoolean(): Boolean = (nextLong() and 1L) == 1L

        fun <T> pick(items: List<T>): T = items[nextInt(items.size)]
    }

    // MARK: - Shared Invariant Helpers

    private fun containsEmoji(text: String): Boolean {
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            if ((cp in 0x1F000..0x1FAFF) || (cp in 0x2600..0x27BF) || cp == 0xFE0F) {
                return true
            }
            i += Character.charCount(cp)
        }
        return false
    }

    private fun containsUnsafeBidiOrControl(text: String): Boolean {
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            if (cp < 0x20 || cp == 0x7F || (cp in 0x80..0x9F) ||
                cp == 0xFEFF || cp == 0x061C || cp == 0x200E || cp == 0x200F ||
                (cp in 0x202A..0x202E) || (cp in 0x2066..0x2069)
            ) {
                return true
            }
            i += Character.charCount(cp)
        }
        return false
    }

    private fun assertReadinessInvariants(
        input: ConnectionReadinessInput,
        result: ConnectionReadiness,
        context: String
    ) {
        assertTrue("Empty badge for $context", result.badge.isNotEmpty())
        assertTrue("Empty title for $context", result.title.isNotEmpty())
        assertTrue("Empty subtitle for $context", result.subtitle.isNotEmpty())
        assertTrue(
            "Title '${result.title}' (${result.title.length}) exceeds ${ConnectionReadinessValidator.MAX_TITLE_LENGTH} for $context",
            result.title.length <= ConnectionReadinessValidator.MAX_TITLE_LENGTH
        )
        assertTrue(
            "Subtitle '${result.subtitle}' (${result.subtitle.length}) exceeds ${ConnectionReadinessValidator.MAX_SUBTITLE_LENGTH} for $context",
            result.subtitle.length <= ConnectionReadinessValidator.MAX_SUBTITLE_LENGTH
        )
        assertFalse("Emoji in badge '${result.badge}' for $context", containsEmoji(result.badge))
        assertFalse("Emoji in title '${result.title}' for $context", containsEmoji(result.title))
        assertFalse("Emoji in subtitle '${result.subtitle}' for $context", containsEmoji(result.subtitle))
        assertFalse("Emoji in ctaLabel '${result.ctaLabel}' for $context", containsEmoji(result.ctaLabel))
        assertFalse("Newline in title/subtitle for $context", result.title.contains('\n') || result.subtitle.contains('\n'))

        if (result.action == ReadinessAction.NONE) {
            assertEquals("NONE action must have empty CTA label for $context", "", result.ctaLabel)
        } else {
            assertTrue("Action ${result.action} must have non-empty CTA label for $context", result.ctaLabel.isNotEmpty())
        }

        for (w in result.allWarnings) {
            assertTrue("Warning fields must be non-empty for $context", w.title.isNotEmpty() && w.subtitle.isNotEmpty() && w.ctaLabel.isNotEmpty())
            assertTrue("Warning must have actionable CTA for $context", w.action != ReadinessAction.NONE)
            assertFalse("Emoji in warning for $context", containsEmoji(w.title) || containsEmoji(w.subtitle) || containsEmoji(w.ctaLabel))
        }

        if (!input.notificationAccessGranted) {
            assertEquals("Missing notification warning for $context", ReadinessWarningKind.NOTIFICATION_ACCESS_MISSING, result.notificationWarning?.kind)
            assertEquals("Wrong notification warning action for $context", ReadinessAction.OPEN_NOTIFICATION_ACCESS, result.notificationWarning?.action)
        } else {
            assertNull("Unexpected notification warning when granted for $context", result.notificationWarning)
        }

        val effectivelyConnected = input.isConnected || input.bleConnected || input.wifiConnected
        val lowerCombined = "${result.badge} ${result.title} ${result.subtitle}".lowercase()

        if (!effectivelyConnected) {
            when {
                !input.bluetoothPermissionGranted -> {
                    assertEquals("Expected Allow Bluetooth for $context", "Allow Bluetooth", result.title)
                    assertEquals("Expected OPEN_APP_SETTINGS for $context", ReadinessAction.OPEN_APP_SETTINGS, result.action)
                    assertEquals(ReadinessTint.AMBER, result.tint)
                    assertEquals(ReadinessSeverity.BLOCKED, result.severity)
                    assertTrue(result.isBlocked)
                    assertFalse("NEVER show Waiting when BT perm denied: $context", lowerCombined.contains("waiting"))
                    assertFalse("NEVER show waiting-nearby copy when BT perm denied: $context", lowerCombined.contains("keep your mac nearby") || lowerCombined.contains("keep your phone nearby"))
                }
                !input.bluetoothOn && !input.wifiOn -> {
                    assertEquals("Expected both radios title for $context", "Turn on Bluetooth & Wi-Fi", result.title)
                    assertTrue("Must name both Bluetooth and Wi-Fi: $context", result.title.contains("Bluetooth") && result.title.contains("Wi-Fi"))
                    assertEquals(ReadinessAction.OPEN_CONNECTIVITY_SETTINGS, result.action)
                    assertEquals(ReadinessTint.AMBER, result.tint)
                    assertEquals(ReadinessSeverity.BLOCKED, result.severity)
                    assertFalse("NEVER show Waiting when both radios off: $context", lowerCombined.contains("waiting"))
                    assertFalse("NEVER show nearby when both radios off: $context", lowerCombined.contains("nearby"))
                }
                !input.bluetoothOn && input.wifiOn -> {
                    assertEquals("Expected Turn on Bluetooth for $context", "Turn on Bluetooth", result.title)
                    assertEquals(ReadinessAction.ENABLE_BLUETOOTH, result.action)
                    assertEquals(ReadinessTint.AMBER, result.tint)
                    assertEquals(ReadinessSeverity.BLOCKED, result.severity)
                    assertFalse("NEVER show Waiting when BT off: $context", lowerCombined.contains("waiting"))
                }
                input.bluetoothOn && !input.wifiOn -> {
                    assertEquals("Expected Turn on Wi-Fi for $context", "Turn on Wi-Fi", result.title)
                    assertEquals(ReadinessAction.ENABLE_WIFI, result.action)
                    assertEquals(ReadinessTint.AMBER, result.tint)
                    assertEquals(ReadinessSeverity.BLOCKED, result.severity)
                    assertFalse("NEVER show Waiting when Wi-Fi off: $context", lowerCombined.contains("waiting"))
                    assertFalse("NEVER show nearby when Wi-Fi off: $context", lowerCombined.contains("nearby"))
                }
                else -> {
                    assertEquals("Expected Waiting only when all radios+perms ON: $context", "Waiting", result.title)
                    assertEquals(ReadinessAction.RESCAN, result.action)
                    assertEquals(ReadinessTint.WAITING, result.tint)
                    assertEquals(ReadinessSeverity.READY_TO_LINK, result.severity)
                    assertFalse(result.isBlocked)
                    if (input.platform == ReadinessPlatform.ANDROID) {
                        assertEquals("WAITING FOR MAC", result.badge)
                        assertTrue(result.subtitle.contains("Mac"))
                    } else {
                        assertEquals("WAITING FOR PHONE", result.badge)
                        assertTrue(result.subtitle.contains("phone"))
                    }
                }
            }
        } else {
            assertFalse("Connected state must never be BLOCKED: $context", result.isBlocked)
            assertFalse("Connected state must never say Waiting: $context", result.title == "Waiting")

            val hotspotUsesSoftApOrWaking = input.hotspotState == ReadinessHotspotState.CONNECTED ||
                input.hotspotState == ReadinessHotspotState.REQUESTING ||
                input.hotspotState == ReadinessHotspotState.JOINING

            if (input.bleConnected && !input.wifiConnected && !input.wifiOn && !hotspotUsesSoftApOrWaking) {
                assertEquals("BLE-only with Wi-Fi OFF must surface WIFI_OFF warning: $context", ReadinessWarningKind.WIFI_OFF, result.warning?.kind)
                assertEquals(ReadinessAction.ENABLE_WIFI, result.warning?.action)
                assertEquals(ReadinessSeverity.CONNECTED_DEGRADED, result.severity)
                assertTrue(result.hasRadioWarning)
            }

            // [S1-09] Active/starting/joining Hotspot must NOT surface misleading WIFI_OFF warning
            if (hotspotUsesSoftApOrWaking && !input.wifiOn) {
                assertFalse(
                    "[S1-09] Active/starting/joining Hotspot must NOT show misleading WIFI_OFF warning: $context",
                    result.warning?.kind == ReadinessWarningKind.WIFI_OFF
                )
            }

            if (input.bluetoothOn && input.wifiOn && input.bluetoothPermissionGranted) {
                assertNull("Fully healthy link must have null radio warning: $context", result.warning)
                assertEquals(ReadinessSeverity.CONNECTED, result.severity)
            }
        }
    }

    // MARK: - 1. Exhaustive 100% Cartesian Product Radio & Permission Matrix (3,584 Tuples)

    @Test
    fun exhaustiveRadioAndPermissionCartesianMatrix_all3584Tuples() {
        var evaluated = 0
        var disconnectedBlocked = 0
        var disconnectedWaiting = 0
        var connectedHealthy = 0
        var connectedDegraded = 0
        var bleOnlyWifiOffWarnings = 0

        for (platform in ReadinessPlatform.entries) {
            for (btOn in listOf(false, true)) {
                for (wifiOn in listOf(false, true)) {
                    for (btPerm in listOf(false, true)) {
                        for (locPerm in listOf(false, true)) {
                            for (notifAccess in listOf(false, true)) {
                                for (isConnected in listOf(false, true)) {
                                    for (bleConnected in listOf(false, true)) {
                                        for (wifiConnected in listOf(false, true)) {
                                            for (hotspotState in ReadinessHotspotState.entries) {
                                                val input = ConnectionReadinessInput(
                                                    platform = platform,
                                                    bluetoothOn = btOn,
                                                    wifiOn = wifiOn,
                                                    bluetoothPermissionGranted = btPerm,
                                                    locationPermissionGranted = locPerm,
                                                    notificationAccessGranted = notifAccess,
                                                    isConnected = isConnected,
                                                    bleConnected = bleConnected,
                                                    wifiConnected = wifiConnected,
                                                    hotspotState = hotspotState,
                                                    peerName = if (isConnected || bleConnected || wifiConnected) "MacBook Air" else null,
                                                    hotspotSsid = if (hotspotState == ReadinessHotspotState.CONNECTED || hotspotState == ReadinessHotspotState.JOINING) "Galaxy Hotspot 5G" else null,
                                                    hotspotFailureReason = if (hotspotState == ReadinessHotspotState.FAILED) "Hotspot busy — try again" else null
                                                )
                                                val result = ConnectionReadinessValidator.evaluate(input)
                                                val ctx = "plat=$platform bt=$btOn wifi=$wifiOn btPerm=$btPerm loc=$locPerm notif=$notifAccess conn=$isConnected ble=$bleConnected wConn=$wifiConnected hs=$hotspotState"
                                                assertReadinessInvariants(input, result, ctx)

                                                evaluated++
                                                when (result.severity) {
                                                    ReadinessSeverity.BLOCKED -> disconnectedBlocked++
                                                    ReadinessSeverity.READY_TO_LINK -> disconnectedWaiting++
                                                    ReadinessSeverity.CONNECTED -> connectedHealthy++
                                                    ReadinessSeverity.CONNECTED_DEGRADED -> connectedDegraded++
                                                }
                                                if (bleConnected && !wifiConnected && !wifiOn && result.warning?.kind == ReadinessWarningKind.WIFI_OFF) {
                                                    bleOnlyWifiOffWarnings++
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Verify BridgeUiState.readiness + macBatteryLabel truth across all Android radio/transport/hotspot states
        var bridgeStateChecked = 0
        for (btOn in listOf(false, true)) {
            for (wifiOn in listOf(false, true)) {
                for (btPerm in listOf(false, true)) {
                    for (notif in listOf(false, true)) {
                        for (transport in LinkTransport.entries) {
                            for (hs in HotspotStatus.entries) {
                                val ui = BridgeUiState(
                                    transport = transport,
                                    linkState = if (transport != LinkTransport.NONE) BleLinkState.CONNECTED else BleLinkState.IDLE,
                                    bluetoothOn = btOn,
                                    wifiOn = wifiOn,
                                    bluetoothPermissionGranted = btPerm,
                                    notificationListenerEnabled = notif,
                                    hotspotStatus = hs,
                                    batteryPct = 37,
                                    peerBatteryPct = if (transport != LinkTransport.NONE) 82 else null,
                                    peerIsCharging = true
                                )
                                val r = ui.readiness
                                if (!ui.isConnected) {
                                    assertEquals(r.subtitle, ui.macBatteryLabel)
                                    if (!btPerm || !btOn || !wifiOn) {
                                        assertFalse(ui.macBatteryLabel.lowercase().contains("keep your mac nearby"))
                                        assertFalse(r.title.lowercase().contains("waiting"))
                                    }
                                } else {
                                    assertEquals("82% · Charging", ui.macBatteryLabel)
                                    assertFalse("Phone battery (37%) must NEVER leak into Mac label", ui.macBatteryLabel.contains("37"))
                                }
                                bridgeStateChecked++
                            }
                        }
                    }
                }
            }
        }

        assertEquals(3_584, evaluated)
        assertEquals(320, bridgeStateChecked)
        assertTrue(disconnectedBlocked > 0 && disconnectedWaiting > 0 && connectedHealthy > 0 && connectedDegraded > 0 && bleOnlyWifiOffWarnings > 0)
        println("[CUJ-ANDROID] Cartesian Radio & Permission Matrix: $evaluated tuples + $bridgeStateChecked BridgeUiState states verified — 0 failures.")
    }

    // MARK: - 2. Exhaustive Onboarding Cartesian Matrix (2,560 Snapshots) + Full State-Machine Flows

    @Test
    fun exhaustiveOnboardingCartesianAndJourneyMatrix_all2560Snapshots() {
        val sdks = listOf(30, 31, 33, 35, 36)
        var evaluatedSnapshots = 0

        // Permission array contracts across Android 11, 12, 13+
        assertEquals(listOf(OnboardingConstants.PERM_ACCESS_FINE_LOCATION), OnboardingStateMachine.requiredRuntimePermissions(30))
        assertEquals(
            listOf(
                OnboardingConstants.PERM_BLUETOOTH_CONNECT,
                OnboardingConstants.PERM_BLUETOOTH_SCAN,
                OnboardingConstants.PERM_BLUETOOTH_ADVERTISE
            ),
            OnboardingStateMachine.requiredRuntimePermissions(31)
        )
        assertEquals(4, OnboardingStateMachine.requiredRuntimePermissions(33).size)
        assertTrue(OnboardingStateMachine.requiredRuntimePermissions(35).contains(OnboardingConstants.PERM_POST_NOTIFICATIONS))

        for (sdk in sdks) {
            for (completed in listOf(false, true)) {
                for (paired in listOf(false, true)) {
                    for (btPerm in listOf(false, true)) {
                        for (postNotif in listOf(false, true)) {
                            for (notifAccess in listOf(false, true)) {
                                for (btOn in listOf(false, true)) {
                                    for (wifiOn in listOf(false, true)) {
                                        for (connected in listOf(false, true)) {
                                            for (forceShow in listOf(false, true)) {
                                                val snap = OnboardingSnapshot(
                                                    onboardingCompleted = completed,
                                                    hasPairedBefore = paired,
                                                    bluetoothPermissionsGranted = btPerm,
                                                    postNotificationsGranted = postNotif,
                                                    notificationAccessGranted = notifAccess,
                                                    bluetoothOn = btOn,
                                                    wifiOn = wifiOn,
                                                    isConnected = connected,
                                                    bleConnected = connected && btOn && btPerm,
                                                    wifiConnected = connected && wifiOn,
                                                    peerName = if (connected) "MacBook Air" else null,
                                                    sdkInt = sdk,
                                                    forceShow = forceShow
                                                )

                                                // Auto-skip contract
                                                val shouldShow = OnboardingStateMachine.shouldShowOnboarding(snap)
                                                when {
                                                    forceShow -> assertTrue("forceShow must always show onboarding", shouldShow)
                                                    completed -> assertFalse("completed users must never see onboarding", shouldShow)
                                                    snap.coreRuntimePermissionsGranted && (paired || connected) ->
                                                        assertFalse("existing paired users with core perms must auto-skip", shouldShow)
                                                    else -> assertTrue("fresh/ungranted users should see onboarding", shouldShow)
                                                }

                                                // Verify presentation across ALL 3 steps for zero jargon, zero emoji, truthful Step 3
                                                val session = OnboardingStateMachine.createSession(snap)
                                                for (step in OnboardingStep.entries) {
                                                    val p = OnboardingStateMachine.present(session.copy(currentStep = step), snap)
                                                    for (str in p.visibleStrings) {
                                                        assertFalse("Forbidden jargon in '$str'", OnboardingStateMachine.containsForbiddenJargon(str))
                                                        assertFalse("Emoji in onboarding copy '$str'", containsEmoji(str))
                                                    }
                                                    assertTrue("Step 3 Start button must always be enabled", p.step3StartAlwaysEnabled)
                                                    if (step == OnboardingStep.READY_TO_LINK && !connected) {
                                                        if (!btPerm || !btOn || !wifiOn) {
                                                            assertFalse(
                                                                "Step 3 must NEVER show Waiting/Open Continuity when radio/perm blocked: ${p.headline}",
                                                                p.headline.contains("Waiting", ignoreCase = true) ||
                                                                    p.headline.contains("Open Continuity", ignoreCase = true)
                                                            )
                                                            assertTrue(
                                                                "Step 3 must expose at least one inline fix pill when blocked",
                                                                p.step3ShowAppSettingsFix || p.step3ShowBluetoothFix || p.step3ShowWifiFix
                                                            )
                                                        } else {
                                                            assertEquals(Step3ReadinessKind.READY_WAITING_FOR_MAC, p.step3Kind)
                                                            assertEquals("Open Continuity on your Mac", p.headline)
                                                        }
                                                    }
                                                }
                                                evaluatedSnapshots++
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // End-to-end Onboarding State Machine Flows:
        // Flow A: Fresh install -> permanent denial -> Open App Settings -> ON_RESUME grant -> Step 2 ON_RESUME grant -> Step 3 Mac links -> auto-complete
        var snapA = OnboardingSnapshot(bluetoothPermissionsGranted = false, notificationAccessGranted = false, bluetoothOn = false, wifiOn = true)
        var stA = OnboardingStateMachine.createSession(snapA)
        assertEquals(OnboardingStep.NEARBY_AND_ALERTS, stA.currentStep)
        // First deny (can retry)
        stA = OnboardingStateMachine.reduce(stA, OnboardingEvent.PermissionsResult(false, false, shouldShowBluetoothRationale = true), snapA)
        assertEquals(Step1PermissionOutcome.DENIED_CAN_RETRY, stA.step1Outcome)
        assertEquals(Step1CtaAction.REQUEST_PERMISSIONS, OnboardingStateMachine.present(stA, snapA).step1CtaAction)
        // Second deny (permanently denied -> switches to Open App Settings!)
        stA = OnboardingStateMachine.reduce(stA, OnboardingEvent.PermissionsResult(false, false, shouldShowBluetoothRationale = false), snapA)
        assertEquals(Step1PermissionOutcome.PERMANENTLY_DENIED, stA.step1Outcome)
        assertEquals(Step1CtaAction.OPEN_APP_SETTINGS, OnboardingStateMachine.present(stA, snapA).step1CtaAction)
        // User enables Nearby devices in App Settings and presses Back (ON_RESUME snapshot update)
        snapA = snapA.copy(bluetoothPermissionsGranted = true, postNotificationsGranted = true)
        stA = OnboardingStateMachine.reduce(stA, OnboardingEvent.SnapshotUpdated(snapA), snapA)
        assertEquals(Step1PermissionOutcome.GRANTED, stA.step1Outcome)
        assertEquals(OnboardingStep.NOTIFICATION_ACCESS, stA.pendingAutoAdvanceTarget)
        stA = OnboardingStateMachine.reduce(stA, OnboardingEvent.AdvanceAfterReward, snapA)
        assertEquals(OnboardingStep.NOTIFICATION_ACCESS, stA.currentStep)
        // Toggle restricted-settings help sheet + grant Notification Access on return
        stA = OnboardingStateMachine.reduce(stA, OnboardingEvent.ToggleRestrictedHelp, snapA)
        assertTrue(stA.step2RestrictedHelpExpanded)
        snapA = snapA.copy(notificationAccessGranted = true)
        stA = OnboardingStateMachine.reduce(stA, OnboardingEvent.SnapshotUpdated(snapA), snapA)
        assertTrue(stA.step2JustGranted)
        assertFalse(stA.step2RestrictedHelpExpanded)
        assertEquals(OnboardingStep.READY_TO_LINK, stA.pendingAutoAdvanceTarget)
        stA = OnboardingStateMachine.reduce(stA, OnboardingEvent.AdvanceAfterReward, snapA)
        assertEquals(OnboardingStep.READY_TO_LINK, stA.currentStep)
        // Bluetooth is still OFF -> truthful Turn on Bluetooth alert
        assertEquals(Step3ReadinessKind.BLUETOOTH_OFF, OnboardingStateMachine.present(stA, snapA).step3Kind)
        // Turn BT ON -> Mac links -> autoCompleteOnLinkPending triggers!
        snapA = snapA.copy(bluetoothOn = true, isConnected = true, bleConnected = true, wifiConnected = true, peerName = "Gaurav's MacBook Air")
        stA = OnboardingStateMachine.reduce(stA, OnboardingEvent.SnapshotUpdated(snapA), snapA)
        assertTrue(stA.autoCompleteOnLinkPending)
        assertEquals("Linked to Gaurav's MacBook Air", OnboardingStateMachine.present(stA, snapA).headline)
        stA = OnboardingStateMachine.reduce(stA, OnboardingEvent.CompleteOnboarding, snapA)
        assertTrue(stA.completed)

        // Flow B: Replay mode never auto-teleports or auto-completes on already-granted/connected device
        val snapReplay = OnboardingSnapshot(
            onboardingCompleted = true,
            hasPairedBefore = true,
            bluetoothPermissionsGranted = true,
            postNotificationsGranted = true,
            notificationAccessGranted = true,
            bluetoothOn = true,
            wifiOn = true,
            isConnected = true,
            bleConnected = true,
            wifiConnected = true,
            forceShow = true
        )
        var stR = OnboardingStateMachine.createSession(snapReplay)
        assertEquals(OnboardingStep.NEARBY_AND_ALERTS, stR.currentStep)
        assertNull(stR.pendingAutoAdvanceTarget)
        stR = OnboardingStateMachine.reduce(stR, OnboardingEvent.ContinueStep, snapReplay)
        assertEquals(OnboardingStep.NOTIFICATION_ACCESS, stR.currentStep)
        stR = OnboardingStateMachine.reduce(stR, OnboardingEvent.GoBackStep, snapReplay)
        assertEquals(OnboardingStep.NEARBY_AND_ALERTS, stR.currentStep)
        stR = OnboardingStateMachine.reduce(stR, OnboardingEvent.SkipStep, snapReplay)
        assertEquals(OnboardingStep.NOTIFICATION_ACCESS, stR.currentStep)
        stR = OnboardingStateMachine.reduce(stR, OnboardingEvent.SkipStep, snapReplay)
        assertEquals(OnboardingStep.READY_TO_LINK, stR.currentStep)
        assertFalse("Replay mode must NOT auto-dismiss on Step 3", stR.autoCompleteOnLinkPending)

        // [S2-11] Back from Step 2 -> Step 1 on a fresh/partial install must NOT lie "All set — moving to next step"
        val snapBack = OnboardingSnapshot(bluetoothPermissionsGranted = true, notificationAccessGranted = false)
        var stBack = OnboardingStateMachine.createSession(snapBack)
        assertEquals(OnboardingStep.NOTIFICATION_ACCESS, stBack.currentStep)
        stBack = OnboardingStateMachine.reduce(stBack, OnboardingEvent.GoBackStep, snapBack)
        assertEquals(OnboardingStep.NEARBY_AND_ALERTS, stBack.currentStep)
        assertNull(stBack.pendingAutoAdvanceTarget)
        val backPresentation = OnboardingStateMachine.present(stBack, snapBack)
        assertEquals("Nearby devices allowed", backPresentation.step1GuidanceText)
        assertFalse(backPresentation.step1GuidanceText.orEmpty().contains("moving to next step", ignoreCase = true))

        // [S2-13] Step 3 while Instant Hotspot is ACTIVE/STARTING (STA wifiOn=false, wifiConnected=true)
        // MUST suppress "Turn on Wi-Fi" pill so tapping cannot tear down active Hotspot!
        val snapHotspot = OnboardingSnapshot(
            bluetoothPermissionsGranted = true,
            notificationAccessGranted = true,
            bluetoothOn = true,
            wifiOn = false,
            isConnected = true,
            bleConnected = true,
            wifiConnected = true,
            hotspotStatus = HotspotStatus.ACTIVE,
            peerName = "MacBook Air"
        )
        val stHotspot = OnboardingStateMachine.createSession(snapHotspot)
        val hsPresentation = OnboardingStateMachine.present(stHotspot, snapHotspot)
        assertEquals(Step3ReadinessKind.LINKED, hsPresentation.step3Kind)
        assertTrue(hsPresentation.step3HotspotActive)
        assertFalse("[S2-13] Must NOT show Turn on Wi-Fi pill during active Hotspot", hsPresentation.step3ShowWifiFix)
        assertFalse("[S2-13] Must NOT show Wi-Fi off while linked during active Hotspot", hsPresentation.step3WifiOffWhileLinked)

        assertEquals(2_560, evaluatedSnapshots)
        println("[CUJ-ANDROID] Onboarding Cartesian Matrix: $evaluatedSnapshots snapshots + full state-machine flows verified — 0 failures.")
    }

    // MARK: - 3. 6,000 Deterministic Seeded Stateful Multi-Step CUJ Journeys (~100,000+ Transitions)

    @Test
    fun deterministic6000StatefulCujJourneys_androidEndToEndInvariants() {
        val rng = SeededRng(0x54D201DC04714017L)
        val journeyCount = 6_000
        var totalTransitions = 0
        var totalNotificationOps = 0
        var totalOtpChecks = 0
        var totalEchoesBlocked = 0
        var totalBleRoundTrips = 0

        val mirrorableApps = listOf(
            Triple("com.whatsapp", "WhatsApp", true),
            Triple("com.google.android.apps.messaging", "Messages", true),
            Triple("org.telegram.messenger", "Telegram", true),
            Triple("com.slack", "Slack", true),
            Triple("com.google.android.gm", "Gmail", false),
            Triple("com.chase.sig.android", "Chase", false),
            Triple("in.org.npci.upiapp", "HDFC Bank", false)
        )

        val realOtpSamples = listOf(
            "Your HDFC Bank OTP is 842916 for INR 1,299.00. Do not share." to "842916",
            "G-849201 is your Google verification code." to "849201",
            "Use 552 198 as your one-time password for login" to "552198",
            "Your Chase security code is 482-910" to "482910",
            "123456 is your WhatsApp code" to "123456",
            "Order confirmation #482910: Your delivery OTP is 918273" to "918273"
        )

        val falsePositiveSamples = listOf(
            "Delivery to PIN code 560001 confirmed",
            "ZIP code 94043 - verify your address",
            "Promo code: 2026 for sign-in bonus",
            "Error code 4040 during login",
            "Order confirmation #482910 shipped",
            "GitHub PR #1234 merged — verify build",
            "Rs 1,299 debited from card **4321. Login to verify.",
            "A/C ending 8821 - login detected",
            "Paid INR 4500.00 verification receipt on Jan 2025"
        )

        val mtus = listOf(23, 64, 185, 247, 512)

        for (journeyIdx in 0 until journeyCount) {
            var nowMs = 1_750_000_000_000L + journeyIdx * 1_000_000L
            var btOn = rng.nextBoolean()
            var wifiOn = rng.nextBoolean()
            var btPerm = rng.nextInt(5) != 0
            var locPerm = rng.nextBoolean()
            var notifAccess = rng.nextBoolean()
            var bleConn = btOn && btPerm && rng.nextBoolean()
            var wifiConn = wifiOn && rng.nextBoolean()
            var hotspotStatus = HotspotStatus.OFF
            var phoneBatt = 20 + rng.nextInt(80)
            var peerBatt: Int? = if (bleConn || wifiConn) 15 + rng.nextInt(85) else null
            var peerChg = rng.nextBoolean()

            val dedupe = DedupeCache(ttlMs = 5_000L, maxEntries = 64, clockMs = { nowMs })
            val chunker = PacketChunker(reassemblyTimeoutMs = 5_000L, maxInFlight = 64, clockMs = { nowMs })

            var mirrored = emptyList<PhoneNotification>()
            val dismissedIds = HashSet<String>()
            var notifSeq = 0

            val steps = 12 + rng.nextInt(13) // 12..24 steps per journey

            for (step in 0 until steps) {
                nowMs += (1_000L + rng.nextInt(3_000))
                totalTransitions++

                when (rng.nextInt(10)) {
                    0 -> {
                        // Toggle Bluetooth OFF/ON mid-session
                        btOn = !btOn
                        if (!btOn) {
                            bleConn = false
                        } else if (btPerm && rng.nextBoolean()) {
                            bleConn = true
                            if (peerBatt == null) peerBatt = 40 + rng.nextInt(60)
                        }
                    }
                    1 -> {
                        // Toggle Wi-Fi OFF/ON mid-session
                        wifiOn = !wifiOn
                        if (!wifiOn && hotspotStatus != HotspotStatus.ACTIVE) {
                            wifiConn = false
                        } else if (wifiOn && rng.nextBoolean()) {
                            wifiConn = true
                            if (peerBatt == null) peerBatt = 40 + rng.nextInt(60)
                        }
                    }
                    2 -> {
                        // Hotspot lifecycle transitions (including SoftAP turning STA Wi-Fi OFF!)
                        hotspotStatus = when (hotspotStatus) {
                            HotspotStatus.OFF -> if (bleConn || wifiConn) HotspotStatus.STARTING else HotspotStatus.OFF
                            HotspotStatus.STARTING -> {
                                if (rng.nextInt(5) == 0) HotspotStatus.ERROR else {
                                    wifiOn = false // Real Android SoftAP behavior!
                                    wifiConn = true
                                    HotspotStatus.ACTIVE
                                }
                            }
                            HotspotStatus.ACTIVE -> HotspotStatus.STOPPING
                            HotspotStatus.STOPPING -> {
                                wifiOn = true
                                HotspotStatus.OFF
                            }
                            HotspotStatus.ERROR -> HotspotStatus.OFF
                        }
                    }
                    3 -> {
                        // Mac disconnect clears stale peer battery & telemetry; reconnect restores fresh MacBook telemetry
                        if (bleConn || wifiConn) {
                            bleConn = false
                            wifiConn = false
                            peerBatt = null
                            peerChg = false
                            hotspotStatus = HotspotStatus.OFF
                        } else if (btOn && btPerm) {
                            bleConn = true
                            wifiConn = wifiOn && rng.nextBoolean()
                            peerBatt = 10 + rng.nextInt(90)
                            peerChg = rng.nextBoolean()
                        }
                        phoneBatt = 10 + rng.nextInt(90)
                    }
                    4 -> {
                        // Notification mirroring post / duplicate-key update / stale-timestamp rejection
                        val (pkg, app, isMsg) = rng.pick(mirrorableApps)
                        val reuse = mirrored.isNotEmpty() && rng.nextInt(3) == 0
                        val id: String
                        val ts: Long
                        if (reuse) {
                            val existing = rng.pick(mirrored)
                            id = existing.id
                            ts = if (rng.nextBoolean()) existing.timestampMs + 500L else (existing.timestampMs - 500L).coerceAtLeast(0L)
                        } else {
                            notifSeq++
                            id = "0|$pkg|$notifSeq|tag|10240"
                            ts = nowMs + notifSeq
                        }
                        val isOtp = !isMsg && rng.nextBoolean()
                        val code = if (isOtp) String.format("%06d", rng.nextInt(1_000_000)) else null
                        val raw = PhoneNotification(
                            id = id,
                            packageName = pkg,
                            appName = app,
                            title = if (isOtp) app else "Sender $step",
                            text = if (isOtp) "Your \u202EOTP is $code" else "Hi from $app #$step\u202E",
                            category = if (isMsg) "msg" else null,
                            timestampMs = ts,
                            isMessage = isMsg,
                            isOtp = isOtp,
                            otpCode = code
                        )
                        val encoded = PhoneNotificationCodec.encodePosted(raw)
                        assertNotNull(encoded)
                        assertTrue(encoded!!.size <= PhoneNotificationCodec.BLE_SAFE_PAYLOAD_MAX_BYTES)
                        val decoded = PhoneNotificationCodec.decodePosted(encoded)
                        assertNotNull(decoded)
                        assertFalse(containsUnsafeBidiOrControl(decoded!!.text))

                        val prior = mirrored.firstOrNull { it.id == decoded.id }
                        val res = PhoneNotificationProcessor.upsert(decoded, mirrored, maxCount = 200)
                        if (prior != null && decoded.timestampMs < prior.timestampMs) {
                            assertEquals(PhoneNotificationProcessor.UpsertOutcome.Duplicate, res.outcome)
                        } else {
                            mirrored = res.items
                            dismissedIds.remove(decoded.id)
                        }
                        totalNotificationOps++
                    }
                    5 -> {
                        // Own-package, ongoing, media, progress & group-summary spam filter check
                        assertFalse(
                            PhoneNotificationProcessor.shouldMirror(
                                packageName = "dev.continuitybridge.debug",
                                title = "Continuity",
                                text = "Linked to Mac"
                            )
                        )
                        assertFalse(
                            PhoneNotificationProcessor.shouldMirror(
                                packageName = "com.whatsapp",
                                flags = PhoneNotificationProcessor.FLAG_GROUP_SUMMARY,
                                category = "msg",
                                title = "WhatsApp",
                                text = "3 new messages"
                            )
                        )
                        assertFalse(
                            PhoneNotificationProcessor.shouldMirror(
                                packageName = "com.spotify.music",
                                title = "Track",
                                text = "Artist",
                                hasMediaSession = true
                            )
                        )
                        assertFalse(
                            PhoneNotificationProcessor.shouldMirror(
                                packageName = "com.android.providers.downloads",
                                title = "Downloading",
                                text = "50%",
                                hasProgress = true
                            )
                        )
                        totalNotificationOps++
                    }
                    6 -> {
                        // 2-way dismiss + snapshot reconciliation & filter verification
                        if (mirrored.isNotEmpty()) {
                            val victim = rng.pick(mirrored)
                            val keyBytes = PhoneNotificationCodec.encodeKey(victim.id)
                            assertEquals(victim.id, PhoneNotificationCodec.decodeKey(keyBytes))
                            mirrored = mirrored.filterNot { it.id == victim.id }
                            dismissedIds.add(victim.id)
                        }
                        val snapBytes = PhoneNotificationCodec.encodeSnapshot(
                            mirrored,
                            maxBytes = PhoneNotificationCodec.BLE_SAFE_SNAPSHOT_MAX_BYTES,
                            maxItems = 50
                        )
                        assertTrue(snapBytes.size <= PhoneNotificationCodec.BLE_SAFE_SNAPSHOT_MAX_BYTES)
                        val decodedSnap = PhoneNotificationCodec.decodeSnapshot(snapBytes)
                        mirrored = PhoneNotificationProcessor.reconcileSnapshot(decodedSnap, excludedIds = dismissedIds, maxCount = 200)
                        for (dead in dismissedIds) {
                            assertFalse("Dismissed notification $dead must not resurrect", mirrored.any { it.id == dead })
                        }
                        val filter = rng.pick(NotificationFilter.entries)
                        val filtered = PhoneNotificationProcessor.filter(mirrored, filter)
                        if (filter == NotificationFilter.MESSAGES) assertTrue(filtered.all { it.isMessage })
                        if (filter == NotificationFilter.OTP) assertTrue(filtered.all { it.isOtp })
                        totalNotificationOps++
                    }
                    7 -> {
                        // OTP real extraction + false-positive immunity
                        if (rng.nextBoolean()) {
                            val (sms, expected) = rng.pick(realOtpSamples)
                            assertEquals(expected, OtpExtractor.extract(sms))
                        } else {
                            val fp = rng.pick(falsePositiveSamples)
                            assertNull("False positive OTP extracted from: '$fp'", OtpExtractor.extract(fp))
                        }
                        totalOtpChecks++
                    }
                    8 -> {
                        // Clipboard echo-loop suppression + atomic recordIfAbsent + bounded DedupeCache
                        val clip = "Clip-$journeyIdx-${rng.nextInt(4)}"
                        val hashHex = CryptoBox.toHex(CryptoBox.sha256(clip))
                        assertTrue(dedupe.shouldIgnore(hashHex, "android-local", "android-local"))
                        if (dedupe.recordIfAbsent(hashHex)) {
                            assertFalse(dedupe.recordIfAbsent(hashHex))
                            assertTrue(dedupe.shouldIgnore(hashHex, "mac-peer", "android-local"))
                            totalEchoesBlocked++
                        }
                        assertTrue(dedupe.size() <= 64)
                    }
                    else -> {
                        // Multi-chunk BLE framing across MTU 23..512 + out-of-order reassembly + permission flips
                        val mtu = rng.pick(mtus)
                        val len = 1 + rng.nextInt(minOf(400, chunker.maxPayloadSize(mtu)))
                        val bytes = ByteArray(len) { i -> ((journeyIdx + step + i) and 0xFF).toByte() }
                        val msgId = (journeyIdx * 31 + step) and 0xFFFF
                        val frames = chunker.chunk(ProtocolConstants.MsgType.CMD_NOTIFICATION_POSTED, bytes, mtu, msgId)
                        val ordered = if (rng.nextBoolean()) frames.reversed() else frames
                        var out: ReassembledMessage? = null
                        for ((idx, f) in ordered.withIndex()) {
                            chunker.onFrameReceived(f)?.let { out = it }
                            if (idx == 0 && frames.size > 1) {
                                // Inject corrupt conflicting chunk mid-reassembly (after first valid frame) — must not clobber active buffer!
                                val corrupt = f.copyOf()
                                corrupt[5] = minOf(255, frames.size + 1).toByte()
                                assertNull(chunker.onFrameReceived(corrupt))
                            }
                        }
                        assertNotNull(out)
                        assertArrayEquals(bytes, out!!.payload)
                        assertTrue(chunker.inFlightCount() <= 64)
                        totalBleRoundTrips++

                        if (rng.nextInt(4) == 0) {
                            btPerm = !btPerm
                            if (!btPerm) bleConn = false
                        }
                        if (rng.nextInt(4) == 0) notifAccess = !notifAccess
                    }
                }

                // Post-step invariants enforced on EVERY transition
                val transport = when {
                    wifiConn && bleConn -> LinkTransport.WIFI_AND_BLE
                    wifiConn -> LinkTransport.WIFI
                    bleConn -> LinkTransport.BLE
                    else -> LinkTransport.NONE
                }
                val ui = BridgeUiState(
                    linkState = if (transport != LinkTransport.NONE) BleLinkState.CONNECTED else BleLinkState.IDLE,
                    transport = transport,
                    peerName = if (transport != LinkTransport.NONE) "MacBook Air" else null,
                    batteryPct = phoneBatt,
                    peerBatteryPct = peerBatt,
                    peerIsCharging = peerChg,
                    hotspotStatus = hotspotStatus,
                    hotspotSsid = if (hotspotStatus == HotspotStatus.ACTIVE) "Galaxy Hotspot" else null,
                    notificationListenerEnabled = notifAccess,
                    bluetoothOn = btOn,
                    wifiOn = wifiOn,
                    bluetoothPermissionGranted = btPerm,
                    locationPermissionGranted = locPerm
                )

                val readiness = ui.readiness
                val input = ConnectionReadinessInput(
                    platform = ReadinessPlatform.ANDROID,
                    bluetoothOn = btOn,
                    wifiOn = wifiOn,
                    bluetoothPermissionGranted = btPerm,
                    locationPermissionGranted = locPerm,
                    notificationAccessGranted = notifAccess,
                    isConnected = ui.isConnected,
                    bleConnected = ui.bleConnected,
                    wifiConnected = ui.wifiConnected,
                    hotspotState = ReadinessHotspotState.fromHotspotStatus(hotspotStatus),
                    peerName = ui.peerName,
                    hotspotSsid = ui.hotspotSsid
                )
                assertReadinessInvariants(input, readiness, "android-journey#$journeyIdx-step#$step")

                // Ongoing notification & MacBook battery isolation invariants
                if (!ui.isConnected) {
                    assertEquals(readiness.subtitle, ui.macBatteryLabel)
                } else if (peerBatt != null) {
                    assertTrue(ui.macBatteryLabel.startsWith("$peerBatt%"))
                }

                // Notification list strictly bounded, deduplicated, sorted newest-first
                assertTrue(mirrored.size <= 200)
                val seen = HashSet<String>(mirrored.size)
                for (i in mirrored.indices) {
                    assertTrue("Duplicate notification ID", seen.add(mirrored[i].id))
                    assertFalse(PhoneNotificationProcessor.isBlockedPackage(mirrored[i].packageName))
                    if (i > 0) {
                        val prev = mirrored[i - 1]
                        val cur = mirrored[i]
                        assertTrue(prev.timestampMs > cur.timestampMs || (prev.timestampMs == cur.timestampMs && prev.id < cur.id))
                    }
                }
            }
        }

        assertEquals(6_000, journeyCount)
        assertTrue(totalTransitions >= 72_000)
        assertTrue(totalNotificationOps > 10_000)
        assertTrue(totalOtpChecks > 1_000)
        assertTrue(totalEchoesBlocked > 1_000)
        assertTrue(totalBleRoundTrips > 1_000)
        println("[CUJ-ANDROID] $journeyCount deterministic stateful CUJ journeys ($totalTransitions transitions) verified: notifOps=$totalNotificationOps, otpChecks=$totalOtpChecks, echoBlocked=$totalEchoesBlocked, bleRoundTrips=$totalBleRoundTrips — 0 failures.")
    }

    // MARK: - 4. Adversarial OTP, Unicode BLE MTU-23 Snapshot, Chunker, TLV & Crypto Regressions

    @Test
    fun adversarialOtpFalsePositivesUnicodeBleSnapshotsAndProtocolSymmetry() {
        // Exhaustive [S3-08] OTP false-positive regressions
        val mustBeNull = listOf(
            "Delivery to PIN code 560001 confirmed",
            "Your pincode 110001 is serviceable — verify delivery",
            "ZIP code 94043 - verify your address",
            "Postal code 90210 confirmation",
            "Promo code: 2026 for sign-in bonus",
            "Use coupon code 5500 at login",
            "Error code 4040 during login",
            "HTTP status code 5030 on authentication",
            "Order confirmation #482910 shipped",
            "Booking confirmation 739102 for flight",
            "GitHub PR #1234 merged — verify build",
            "Issue #9876 security verification closed",
            "Rs 1,299 debited from card **4321. Login to verify.",
            "Spent $2500.00 on card XX8899. Verify transaction.",
            "A/C ending 8821 - login detected",
            "Account ending in 4912 security alert",
            "Call support at 1800-4455 to verify",
            "Copyright 2025 verification portal"
        )
        for (sample in mustBeNull) {
            assertNull("MUST NOT extract false-positive OTP from: '$sample'", OtpExtractor.extract(sample))
        }

        val mustExtract = listOf(
            "Your HDFC Bank OTP is 842916 for INR 1,299.00." to "842916",
            "G-849201 is your Google verification code." to "849201",
            "Use 552 198 as your one-time password" to "552198",
            "Your Chase login code is 482-910" to "482910",
            "Your Apple ID security code: 904112" to "904112",
            "Rs 1,299.00 paid on card XX4321. Your verification code is 774219" to "774219",
            "Order confirmation #482910: Your delivery OTP is 918273" to "918273",
            "PIN: 4920 is your sign-in code" to "4920",
            "Your 2FA code is 00918281" to "00918281"
        )
        for ((sample, expected) in mustExtract) {
            assertEquals("Failed to extract OTP from '$sample'", expected, OtpExtractor.extract(sample))
        }

        // [CUJ-01]/[S3-14] Heavy multi-byte Unicode/Emoji/Hindi/Arabic item #0 in BLE snapshot MUST NOT yield empty []
        val hugeNotif = PhoneNotification(
            id = "0|com.whatsapp|999|huge|" + "k".repeat(180),
            packageName = "com.whatsapp",
            appName = "WhatsApp " + "💬".repeat(25),
            title = "\u202E842916\u202C\u2066OTP\u2069\uFEFF" + "🔐".repeat(60),
            text = "🚀🔥नमस्तेمرحبا".repeat(40),
            subText = "भविष्य".repeat(30),
            category = "msg",
            timestampMs = 9_000_000L,
            isMessage = true,
            isOtp = true,
            otpCode = "842916"
        )
        val smallMsg1 = PhoneNotification(
            id = "0|com.whatsapp|1000|msg|10240",
            packageName = "com.whatsapp",
            appName = "WhatsApp",
            title = "Priya",
            text = "Are we meeting at 6?",
            category = "msg",
            timestampMs = 8_999_000L,
            isMessage = true
        )
        val smallMsg2 = PhoneNotification(
            id = "0|com.google.android.apps.messaging|1001|sms|10240",
            packageName = "com.google.android.apps.messaging",
            appName = "Messages",
            title = "HDFC Bank",
            text = "OTP is 491028",
            category = "msg",
            timestampMs = 8_998_000L,
            isMessage = true,
            isOtp = true,
            otpCode = "491028"
        )

        val singleBytes = PhoneNotificationCodec.encodePosted(hugeNotif)
        assertNotNull(singleBytes)
        assertTrue(singleBytes!!.size <= PhoneNotificationCodec.BLE_SAFE_PAYLOAD_MAX_BYTES)
        assertTrue(singleBytes.size <= 3_570)

        val chunker = PacketChunker()
        val frames = chunker.chunk(ProtocolConstants.MsgType.CMD_NOTIFICATION_POSTED, singleBytes, negotiatedMtu = 23, msgId = 77)
        var reassembled: ReassembledMessage? = null
        for (f in frames.reversed()) {
            chunker.onFrameReceived(f)?.let { reassembled = it }
        }
        val decodedSingle = PhoneNotificationCodec.decodePosted(reassembled!!.payload)!!
        assertFalse(containsUnsafeBidiOrControl(decodedSingle.title))
        assertFalse(containsUnsafeBidiOrControl(decodedSingle.text))
        assertEquals("842 916", decodedSingle.formattedOtpCode)

        val snapBytes = PhoneNotificationCodec.encodeSnapshot(
            listOf(hugeNotif, smallMsg1, smallMsg2),
            maxBytes = PhoneNotificationCodec.BLE_SAFE_SNAPSHOT_MAX_BYTES,
            maxItems = 50
        )
        assertTrue(snapBytes.size <= PhoneNotificationCodec.BLE_SAFE_SNAPSHOT_MAX_BYTES)
        val decodedSnap = PhoneNotificationCodec.decodeSnapshot(snapBytes)
        assertTrue("[CUJ-01]/[S3-14] BLE snapshot must NEVER return empty [] when valid items exist", decodedSnap.isNotEmpty())
        assertTrue("BLE snapshot should preserve valid items", decodedSnap.size >= 2)

        // Protocol opcode & TLV tag symmetry with Swift
        assertEquals(0x40.toByte(), ProtocolConstants.MsgType.CMD_NOTIFICATION_POSTED)
        assertEquals(0x41.toByte(), ProtocolConstants.MsgType.CMD_NOTIFICATION_REMOVED)
        assertEquals(0x42.toByte(), ProtocolConstants.MsgType.CMD_NOTIFICATION_DISMISS)
        assertEquals(0x43.toByte(), ProtocolConstants.MsgType.CMD_NOTIFICATION_SNAPSHOT)
        val tlv = TlvCodec.encoder()
            .putBoolean(ProtocolConstants.TlvTag.NOTIFICATION_ACCESS_OK, true)
            .putBoolean(ProtocolConstants.TlvTag.NOTIFICATION_SYNC_ENABLED, true)
            .putBoolean(ProtocolConstants.TlvTag.PEER_WIFI_ON, true)
            .putBoolean(ProtocolConstants.TlvTag.PEER_BLUETOOTH_ON, false)
            .putString(ProtocolConstants.TlvTag.NOTIFICATION_ID, "0|com.whatsapp|1|a|100")
            .build()
        val parsedTlv = TlvCodec.decode(tlv)
        assertEquals(true, parsedTlv.getBoolean(ProtocolConstants.TlvTag.NOTIFICATION_ACCESS_OK))
        assertEquals(false, parsedTlv.getBoolean(ProtocolConstants.TlvTag.PEER_BLUETOOTH_ON))
        assertEquals("0|com.whatsapp|1|a|100", parsedTlv.getString(ProtocolConstants.TlvTag.NOTIFICATION_ID))

        // [S4-01] Symmetric peerWifiOn=false TLV (0x2E) fast-teardown contract for CMD_PEER_STATUS / EVT_STATUS
        assertEquals(0x2E.toByte(), ProtocolConstants.TlvTag.PEER_WIFI_ON)
        assertEquals(0x2F.toByte(), ProtocolConstants.TlvTag.PEER_BLUETOOTH_ON)
        val macPeerWifiOffTlv = TlvCodec.encoder()
            .putString(ProtocolConstants.TlvTag.DEVICE_NAME, "MacBook Air")
            .putByte(ProtocolConstants.TlvTag.BATTERY_PCT, 50.toByte())
            .putBoolean(ProtocolConstants.TlvTag.IS_CHARGING, false)
            .putBoolean(ProtocolConstants.TlvTag.PEER_WIFI_ON, false)
            .putBoolean(ProtocolConstants.TlvTag.PEER_BLUETOOTH_ON, true)
            .build()
        val parsedMacStatus = TlvCodec.decode(macPeerWifiOffTlv)
        assertEquals(false, parsedMacStatus.getBoolean(ProtocolConstants.TlvTag.PEER_WIFI_ON))
        val bleOnlyAfterMacWifiOff = BridgeUiState(
            linkState = BleLinkState.CONNECTED,
            transport = LinkTransport.BLE,
            peerName = "MacBook Air",
            peerBatteryPct = 50,
            bluetoothOn = true,
            wifiOn = true,
            bluetoothPermissionGranted = true
        )
        assertEquals("LINKED · BLUETOOTH", bleOnlyAfterMacWifiOff.readiness.badge)
        assertEquals("50% battery", bleOnlyAfterMacWifiOff.macBatteryLabel)

        // MTU-23 exact cap (3,570B passes, 3,571B rejects cleanly) + AES-256-GCM 100 tamper checks
        assertEquals(3_570, chunker.maxPayloadSize(23))
        assertEquals(255, chunker.chunk(ProtocolConstants.MsgType.CLIPBOARD_TEXT, ByteArray(3_570), 23, 88).size)
        try {
            chunker.chunk(ProtocolConstants.MsgType.CLIPBOARD_TEXT, ByteArray(3_571), 23, 89)
            fail("3,571B at MTU-23 must throw IllegalArgumentException (>255 chunks)")
        } catch (_: IllegalArgumentException) {
            // Expected
        }

        val secret = CryptoBox.generateSecret()
        for (i in 0 until 100) {
            val plain = "Transfer payload #$i".toByteArray(StandardCharsets.UTF_8)
            val aad = "tok-$i".toByteArray(StandardCharsets.UTF_8)
            val cipher = CryptoBox.encryptAesGcm(secret, plain, aad)
            assertEquals("AES-256-GCM wire size must equal plaintext + 28B ([S3-18])", plain.size + 28, cipher.size)
            assertArrayEquals(plain, CryptoBox.decryptAesGcm(secret, cipher, aad))
            val tampered = cipher.copyOf().also { it[it.lastIndex] = (it.last().toInt() xor 0xFF).toByte() }
            try {
                CryptoBox.decryptAesGcm(secret, tampered, aad)
                fail("Tampered ciphertext must fail")
            } catch (_: Exception) {
                // Expected
            }
        }
    }

    // MARK: - 5. Full WCAG AA (>= 4.5:1) Contrast Audit Across Smoked Rose Dark & Blush Porcelain Light

    @Test
    fun wcagAaContrastAuditAcrossDarkAndLightGlassPalettes() {
        val darkSurfaces = listOf(
            "dark.plate" to SmokedRoseDarkPalette.plate,
            "dark.plateElevated" to SmokedRoseDarkPalette.plateElevated,
            "dark.canvasStandby" to SmokedRoseDarkPalette.canvasStandby,
            "dark.canvasLinked" to SmokedRoseDarkPalette.canvasLinked
        )
        val darkForegrounds = listOf(
            "dark.inkPrimary" to SmokedRoseDarkPalette.inkPrimary,
            "dark.inkSecondary" to SmokedRoseDarkPalette.inkSecondary,
            "dark.roseAccent" to SmokedRoseDarkPalette.roseAccent,
            "dark.signalMint" to SmokedRoseDarkPalette.signalMint,
            "dark.safetyOrange" to SmokedRoseDarkPalette.safetyOrange
        )
        for ((bgName, bg) in darkSurfaces) {
            for ((fgName, fg) in darkForegrounds) {
                val ratio = contrastRatio(fg, bg)
                assertTrue(
                    "WCAG AA contrast failure: $fgName on $bgName = ${"%.2f".format(ratio)}:1 (< 4.5:1)",
                    ratio >= 4.5
                )
            }
        }

        val lightSurfaces = listOf(
            "light.white" to Color.White,
            "light.canvasStandby" to BlushGlassLightPalette.canvasStandby,
            "light.canvasLinked" to BlushGlassLightPalette.canvasLinked,
            "light.plateElevated" to BlushGlassLightPalette.plateElevated
        )
        val lightForegrounds = listOf(
            "light.inkPrimary" to BlushGlassLightPalette.inkPrimary,
            "light.inkSecondary" to BlushGlassLightPalette.inkSecondary,
            "light.roseAccent" to BlushGlassLightPalette.roseAccent,
            "light.signalMint" to BlushGlassLightPalette.signalMint,
            "light.safetyOrange" to BlushGlassLightPalette.safetyOrange,
            "light.signalRed" to BlushGlassLightPalette.signalRed
        )
        for ((bgName, bg) in lightSurfaces) {
            for ((fgName, fg) in lightForegrounds) {
                val ratio = contrastRatio(fg, bg)
                assertTrue(
                    "[S2-09] WCAG AA contrast failure: $fgName on $bgName = ${"%.2f".format(ratio)}:1 (< 4.5:1)",
                    ratio >= 4.5
                )
            }
        }
    }

    private fun contrastRatio(fg: Color, bg: Color): Double {
        val l1 = relativeLuminance(fg)
        val l2 = relativeLuminance(bg)
        return (maxOf(l1, l2) + 0.05) / (minOf(l1, l2) + 0.05)
    }

    private fun relativeLuminance(c: Color): Double {
        fun lin(v: Float): Double = if (v <= 0.03928f) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)
        return 0.2126 * lin(c.red) + 0.7152 * lin(c.green) + 0.0722 * lin(c.blue)
    }
}
