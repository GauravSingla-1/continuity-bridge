package dev.continuitybridge.core

/**
 * Pure, 100% JVM unit-testable mobile onboarding state machine for Continuity.
 *
 * Zero Android framework imports so exhaustive CUJ matrices run in milliseconds on pure JVM.
 * Directly delegates Step 3 radio & permission evaluation to [ConnectionReadinessValidator]
 * so Home and Onboarding share a single truthful source of truth.
 *
 * Hard invariants enforced across every state:
 * - Zero technical jargon ("Shizuku", "ADB", "BLE", "GATT", "UID", "2000", "daemon") and zero emoji.
 * - Smart auto-skip for existing paired / completed users.
 * - Permanent denial recovery so buttons never appear dead.
 * - Truthful Step 3 status: NEVER says "Waiting" or "Open Continuity on your Mac" while
 *   Bluetooth or Wi-Fi is OFF or Bluetooth permission is missing.
 * - Always-available escape paths ("Skip for now" on Steps 1-2, always-enabled "Start Using Continuity" on Step 3).
 */
object OnboardingConstants {
    const val PREFS_NAME = "continuity_onboarding_prefs"
    const val KEY_ONBOARDING_COMPLETED = "onboarding_completed"
    const val KEY_HAS_PAIRED_BEFORE = "has_paired_before"
    const val EXTRA_REPLAY_ONBOARDING = "replay_onboarding"

    const val PERM_BLUETOOTH_CONNECT = "android.permission.BLUETOOTH_CONNECT"
    const val PERM_BLUETOOTH_SCAN = "android.permission.BLUETOOTH_SCAN"
    const val PERM_BLUETOOTH_ADVERTISE = "android.permission.BLUETOOTH_ADVERTISE"
    const val PERM_POST_NOTIFICATIONS = "android.permission.POST_NOTIFICATIONS"
    const val PERM_ACCESS_FINE_LOCATION = "android.permission.ACCESS_FINE_LOCATION"

    const val AUTO_ADVANCE_DELAY_MS = 680L
    const val LINK_CELEBRATION_AUTO_COMPLETE_MS = 1_450L

    /** Technical terms strictly forbidden from ever appearing in user-facing onboarding copy. */
    val FORBIDDEN_JARGON_TOKENS: Set<String> = setOf(
        "shizuku",
        "adb",
        "ble",
        "gatt",
        "uid",
        "2000",
        "daemon",
        "shellbridge",
        "tlv",
        "nsd",
        "mdns",
        "socket"
    )
}

enum class OnboardingStep(val stepNumber: Int, val totalSteps: Int = 3) {
    NEARBY_AND_ALERTS(1),
    NOTIFICATION_ACCESS(2),
    READY_TO_LINK(3);

    val progressFraction: Float
        get() = stepNumber.toFloat() / totalSteps.toFloat()
}

enum class Step1PermissionOutcome {
    NOT_REQUESTED,
    DENIED_CAN_RETRY,
    PERMANENTLY_DENIED,
    GRANTED
}

enum class Step1CtaAction {
    REQUEST_PERMISSIONS,
    OPEN_APP_SETTINGS,
    CONTINUE
}

enum class Step3ReadinessKind {
    BLUETOOTH_PERMISSION_MISSING,
    RADIOS_OFF,
    BLUETOOTH_OFF,
    WIFI_OFF,
    READY_WAITING_FOR_MAC,
    LINKED
}

/**
 * External platform snapshot fed into the pure onboarding state machine.
 */
data class OnboardingSnapshot(
    val onboardingCompleted: Boolean = false,
    val hasPairedBefore: Boolean = false,
    val bluetoothPermissionsGranted: Boolean = false,
    val postNotificationsGranted: Boolean = false,
    val notificationAccessGranted: Boolean = false,
    val bluetoothOn: Boolean = true,
    val wifiOn: Boolean = true,
    val isConnected: Boolean = false,
    val bleConnected: Boolean = false,
    val wifiConnected: Boolean = false,
    val hotspotStatus: HotspotStatus = HotspotStatus.OFF,
    val peerName: String? = null,
    val sdkInt: Int = 35,
    val forceShow: Boolean = false
) {
    val postNotificationsRequired: Boolean
        get() = sdkInt >= 33

    val coreRuntimePermissionsGranted: Boolean
        get() = bluetoothPermissionsGranted && (!postNotificationsRequired || postNotificationsGranted)

    companion object {
        fun fromBridgeState(
            state: BridgeUiState,
            onboardingCompleted: Boolean,
            hasPairedBefore: Boolean,
            sdkInt: Int,
            forceShow: Boolean = false
        ): OnboardingSnapshot = OnboardingSnapshot(
            onboardingCompleted = onboardingCompleted,
            hasPairedBefore = hasPairedBefore || state.isConnected || !state.peerName.isNullOrBlank(),
            bluetoothPermissionsGranted = state.bluetoothPermissionGranted,
            postNotificationsGranted = state.postNotificationsPermissionGranted,
            notificationAccessGranted = state.notificationListenerEnabled,
            bluetoothOn = state.bluetoothOn,
            wifiOn = state.wifiOn,
            isConnected = state.isConnected,
            bleConnected = state.bleConnected,
            wifiConnected = state.wifiConnected,
            hotspotStatus = state.hotspotStatus,
            peerName = state.peerName,
            sdkInt = sdkInt,
            forceShow = forceShow
        )
    }
}

/**
 * Mutable session state for an active onboarding run, updated strictly via [OnboardingStateMachine.reduce].
 */
data class OnboardingSessionState(
    val currentStep: OnboardingStep,
    val isReplay: Boolean = false,
    val step1Outcome: Step1PermissionOutcome = Step1PermissionOutcome.NOT_REQUESTED,
    val permissionRequestAttempts: Int = 0,
    val step2Skipped: Boolean = false,
    val step2JustGranted: Boolean = false,
    val step2RestrictedHelpExpanded: Boolean = false,
    val pendingAutoAdvanceTarget: OnboardingStep? = null,
    val enteredStep3AlreadyConnected: Boolean = false,
    val autoCompleteOnLinkPending: Boolean = false,
    val completed: Boolean = false
)

sealed interface OnboardingEvent {
    data class PermissionsResult(
        val bluetoothGranted: Boolean,
        val postNotificationsGranted: Boolean,
        val shouldShowBluetoothRationale: Boolean
    ) : OnboardingEvent

    data class SnapshotUpdated(
        val snapshot: OnboardingSnapshot
    ) : OnboardingEvent

    data object AdvanceAfterReward : OnboardingEvent
    data object ContinueStep : OnboardingEvent
    data object SkipStep : OnboardingEvent
    data object GoBackStep : OnboardingEvent
    data object ToggleRestrictedHelp : OnboardingEvent
    data object CompleteOnboarding : OnboardingEvent
}

/**
 * Pure presentation model derived from [OnboardingSessionState] + [OnboardingSnapshot] + [ConnectionReadinessValidator].
 * Every user-facing string is produced here so UI and CUJ tests verify the exact same truth.
 */
data class OnboardingPresentation(
    val step: OnboardingStep,
    val stepIndicatorLabel: String,
    val progressFraction: Float,
    val canGoBack: Boolean,
    val canSkipCurrentStep: Boolean,
    val isReplay: Boolean,
    val headline: String,
    val subtitle: String,
    val primaryCtaLabel: String,
    val step1Outcome: Step1PermissionOutcome,
    val step1CtaAction: Step1CtaAction,
    val step1GuidanceText: String?,
    val step1RewardVisible: Boolean,
    val step2HelperText: String,
    val step2Granted: Boolean,
    val step2RewardVisible: Boolean,
    val step2RestrictedHelpExpanded: Boolean,
    val step3Kind: Step3ReadinessKind,
    val step3StatusBadge: String,
    val step3Readiness: ConnectionReadiness,
    val step3ShowAppSettingsFix: Boolean,
    val step3ShowBluetoothFix: Boolean,
    val step3ShowWifiFix: Boolean,
    val step3WifiOffWhileLinked: Boolean,
    val step3HotspotActive: Boolean = false,
    val step3StartAlwaysEnabled: Boolean = true,
    val pendingAutoAdvanceTarget: OnboardingStep?,
    val autoCompleteOnLinkPending: Boolean,
    val completed: Boolean
) {
    /** All currently visible strings for automated zero-jargon & zero-emoji invariant checks. */
    val visibleStrings: List<String>
        get() = listOfNotNull(
            stepIndicatorLabel,
            headline,
            subtitle,
            primaryCtaLabel,
            step1GuidanceText,
            if (step == OnboardingStep.NOTIFICATION_ACCESS) step2HelperText else null,
            if (step == OnboardingStep.READY_TO_LINK) step3StatusBadge else null
        )
}

object OnboardingStateMachine {

    /**
     * Exact single-batch runtime permission array requested on Step 1.
     * - Android 13+ (API 33+): BLUETOOTH_CONNECT, BLUETOOTH_SCAN, BLUETOOTH_ADVERTISE, POST_NOTIFICATIONS
     * - Android 12 (API 31-32): BLUETOOTH_CONNECT, BLUETOOTH_SCAN, BLUETOOTH_ADVERTISE
     * - Android <=11 (API <=30): ACCESS_FINE_LOCATION
     */
    fun requiredRuntimePermissions(sdkInt: Int): List<String> = when {
        sdkInt >= 33 -> listOf(
            OnboardingConstants.PERM_BLUETOOTH_CONNECT,
            OnboardingConstants.PERM_BLUETOOTH_SCAN,
            OnboardingConstants.PERM_BLUETOOTH_ADVERTISE,
            OnboardingConstants.PERM_POST_NOTIFICATIONS
        )
        sdkInt >= 31 -> listOf(
            OnboardingConstants.PERM_BLUETOOTH_CONNECT,
            OnboardingConstants.PERM_BLUETOOTH_SCAN,
            OnboardingConstants.PERM_BLUETOOTH_ADVERTISE
        )
        else -> listOf(OnboardingConstants.PERM_ACCESS_FINE_LOCATION)
    }

    /**
     * Core Bluetooth/Nearby permissions required to discover and link nearby Macs.
     */
    fun requiredBluetoothPermissions(sdkInt: Int): List<String> = if (sdkInt >= 31) {
        listOf(
            OnboardingConstants.PERM_BLUETOOTH_CONNECT,
            OnboardingConstants.PERM_BLUETOOTH_SCAN,
            OnboardingConstants.PERM_BLUETOOTH_ADVERTISE
        )
    } else {
        listOf(OnboardingConstants.PERM_ACCESS_FINE_LOCATION)
    }

    /**
     * Smart Auto-Skip gate:
     * - Always shows when [OnboardingSnapshot.forceShow] is true ("Replay Setup" / QA launch).
     * - Immediately returns `false` if onboarding was already completed before.
     * - Immediately returns `false` if core runtime permissions (`BLUETOOTH_*` + `POST_NOTIFICATIONS` on API 33+)
     *   are already granted AND the user has already paired or is already connected — existing users are NEVER annoyed.
     */
    fun shouldShowOnboarding(snapshot: OnboardingSnapshot): Boolean {
        if (snapshot.forceShow) return true
        if (snapshot.onboardingCompleted) return false
        if (snapshot.coreRuntimePermissionsGranted && (snapshot.hasPairedBefore || snapshot.isConnected)) {
            return false
        }
        return true
    }

    /**
     * Smart initial step selection:
     * - In Replay mode (`forceShow == true`), always starts at Step 1 so every step can be reviewed cleanly.
     * - On fresh/partial installs, auto-skips any step whose permissions are already granted.
     */
    fun initialStep(snapshot: OnboardingSnapshot): OnboardingStep {
        if (snapshot.forceShow) return OnboardingStep.NEARBY_AND_ALERTS
        return when {
            !snapshot.bluetoothPermissionsGranted -> OnboardingStep.NEARBY_AND_ALERTS
            !snapshot.notificationAccessGranted -> OnboardingStep.NOTIFICATION_ACCESS
            else -> OnboardingStep.READY_TO_LINK
        }
    }

    fun createSession(snapshot: OnboardingSnapshot): OnboardingSessionState {
        val startStep = initialStep(snapshot)
        val initialStep1Outcome = if (snapshot.bluetoothPermissionsGranted) {
            Step1PermissionOutcome.GRANTED
        } else {
            Step1PermissionOutcome.NOT_REQUESTED
        }
        return OnboardingSessionState(
            currentStep = startStep,
            isReplay = snapshot.forceShow,
            step1Outcome = initialStep1Outcome,
            enteredStep3AlreadyConnected = startStep == OnboardingStep.READY_TO_LINK && snapshot.isConnected
        )
    }

    fun reduce(
        state: OnboardingSessionState,
        event: OnboardingEvent,
        snapshot: OnboardingSnapshot
    ): OnboardingSessionState {
        if (state.completed) return state

        return when (event) {
            is OnboardingEvent.PermissionsResult -> handlePermissionsResult(state, event, snapshot)
            is OnboardingEvent.SnapshotUpdated -> handleSnapshotUpdated(state, event.snapshot)
            OnboardingEvent.AdvanceAfterReward -> handleAdvanceAfterReward(state, snapshot)
            OnboardingEvent.ContinueStep -> handleContinueStep(state, snapshot)
            OnboardingEvent.SkipStep -> handleSkipStep(state, snapshot)
            OnboardingEvent.GoBackStep -> handleGoBackStep(state)
            OnboardingEvent.ToggleRestrictedHelp -> state.copy(
                step2RestrictedHelpExpanded = !state.step2RestrictedHelpExpanded
            )
            OnboardingEvent.CompleteOnboarding -> state.copy(
                completed = true,
                pendingAutoAdvanceTarget = null,
                autoCompleteOnLinkPending = false
            )
        }
    }

    private fun handlePermissionsResult(
        state: OnboardingSessionState,
        event: OnboardingEvent.PermissionsResult,
        snapshot: OnboardingSnapshot
    ): OnboardingSessionState {
        if (event.bluetoothGranted) {
            val nextTarget = if (state.isReplay) {
                null
            } else {
                nextStepAfterStep1(snapshot.notificationAccessGranted)
            }
            return state.copy(
                step1Outcome = Step1PermissionOutcome.GRANTED,
                pendingAutoAdvanceTarget = nextTarget
            )
        }

        val attempts = state.permissionRequestAttempts + 1
        val outcome = if (!event.shouldShowBluetoothRationale) {
            Step1PermissionOutcome.PERMANENTLY_DENIED
        } else {
            Step1PermissionOutcome.DENIED_CAN_RETRY
        }
        return state.copy(
            step1Outcome = outcome,
            permissionRequestAttempts = attempts,
            pendingAutoAdvanceTarget = null
        )
    }

    private fun handleSnapshotUpdated(
        state: OnboardingSessionState,
        snapshot: OnboardingSnapshot
    ): OnboardingSessionState {
        var next = state

        // Step 1 live resume detection (e.g., user enabled Nearby devices inside App Settings and pressed Back)
        if (next.currentStep == OnboardingStep.NEARBY_AND_ALERTS) {
            if (snapshot.bluetoothPermissionsGranted && next.step1Outcome != Step1PermissionOutcome.GRANTED) {
                val target = if (next.isReplay) null else nextStepAfterStep1(snapshot.notificationAccessGranted)
                next = next.copy(
                    step1Outcome = Step1PermissionOutcome.GRANTED,
                    pendingAutoAdvanceTarget = target
                )
            } else if (!snapshot.bluetoothPermissionsGranted && next.step1Outcome == Step1PermissionOutcome.GRANTED) {
                next = next.copy(
                    step1Outcome = Step1PermissionOutcome.NOT_REQUESTED,
                    pendingAutoAdvanceTarget = null
                )
            }
        }

        // Step 2 live resume detection (user toggled Continuity on in Notification Access and pressed Back)
        if (next.currentStep == OnboardingStep.NOTIFICATION_ACCESS) {
            if (snapshot.notificationAccessGranted && !next.step2JustGranted) {
                next = next.copy(
                    step2JustGranted = true,
                    step2RestrictedHelpExpanded = false,
                    pendingAutoAdvanceTarget = if (next.isReplay) null else OnboardingStep.READY_TO_LINK
                )
            } else if (!snapshot.notificationAccessGranted && next.step2JustGranted) {
                next = next.copy(
                    step2JustGranted = false,
                    pendingAutoAdvanceTarget = null
                )
            }
        }

        // Step 3 live Mac link auto-complete celebration (fresh-run only so replay/QA never vanishes unexpectedly)
        if (next.currentStep == OnboardingStep.READY_TO_LINK) {
            val connectedNow = snapshot.isConnected || snapshot.bleConnected || snapshot.wifiConnected
            if (connectedNow && !next.isReplay && !next.enteredStep3AlreadyConnected) {
                next = next.copy(autoCompleteOnLinkPending = true)
            } else if (!connectedNow) {
                next = next.copy(
                    enteredStep3AlreadyConnected = false,
                    autoCompleteOnLinkPending = false
                )
            }
        }

        return next
    }

    private fun handleAdvanceAfterReward(
        state: OnboardingSessionState,
        snapshot: OnboardingSnapshot
    ): OnboardingSessionState {
        val target = state.pendingAutoAdvanceTarget ?: return state
        return moveToStep(state, target, snapshot)
    }

    private fun handleContinueStep(
        state: OnboardingSessionState,
        snapshot: OnboardingSnapshot
    ): OnboardingSessionState = when (state.currentStep) {
        OnboardingStep.NEARBY_AND_ALERTS -> {
            val target = if (state.isReplay) {
                OnboardingStep.NOTIFICATION_ACCESS
            } else {
                nextStepAfterStep1(snapshot.notificationAccessGranted)
            }
            moveToStep(state, target, snapshot)
        }
        OnboardingStep.NOTIFICATION_ACCESS -> moveToStep(state, OnboardingStep.READY_TO_LINK, snapshot)
        OnboardingStep.READY_TO_LINK -> state.copy(
            completed = true,
            pendingAutoAdvanceTarget = null,
            autoCompleteOnLinkPending = false
        )
    }

    private fun handleSkipStep(
        state: OnboardingSessionState,
        snapshot: OnboardingSnapshot
    ): OnboardingSessionState = when (state.currentStep) {
        OnboardingStep.NEARBY_AND_ALERTS -> {
            val target = if (state.isReplay || !snapshot.notificationAccessGranted) {
                OnboardingStep.NOTIFICATION_ACCESS
            } else {
                OnboardingStep.READY_TO_LINK
            }
            moveToStep(state, target, snapshot)
        }
        OnboardingStep.NOTIFICATION_ACCESS -> moveToStep(
            state.copy(step2Skipped = true, step2RestrictedHelpExpanded = false),
            OnboardingStep.READY_TO_LINK,
            snapshot
        )
        OnboardingStep.READY_TO_LINK -> state.copy(
            completed = true,
            pendingAutoAdvanceTarget = null,
            autoCompleteOnLinkPending = false
        )
    }

    private fun handleGoBackStep(state: OnboardingSessionState): OnboardingSessionState = when (state.currentStep) {
        OnboardingStep.NEARBY_AND_ALERTS -> state
        OnboardingStep.NOTIFICATION_ACCESS -> state.copy(
            currentStep = OnboardingStep.NEARBY_AND_ALERTS,
            pendingAutoAdvanceTarget = null,
            step2RestrictedHelpExpanded = false
        )
        OnboardingStep.READY_TO_LINK -> state.copy(
            currentStep = OnboardingStep.NOTIFICATION_ACCESS,
            pendingAutoAdvanceTarget = null,
            autoCompleteOnLinkPending = false
        )
    }

    private fun moveToStep(
        state: OnboardingSessionState,
        target: OnboardingStep,
        snapshot: OnboardingSnapshot
    ): OnboardingSessionState {
        val connectedNow = snapshot.isConnected || snapshot.bleConnected || snapshot.wifiConnected
        return state.copy(
            currentStep = target,
            pendingAutoAdvanceTarget = null,
            step2RestrictedHelpExpanded = false,
            enteredStep3AlreadyConnected = target == OnboardingStep.READY_TO_LINK && connectedNow,
            autoCompleteOnLinkPending = false
        )
    }

    private fun nextStepAfterStep1(notificationAccessGranted: Boolean): OnboardingStep =
        if (notificationAccessGranted) OnboardingStep.READY_TO_LINK else OnboardingStep.NOTIFICATION_ACCESS

    /**
     * Delegates radio and permission evaluation directly to [ConnectionReadinessValidator].
     */
    fun evaluateReadiness(snapshot: OnboardingSnapshot): ConnectionReadiness {
        val hotspotActiveOrStarting = snapshot.hotspotStatus == HotspotStatus.ACTIVE ||
            snapshot.hotspotStatus == HotspotStatus.STARTING
        val effectiveWifiReady = snapshot.wifiOn || snapshot.wifiConnected || hotspotActiveOrStarting
        return ConnectionReadinessValidator.evaluate(
            ConnectionReadinessInput(
                platform = ReadinessPlatform.ANDROID,
                bluetoothOn = snapshot.bluetoothOn,
                wifiOn = effectiveWifiReady,
                bluetoothPermissionGranted = snapshot.bluetoothPermissionsGranted,
                locationPermissionGranted = snapshot.sdkInt >= 31 || snapshot.bluetoothPermissionsGranted,
                notificationAccessGranted = snapshot.notificationAccessGranted,
                isConnected = snapshot.isConnected,
                bleConnected = snapshot.bleConnected,
                wifiConnected = snapshot.wifiConnected,
                hotspotState = ReadinessHotspotState.fromHotspotStatus(snapshot.hotspotStatus),
                peerName = snapshot.peerName
            )
        )
    }

    /**
     * Maps canonical [ConnectionReadiness] to Step 3's onboarding presentation category.
     * Guarantees 100% parity with Home's radio validation matrix.
     */
    fun evaluateStep3Kind(snapshot: OnboardingSnapshot): Step3ReadinessKind {
        val readiness = evaluateReadiness(snapshot)
        return when (readiness.severity) {
            ReadinessSeverity.CONNECTED,
            ReadinessSeverity.CONNECTED_DEGRADED -> Step3ReadinessKind.LINKED
            ReadinessSeverity.READY_TO_LINK -> Step3ReadinessKind.READY_WAITING_FOR_MAC
            ReadinessSeverity.BLOCKED -> when (readiness.action) {
                ReadinessAction.OPEN_APP_SETTINGS -> Step3ReadinessKind.BLUETOOTH_PERMISSION_MISSING
                ReadinessAction.OPEN_CONNECTIVITY_SETTINGS -> Step3ReadinessKind.RADIOS_OFF
                ReadinessAction.ENABLE_BLUETOOTH -> Step3ReadinessKind.BLUETOOTH_OFF
                ReadinessAction.ENABLE_WIFI -> Step3ReadinessKind.WIFI_OFF
                else -> Step3ReadinessKind.READY_WAITING_FOR_MAC
            }
        }
    }

    /**
     * Produces the complete, zero-jargon presentation model for the active step.
     */
    fun present(
        state: OnboardingSessionState,
        snapshot: OnboardingSnapshot
    ): OnboardingPresentation {
        val step1GrantedNow = snapshot.bluetoothPermissionsGranted || state.step1Outcome == Step1PermissionOutcome.GRANTED
        val effectiveStep1Outcome = if (step1GrantedNow) Step1PermissionOutcome.GRANTED else state.step1Outcome

        val step1CtaAction = when (effectiveStep1Outcome) {
            Step1PermissionOutcome.GRANTED -> Step1CtaAction.CONTINUE
            Step1PermissionOutcome.PERMANENTLY_DENIED -> Step1CtaAction.OPEN_APP_SETTINGS
            Step1PermissionOutcome.NOT_REQUESTED,
            Step1PermissionOutcome.DENIED_CAN_RETRY -> Step1CtaAction.REQUEST_PERMISSIONS
        }

        val step1CtaLabel = when (effectiveStep1Outcome) {
            Step1PermissionOutcome.GRANTED -> "Continue"
            Step1PermissionOutcome.PERMANENTLY_DENIED -> "Open App Settings"
            Step1PermissionOutcome.NOT_REQUESTED,
            Step1PermissionOutcome.DENIED_CAN_RETRY -> "Allow & Continue"
        }

        val step1GuidanceText = when (effectiveStep1Outcome) {
            Step1PermissionOutcome.PERMANENTLY_DENIED -> "Tap Permissions -> Nearby devices -> Allow"
            Step1PermissionOutcome.DENIED_CAN_RETRY -> "Allow Nearby devices so Continuity can find your Mac"
            Step1PermissionOutcome.GRANTED -> if (state.pendingAutoAdvanceTarget != null) {
                "All set — moving to next step"
            } else {
                "Nearby devices allowed"
            }
            Step1PermissionOutcome.NOT_REQUESTED -> null
        }

        val step2Granted = snapshot.notificationAccessGranted || state.step2JustGranted
        val hotspotActiveOrStarting = snapshot.hotspotStatus == HotspotStatus.ACTIVE ||
            snapshot.hotspotStatus == HotspotStatus.STARTING
        val wifiEffectivelyReady = snapshot.wifiOn || snapshot.wifiConnected || hotspotActiveOrStarting
        val readiness = evaluateReadiness(snapshot)
        val step3Kind = evaluateStep3Kind(snapshot)
        val cleanMacName = snapshot.peerName?.trim()?.takeIf { it.isNotEmpty() }

        val (step3Badge, step3Headline, step3Subtitle) = when (step3Kind) {
            Step3ReadinessKind.LINKED -> Triple(
                readiness.badge,
                if (cleanMacName != null) "Linked to $cleanMacName" else "Linked to your Mac",
                when {
                    hotspotActiveOrStarting -> "Instant Hotspot active — linked & ready."
                    !wifiEffectivelyReady -> readiness.warning?.subtitle ?: "Turn on Wi-Fi for fast file beam"
                    else -> "Clipboard, notifications & file drop are ready."
                }
            )
            Step3ReadinessKind.BLUETOOTH_PERMISSION_MISSING,
            Step3ReadinessKind.RADIOS_OFF,
            Step3ReadinessKind.BLUETOOTH_OFF,
            Step3ReadinessKind.WIFI_OFF -> Triple(
                readiness.badge,
                readiness.title,
                readiness.subtitle
            )
            Step3ReadinessKind.READY_WAITING_FOR_MAC -> Triple(
                "READY TO LINK",
                "Open Continuity on your Mac",
                "Keep your Mac nearby — it links automatically."
            )
        }

        val headline = when (state.currentStep) {
            OnboardingStep.NEARBY_AND_ALERTS -> "Link with your Mac"
            OnboardingStep.NOTIFICATION_ACCESS -> "Messages & 2FA on Mac"
            OnboardingStep.READY_TO_LINK -> step3Headline
        }

        val subtitle = when (state.currentStep) {
            OnboardingStep.NEARBY_AND_ALERTS -> "Allow nearby access so your phone links automatically."
            OnboardingStep.NOTIFICATION_ACCESS -> "See messages on Mac & auto-copy 2FA codes."
            OnboardingStep.READY_TO_LINK -> step3Subtitle
        }

        val primaryCtaLabel = when (state.currentStep) {
            OnboardingStep.NEARBY_AND_ALERTS -> step1CtaLabel
            OnboardingStep.NOTIFICATION_ACCESS -> if (step2Granted) "Continue" else "Enable Notification Access"
            OnboardingStep.READY_TO_LINK -> "Start Using Continuity"
        }

        return OnboardingPresentation(
            step = state.currentStep,
            stepIndicatorLabel = "Step ${state.currentStep.stepNumber} of ${state.currentStep.totalSteps}",
            progressFraction = state.currentStep.progressFraction,
            canGoBack = state.currentStep != OnboardingStep.NEARBY_AND_ALERTS,
            canSkipCurrentStep = state.currentStep != OnboardingStep.READY_TO_LINK,
            isReplay = state.isReplay,
            headline = headline,
            subtitle = subtitle,
            primaryCtaLabel = primaryCtaLabel,
            step1Outcome = effectiveStep1Outcome,
            step1CtaAction = step1CtaAction,
            step1GuidanceText = step1GuidanceText,
            step1RewardVisible = effectiveStep1Outcome == Step1PermissionOutcome.GRANTED,
            step2HelperText = "Toggle Continuity on, then press Back",
            step2Granted = step2Granted,
            step2RewardVisible = step2Granted,
            step2RestrictedHelpExpanded = state.step2RestrictedHelpExpanded,
            step3Kind = step3Kind,
            step3StatusBadge = step3Badge,
            step3Readiness = readiness,
            step3ShowAppSettingsFix = step3Kind == Step3ReadinessKind.BLUETOOTH_PERMISSION_MISSING,
            step3ShowBluetoothFix = !snapshot.bluetoothOn && step3Kind != Step3ReadinessKind.BLUETOOTH_PERMISSION_MISSING,
            step3ShowWifiFix = !wifiEffectivelyReady,
            step3WifiOffWhileLinked = step3Kind == Step3ReadinessKind.LINKED && !wifiEffectivelyReady,
            step3HotspotActive = hotspotActiveOrStarting,
            step3StartAlwaysEnabled = true,
            pendingAutoAdvanceTarget = state.pendingAutoAdvanceTarget,
            autoCompleteOnLinkPending = state.autoCompleteOnLinkPending,
            completed = state.completed
        )
    }

    /**
     * Pure helper verifying that a string contains zero forbidden internal/architecture jargon tokens.
     */
    fun containsForbiddenJargon(text: String): Boolean {
        val tokens = text.lowercase()
            .split(Regex("[^a-z0-9]+"))
            .filter { it.isNotEmpty() }
        return tokens.any { it in OnboardingConstants.FORBIDDEN_JARGON_TOKENS }
    }
}
