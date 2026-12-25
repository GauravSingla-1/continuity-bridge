package dev.continuitybridge

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.util.Log
import dev.continuitybridge.ble.BleAdvertiser
import dev.continuitybridge.ble.GattServerManager
import dev.continuitybridge.ble.ReassembledMessage
import dev.continuitybridge.core.ActivityEntry
import dev.continuitybridge.core.ActivityKind
import dev.continuitybridge.core.BleLinkState
import dev.continuitybridge.core.BridgeUiState
import dev.continuitybridge.core.CryptoBox
import dev.continuitybridge.core.HotspotStatus
import dev.continuitybridge.core.LinkTransport
import dev.continuitybridge.core.PhoneNotification
import dev.continuitybridge.core.PhoneNotificationCodec
import dev.continuitybridge.core.ProtocolConstants
import dev.continuitybridge.core.ShizukuHealth
import dev.continuitybridge.core.TlvCodec
import dev.continuitybridge.core.TlvCodec.getBoolean
import dev.continuitybridge.core.TlvCodec.getByte
import dev.continuitybridge.core.TlvCodec.getString
import dev.continuitybridge.core.TlvCodec.getUInt64
import dev.continuitybridge.daemon.LocalShellBridgeClient
import dev.continuitybridge.hotspot.HotspotController
import dev.continuitybridge.service.RadioSnapshot
import dev.continuitybridge.service.RadioStateMonitor
import dev.continuitybridge.shizuku.ShizukuBridgeClient
import dev.continuitybridge.sync.ClipboardBridge
import dev.continuitybridge.sync.LanTransferServer
import dev.continuitybridge.sync.OtpNotificationListener
import dev.continuitybridge.wifi.WifiLinkServer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.net.Inet4Address
import java.net.NetworkInterface
import java.util.UUID

/**
 * Application-scoped orchestrator unifying encrypted BLE (always-on, no Wi-Fi needed) +
 * Wi-Fi fast-lane + ContinuityBridge's built-in UID 2000 daemon (`LocalShellBridgeClient`)
 * for 100% silent zero-touch Instant Hotspot, background Universal Clipboard, 2FA OTPs, and File Handoff.
 */
class ContinuityBridgeApp : Application(), GattServerManager.Listener, WifiLinkServer.Listener {

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var toastJob: Job? = null
    private data class OutboundSyncFrame(val msgType: Byte, val payload: ByteArray, val countAsNotification: Boolean = false)
    private val outboundSyncQueue = Channel<OutboundSyncFrame>(capacity = 64, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    @Volatile private var lastFullSnapshotSentAtMs: Long = 0L

    @Volatile private var bleConnected = false
    @Volatile private var wifiConnected = false

    lateinit var localDeviceId: String
        private set
    lateinit var pairingSecret: ByteArray
        private set

    lateinit var shellBridge: LocalShellBridgeClient
        private set
    lateinit var shizukuClient: ShizukuBridgeClient
        private set
    lateinit var hotspotController: HotspotController
        private set
    lateinit var gattServer: GattServerManager
        private set
    lateinit var bleAdvertiser: BleAdvertiser
        private set
    lateinit var wifiLinkServer: WifiLinkServer
        private set
    lateinit var clipboardBridge: ClipboardBridge
        private set
    lateinit var lanServer: LanTransferServer
        private set
    lateinit var radioStateMonitor: RadioStateMonitor
        private set

    private val _uiState = MutableStateFlow(BridgeUiState())
    val uiState: StateFlow<BridgeUiState> = _uiState.asStateFlow()

    override fun onCreate() {
        super.onCreate()
        loadOrCreateIdentity()

        val btName = runCatching {
            Settings.Secure.getString(contentResolver, "bluetooth_name")
        }.getOrNull()?.takeIf { it.isNotBlank() }
        val deviceName = btName ?: "${Build.MANUFACTURER.replaceFirstChar { it.uppercase() }} ${Build.MODEL}"
        val pairingUri = CryptoBox.buildPairingUri(localDeviceId, deviceName, pairingSecret)
        val prefs = getSharedPreferences(PREFS_SETTINGS, Context.MODE_PRIVATE)
        val savedNotifSync = prefs.getBoolean(KEY_NOTIFICATION_SYNC_ENABLED, true)

        radioStateMonitor = RadioStateMonitor(this) { snap ->
            onRadioSnapshotUpdated(snap)
        }
        val initialRadio = radioStateMonitor.snapshot.value

        _uiState.update {
            it.copy(
                localDeviceId = localDeviceId,
                localDeviceName = deviceName,
                localWifiIp = findLocalWifiIp(),
                pairingUri = pairingUri,
                bluetoothOn = initialRadio.bluetoothOn,
                wifiOn = initialRadio.wifiOn,
                bluetoothPermissionGranted = initialRadio.bluetoothPermissionGranted,
                locationPermissionGranted = initialRadio.locationPermissionGranted,
                postNotificationsPermissionGranted = initialRadio.postNotificationsPermissionGranted,
                notificationListenerEnabled = initialRadio.notificationAccessGranted,
                notificationSyncEnabled = savedNotifSync
            )
        }

        shellBridge = LocalShellBridgeClient(
            context = this,
            onBackgroundClipChanged = { text ->
                if (_uiState.value.clipboardSyncEnabled) {
                    clipboardBridge.handleLocalClipChanged(text)
                }
            }
        )

        shizukuClient = ShizukuBridgeClient(
            context = this,
            onBinderDiedCallback = {
                clipboardBridge.onShizukuBinderDied()
                updatePrivilegedReadiness()
                pushStatusSnapshotIfConnected()
            }
        )

        hotspotController = HotspotController(
            shizukuClient = shizukuClient,
            shellBridge = shellBridge,
            context = this
        )
        gattServer = GattServerManager(this, this)
        bleAdvertiser = BleAdvertiser(this) { advertising, error ->
            _uiState.update { state ->
                val nextLink = when {
                    bleConnected || wifiConnected -> BleLinkState.CONNECTED
                    advertising -> BleLinkState.ADVERTISING
                    error != null -> BleLinkState.IDLE
                    else -> BleLinkState.IDLE
                }
                state.copy(linkState = nextLink)
            }
        }
        wifiLinkServer = WifiLinkServer(
            context = this,
            deviceNameProvider = { _uiState.value.localDeviceName },
            deviceIdProvider = { localDeviceId },
            listener = this
        )
        clipboardBridge = ClipboardBridge(
            context = this,
            localDeviceId = localDeviceId,
            shizukuClient = shizukuClient,
            shellBridge = shellBridge,
            isEnabled = { _uiState.value.clipboardSyncEnabled },
            maxUtf8BytesProvider = {
                if (wifiConnected) ClipboardBridge.MAX_CLIPBOARD_UTF8_BYTES
                else ClipboardBridge.BLE_SAFE_CLIPBOARD_UTF8_BYTES
            },
            onOutgoingClip = { msgType, payload, preview ->
                val sent = sendSyncToMac(msgType, payload)
                addActivity(
                    kind = ActivityKind.CLIPBOARD,
                    title = if (msgType == ProtocolConstants.MsgType.HANDOFF_URL) "URL sent to Mac" else "Sent to Mac",
                    subtitle = if (sent) preview else "Mac offline · $preview",
                    copyableText = preview,
                    isOutgoing = true
                )
            },
            onIncomingClipApplied = { preview, isUrl ->
                addActivity(
                    kind = ActivityKind.CLIPBOARD,
                    title = if (isUrl) "URL from Mac" else "Copied from Mac",
                    subtitle = preview,
                    copyableText = preview,
                    isOutgoing = false
                )
            }
        )
        lanServer = LanTransferServer(
            pairingSecret = pairingSecret,
            preferHotspotSubnet = { _uiState.value.hotspotStatus == HotspotStatus.ACTIVE },
            onProgress = { progress, label ->
                _uiState.update { it.copy(activeTransferProgress = progress, activeTransferLabel = label) }
            },
            onComplete = { fileName ->
                _uiState.update { it.copy(activeTransferProgress = null, activeTransferLabel = null) }
                addActivity(ActivityKind.FILE_TRANSFER, "Sent $fileName", "Saved to Mac Downloads", isOutgoing = true)
                showToast("Sent $fileName to Mac")
            },
            onTimeout = { fileName ->
                toastJob?.cancel()
                _uiState.update {
                    it.copy(
                        activeTransferProgress = null,
                        activeTransferLabel = null,
                        lastError = "Mac didn't receive $fileName — check Wi-Fi or Hotspot",
                        toastMessage = "Transfer timed out",
                        toastIsError = true
                    )
                }
                scheduleToastAutoDismiss("Transfer timed out", 3_000L)
            },
            onError = { fileName, reason ->
                toastJob?.cancel()
                _uiState.update {
                    it.copy(
                        activeTransferProgress = null,
                        activeTransferLabel = null,
                        lastError = "$fileName: $reason",
                        toastMessage = reason,
                        toastIsError = true
                    )
                }
                scheduleToastAutoDismiss(reason, 3_000L)
            }
        )

        observeInternalFlows()
        startOutboundSyncPump()
        radioStateMonitor.start()
        shellBridge.start()
        shizukuClient.start()
        clipboardBridge.attachNative()
        refreshSystemPermissions()
    }

    fun startBridgeLink() {
        radioStateMonitor.start()
        val radio = radioStateMonitor.refresh()
        shellBridge.start()
        wifiLinkServer.start()
        _uiState.update { it.copy(localWifiIp = findLocalWifiIp()) }

        if (radio.bluetoothOn && radio.bluetoothPermissionGranted) {
            runCatching {
                if (gattServer.start()) {
                    bleAdvertiser.start()
                }
            }
        }
        clipboardBridge.attachNative()
        appScope.launch { hotspotController.refreshState() }
    }

    fun stopBridgeLink() {
        wifiLinkServer.stop()
        bleAdvertiser.stop()
        gattServer.stop()
        clipboardBridge.detach()
        lanServer.stop()
    }

    fun refreshSystemPermissions() {
        val radio = radioStateMonitor.refresh()
        val enabledListeners = Settings.Secure.getString(contentResolver, "enabled_notification_listeners").orEmpty()
        val otpComponent = ComponentName(this, OtpNotificationListener::class.java).flattenToString()
        val listenerEnabled = radio.notificationAccessGranted || enabledListeners.contains(otpComponent)
        val pm = getSystemService(PowerManager::class.java)
        val szHealth = shizukuClient.refreshHealth()
        val ready = shellBridge.connected.value || szHealth == ShizukuHealth.READY
        _uiState.update {
            it.copy(
                backgroundBridgeReady = ready,
                shizukuHealth = szHealth,
                localWifiIp = findLocalWifiIp(),
                bluetoothOn = radio.bluetoothOn,
                wifiOn = radio.wifiOn,
                bluetoothPermissionGranted = radio.bluetoothPermissionGranted,
                locationPermissionGranted = radio.locationPermissionGranted,
                postNotificationsPermissionGranted = radio.postNotificationsPermissionGranted,
                notificationListenerEnabled = listenerEnabled,
                batteryOptimizationIgnored = pm?.isIgnoringBatteryOptimizations(packageName) == true
            )
        }
        appScope.launch { hotspotController.refreshState() }
        if (szHealth == ShizukuHealth.READY) {
            shizukuClient.bind { bridge ->
                if (bridge != null) {
                    clipboardBridge.attach()
                    pushStatusSnapshotIfConnected()
                }
            }
        }
        pushStatusSnapshotIfConnected()
    }

    private fun onRadioSnapshotUpdated(radio: RadioSnapshot) {
        val prev = _uiState.value
        _uiState.update {
            it.copy(
                bluetoothOn = radio.bluetoothOn,
                wifiOn = radio.wifiOn,
                bluetoothPermissionGranted = radio.bluetoothPermissionGranted,
                locationPermissionGranted = radio.locationPermissionGranted,
                postNotificationsPermissionGranted = radio.postNotificationsPermissionGranted,
                notificationListenerEnabled = radio.notificationAccessGranted,
                localWifiIp = findLocalWifiIp()
            )
        }

        if (!radio.bluetoothOn || !radio.bluetoothPermissionGranted) {
            val hadBle = bleConnected
            bleConnected = false
            runCatching {
                bleAdvertiser.stop()
                gattServer.stop()
            }
            if (hadBle) {
                recomputeTransportState(peerName = null, peerAddress = null, mtu = null)
            }
        } else if ((!prev.bluetoothOn || !prev.bluetoothPermissionGranted) && radio.bluetoothOn && radio.bluetoothPermissionGranted) {
            runCatching {
                if (gattServer.start()) {
                    bleAdvertiser.start()
                }
            }
        }

        if (!radio.wifiOn && _uiState.value.hotspotStatus != HotspotStatus.ACTIVE) {
            wifiLinkServer.disconnectClient()
            if (wifiConnected) {
                wifiConnected = false
                recomputeTransportState(peerName = null, peerAddress = null, mtu = null)
            }
        } else if (radio.wifiOn && !prev.wifiOn) {
            if (!wifiLinkServer.start()) {
                Log.w(TAG, "Unable to restart WifiLinkServer on Wi-Fi enable")
            } else {
                wifiLinkServer.refreshDiscovery()
            }
            _uiState.update { it.copy(localWifiIp = findLocalWifiIp()) }
        } else if (radio.wifiOn) {
            val freshIp = findLocalWifiIp()
            if (freshIp != null && freshIp != prev.localWifiIp) {
                _uiState.update { it.copy(localWifiIp = freshIp) }
                wifiLinkServer.refreshDiscovery()
            }
        }

        if (prev.notificationListenerEnabled != radio.notificationAccessGranted ||
            prev.wifiOn != radio.wifiOn ||
            prev.bluetoothOn != radio.bluetoothOn
        ) {
            pushStatusSnapshotIfConnected()
        }
    }

    fun onSystemHotspotStateChanged(wifiApState: Int) {
        val mapped = hotspotController.onSystemHotspotStateChanged(wifiApState)
        _uiState.update { it.copy(hotspotStatus = mapped) }
        if (mapped == HotspotStatus.OFF) {
            appScope.launch {
                val payload = TlvCodec.encoder()
                    .putByte(ProtocolConstants.TlvTag.HOTSPOT_STATE, ProtocolConstants.HotspotStateCode.OFF)
                    .build()
                sendControlToMac(ProtocolConstants.MsgType.EVT_HOTSPOT_STOPPED, payload)
                pushStatusSnapshotIfConnected()
            }
        } else if (mapped == HotspotStatus.ACTIVE) {
            appScope.launch {
                hotspotController.refreshState()
                pushStatusSnapshotIfConnected()
            }
        }
    }

    fun pushClipboardNow(forceResend: Boolean = true) {
        if (!_uiState.value.isConnected) {
            showToast("Open Continuity on your Mac first", isError = true)
            return
        }
        val (outcome, _) = clipboardBridge.syncCurrentClipboardWithOutcome(forceResend = forceResend)
        when (outcome) {
            ClipboardBridge.PushOutcome.SENT -> showToast("Clipboard sent to Mac")
            ClipboardBridge.PushOutcome.PAUSED -> showToast("Universal Clipboard is paused", isError = true)
            ClipboardBridge.PushOutcome.EMPTY -> showToast("Clipboard is empty", isError = true)
            ClipboardBridge.PushOutcome.TOO_LARGE -> {
                val msg = if (!wifiConnected) {
                    "Too large for Bluetooth — turn on Wi-Fi"
                } else {
                    "Clipboard text too large to sync"
                }
                showToast(msg, isError = true)
            }
            ClipboardBridge.PushOutcome.UNCHANGED -> showToast("Clipboard already synced")
        }
    }

    fun syncClipboardOnFocus() {
        if (_uiState.value.isConnected && _uiState.value.clipboardSyncEnabled) {
            clipboardBridge.syncCurrentClipboardNow(forceResend = false)
        }
    }

    fun setClipboardSyncEnabled(enabled: Boolean) {
        _uiState.update { it.copy(clipboardSyncEnabled = enabled) }
        showToast(if (enabled) "Universal Clipboard on" else "Universal Clipboard paused")
    }

    fun setOtpSyncEnabled(enabled: Boolean) {
        _uiState.update { it.copy(otpSyncEnabled = enabled) }
        showToast(if (enabled) "2FA Auto-Fill on" else "2FA Auto-Fill paused")
    }

    fun setNotificationSyncEnabled(enabled: Boolean) {
        getSharedPreferences(PREFS_SETTINGS, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_NOTIFICATION_SYNC_ENABLED, enabled)
            .apply()
        _uiState.update { it.copy(notificationSyncEnabled = enabled) }
        showToast(if (enabled) "Phone Notifications mirroring on" else "Phone Notifications paused")
        pushStatusSnapshotIfConnected()
        if (enabled) {
            pushNotificationSnapshotIfConnected()
        }
    }

    fun onNotificationListenerBound(bound: Boolean) {
        _uiState.update { it.copy(notificationListenerEnabled = bound || it.notificationListenerEnabled) }
        pushStatusSnapshotIfConnected()
        if (bound) {
            pushNotificationSnapshotIfConnected()
        }
    }

    fun dispatchNotificationPosted(notification: PhoneNotification) {
        if (!_uiState.value.notificationSyncEnabled) return
        val maxBytes = if (wifiConnected) {
            PhoneNotificationCodec.WIFI_SNAPSHOT_MAX_BYTES
        } else {
            PhoneNotificationCodec.BLE_SAFE_PAYLOAD_MAX_BYTES
        }
        val payload = PhoneNotificationCodec.encodePosted(notification, maxBytes = maxBytes) ?: return
        outboundSyncQueue.trySend(
            OutboundSyncFrame(
                msgType = ProtocolConstants.MsgType.CMD_NOTIFICATION_POSTED,
                payload = payload,
                countAsNotification = true
            )
        )
    }

    fun dispatchNotificationRemoved(id: String) {
        if (!_uiState.value.notificationSyncEnabled) return
        val payload = PhoneNotificationCodec.encodeKey(id)
        if (payload.isEmpty()) return
        outboundSyncQueue.trySend(
            OutboundSyncFrame(
                msgType = ProtocolConstants.MsgType.CMD_NOTIFICATION_REMOVED,
                payload = payload,
                countAsNotification = false
            )
        )
    }

    fun pushNotificationSnapshotIfConnected(preferWifiOnly: Boolean = false) {
        val state = _uiState.value
        if (!state.notificationSyncEnabled || !state.notificationListenerEnabled) return
        if (!wifiConnected && !bleConnected) return
        // Avoid overwriting a freshly delivered full Wi-Fi snapshot with a truncated BLE-only snapshot.
        val now = System.currentTimeMillis()
        if (!wifiConnected && (now - lastFullSnapshotSentAtMs) < 5_000L) return
        if (preferWifiOnly && !wifiConnected) return

        appScope.launch {
            val active = OtpNotificationListener.collectActiveSnapshot(maxItems = 50)
            val useWifiBudget = wifiConnected
            val maxBytes = if (useWifiBudget) {
                PhoneNotificationCodec.WIFI_SNAPSHOT_MAX_BYTES
            } else {
                PhoneNotificationCodec.BLE_SAFE_SNAPSHOT_MAX_BYTES
            }
            val payload = PhoneNotificationCodec.encodeSnapshot(active, maxBytes = maxBytes, maxItems = 50)
            val sent = if (useWifiBudget) {
                wifiLinkServer.sendSyncFrame(ProtocolConstants.MsgType.CMD_NOTIFICATION_SNAPSHOT, payload)
                    || (payload.size <= ProtocolConstants.MAX_BLE_PAYLOAD_BYTES &&
                        sendSyncToMac(ProtocolConstants.MsgType.CMD_NOTIFICATION_SNAPSHOT, payload))
            } else {
                sendSyncToMac(ProtocolConstants.MsgType.CMD_NOTIFICATION_SNAPSHOT, payload)
            }
            if (sent) {
                if (useWifiBudget) {
                    lastFullSnapshotSentAtMs = System.currentTimeMillis()
                }
                _uiState.update { it.copy(mirroredNotificationCount = active.size) }
            }
        }
    }

    private fun startOutboundSyncPump() {
        appScope.launch {
            for (frame in outboundSyncQueue) {
                val sent = sendSyncToMac(frame.msgType, frame.payload)
                if (sent && frame.countAsNotification) {
                    _uiState.update { it.copy(mirroredNotificationCount = it.mirroredNotificationCount + 1) }
                }
            }
        }
    }

    fun setSoundEffectsEnabled(enabled: Boolean) {
        _uiState.update { it.copy(soundEffectsEnabled = enabled) }
    }

    fun showToast(message: String, isError: Boolean = false) {
        toastJob?.cancel()
        _uiState.update { it.copy(toastMessage = message, toastIsError = isError) }
        scheduleToastAutoDismiss(message, if (isError) 3_000L else 2_200L)
    }

    private fun scheduleToastAutoDismiss(message: String, durationMs: Long) {
        toastJob = appScope.launch {
            delay(durationMs)
            _uiState.update { state ->
                if (state.toastMessage == message) state.copy(toastMessage = null, toastIsError = false) else state
            }
        }
    }

    fun toggleHotspot() {
        appScope.launch {
            if (_uiState.value.hotspotStatus == HotspotStatus.ACTIVE) {
                val stopped = hotspotController.disableHotspot()
                if (stopped) {
                    val payload = TlvCodec.encoder()
                        .putByte(ProtocolConstants.TlvTag.HOTSPOT_STATE, ProtocolConstants.HotspotStateCode.OFF)
                        .build()
                    sendControlToMac(ProtocolConstants.MsgType.EVT_HOTSPOT_STOPPED, payload)
                    addActivity(ActivityKind.HOTSPOT, "Hotspot stopped", "Power saved")
                    showToast("Instant Hotspot off")
                } else {
                    showToast("Couldn't stop hotspot", isError = true)
                }
            } else {
                enableHotspotAndNotify(ProtocolConstants.DEFAULT_HOTSPOT_TIMEOUT_MS)
            }
        }
    }

    fun shareBytesOverLan(bytes: ByteArray, fileName: String, contentType: String) {
        appScope.launch {
            if (!_uiState.value.isConnected) {
                showToast("Connect to your Mac first", isError = true)
                return@launch
            }
            val offer = lanServer.startOffer(bytes, fileName, contentType) ?: run {
                val msg = "Connect to Wi-Fi or Instant Hotspot first"
                _uiState.update { it.copy(lastError = msg) }
                showToast(msg, isError = true)
                return@launch
            }
            val sent = sendSyncToMac(ProtocolConstants.MsgType.LAN_HANDOFF_REQ, offer.toTlvPayload())
            if (!sent) {
                lanServer.stop()
                _uiState.update { it.copy(activeTransferProgress = null, activeTransferLabel = null) }
                showToast("Couldn't reach Mac", isError = true)
                return@launch
            }
            addActivity(
                kind = ActivityKind.FILE_TRANSFER,
                title = "Sending $fileName",
                subtitle = "${maxOf(1, bytes.size / 1024)} KB · Encrypted LAN",
                isOutgoing = true
            )
        }
    }

    fun dispatchOtpEvent(code: String, sender: String, payload: ByteArray) {
        appScope.launch {
            val sent = sendSyncToMac(ProtocolConstants.MsgType.OTP_EVENT, payload)
            addActivity(
                kind = ActivityKind.OTP,
                title = "2FA · $code",
                subtitle = if (sent) "Sent from $sender to Mac" else "Captured from $sender (Mac offline)",
                copyableText = code,
                isOutgoing = true
            )
            if (sent) showToast("OTP $code sent to Mac")
        }
    }

    fun onBatteryUpdated(pct: Int, charging: Boolean) {
        val prev = _uiState.value
        _uiState.update { it.copy(batteryPct = pct, isCharging = charging) }
        if (prev.batteryPct != pct || prev.isCharging != charging) {
            pushStatusSnapshotIfConnected()
        }
    }

    fun addActivity(
        kind: ActivityKind,
        title: String,
        subtitle: String,
        copyableText: String? = null,
        isOutgoing: Boolean = false
    ) {
        val entry = ActivityEntry(
            kind = kind,
            title = title,
            subtitle = subtitle,
            copyableText = copyableText,
            isOutgoing = isOutgoing
        )
        _uiState.update { state ->
            state.copy(activityFeed = (listOf(entry) + state.activityFeed).take(30))
        }
    }

    // region WifiLinkServer.Listener

    override fun onWifiLinkStateChanged(connected: Boolean, peerName: String?, peerAddress: String?) {
        wifiConnected = connected
        recomputeTransportState(peerName = peerName, peerAddress = peerAddress, mtu = null)
        if (connected) {
            addActivity(ActivityKind.SYSTEM, "Connected over Wi-Fi", peerAddress ?: "Local network")
            pushStatusSnapshotIfConnected()
            pushNotificationSnapshotIfConnected()
        }
    }

    override fun onWifiControlCommand(message: ReassembledMessage) {
        if (message.msgType == ProtocolConstants.MsgType.CMD_PING) {
            // Reply directly on the Wi-Fi socket so WifiLinkClient keepalive verifies TCP liveness independently of BLE.
            appScope.launch {
                val tlvs = runCatching { TlvCodec.decode(message.payload) }.getOrDefault(emptyMap())
                val ts = tlvs.getUInt64(ProtocolConstants.TlvTag.TIMESTAMP_MS) ?: System.currentTimeMillis()
                val pong = TlvCodec.encoder()
                    .putUInt64(ProtocolConstants.TlvTag.TIMESTAMP_MS, ts)
                    .putByte(ProtocolConstants.TlvTag.BATTERY_PCT, _uiState.value.batteryPct.toByte())
                    .build()
                wifiLinkServer.sendControlEvent(ProtocolConstants.MsgType.EVT_PONG, pong)
            }
            return
        }
        onControlCommand(message)
    }

    override fun onWifiSyncMessage(message: ReassembledMessage) {
        onSyncMessage(message)
    }

    // endregion

    // region GattServerManager.Listener

    override fun onLinkStateChanged(state: BleLinkState, deviceName: String?, address: String?, mtu: Int) {
        bleConnected = state == BleLinkState.CONNECTED
        recomputeTransportState(peerName = deviceName, peerAddress = address, mtu = mtu)
        if (bleConnected) {
            addActivity(ActivityKind.SYSTEM, "Connected via Bluetooth", deviceName ?: "Mac")
            pushStatusSnapshotIfConnected()
            pushNotificationSnapshotIfConnected()
        }
    }

    override fun onControlCommand(message: ReassembledMessage) {
        appScope.launch {
            val tlvs = runCatching { TlvCodec.decode(message.payload) }.getOrDefault(emptyMap())
            tlvs.getString(ProtocolConstants.TlvTag.DEVICE_NAME)?.takeIf { it.isNotBlank() }?.let { macName ->
                _uiState.update { it.copy(peerName = macName) }
            }
            val macBattery = tlvs.getByte(ProtocolConstants.TlvTag.BATTERY_PCT)?.toInt()?.and(0xFF)?.coerceIn(0, 100)
            val macCharging = tlvs.getBoolean(ProtocolConstants.TlvTag.IS_CHARGING)
            if (macBattery != null || macCharging != null) {
                _uiState.update { state ->
                    state.copy(
                        peerBatteryPct = macBattery ?: state.peerBatteryPct,
                        peerIsCharging = macCharging ?: state.peerIsCharging
                    )
                }
            }
            val peerWifiOn = tlvs.getBoolean(ProtocolConstants.TlvTag.PEER_WIFI_ON)
            if (peerWifiOn == false && wifiConnected && _uiState.value.hotspotStatus != HotspotStatus.ACTIVE) {
                Log.i(TAG, "Peer reported Wi-Fi off over BLE — tearing down stale Wi-Fi socket immediately")
                wifiLinkServer.disconnectClient()
            }
            when (message.msgType) {
                ProtocolConstants.MsgType.CMD_PEER_STATUS -> {
                    // Handled cleanly above via DEVICE_NAME, BATTERY_PCT, and IS_CHARGING TLVs.
                }
                ProtocolConstants.MsgType.CMD_HOTSPOT_ON -> {
                    val timeout = tlvs.getUInt64(ProtocolConstants.TlvTag.TIMEOUT_MS)
                        ?: ProtocolConstants.DEFAULT_HOTSPOT_TIMEOUT_MS
                    enableHotspotAndNotify(timeout)
                }
                ProtocolConstants.MsgType.CMD_HOTSPOT_OFF -> {
                    val stopped = hotspotController.disableHotspot()
                    val payload = TlvCodec.encoder()
                        .putByte(ProtocolConstants.TlvTag.HOTSPOT_STATE, ProtocolConstants.HotspotStateCode.OFF)
                        .build()
                    sendControlToMac(ProtocolConstants.MsgType.EVT_HOTSPOT_STOPPED, payload)
                    if (stopped) {
                        addActivity(ActivityKind.HOTSPOT, "Hotspot stopped by Mac", "Power saved")
                    }
                }
                ProtocolConstants.MsgType.CMD_REQUEST_STATUS -> {
                    sendControlToMac(ProtocolConstants.MsgType.EVT_STATUS, getStatusSnapshotPayload())
                    pushNotificationSnapshotIfConnected()
                }
                ProtocolConstants.MsgType.CMD_NOTIFICATION_DISMISS -> {
                    handleRemoteNotificationDismiss(message.payload)
                }
                ProtocolConstants.MsgType.CMD_PING -> {
                    val ts = tlvs.getUInt64(ProtocolConstants.TlvTag.TIMESTAMP_MS) ?: System.currentTimeMillis()
                    val pong = TlvCodec.encoder()
                        .putUInt64(ProtocolConstants.TlvTag.TIMESTAMP_MS, ts)
                        .putByte(ProtocolConstants.TlvTag.BATTERY_PCT, _uiState.value.batteryPct.toByte())
                        .build()
                    sendControlToMac(ProtocolConstants.MsgType.EVT_PONG, pong)
                }
                ProtocolConstants.MsgType.LAN_HANDOFF_DONE -> {
                    val ok = tlvs.getBoolean(ProtocolConstants.TlvTag.STATUS_OK) ?: true
                    lanServer.handleHandoffDone(tlvs.getString(ProtocolConstants.TlvTag.ONE_TIME_TOKEN), statusOk = ok)
                }
            }
        }
    }

    override fun onSyncMessage(message: ReassembledMessage) {
        when (message.msgType) {
            ProtocolConstants.MsgType.CLIPBOARD_TEXT -> clipboardBridge.applyRemoteClip(message.payload, isUrl = false)
            ProtocolConstants.MsgType.HANDOFF_URL -> clipboardBridge.applyRemoteClip(message.payload, isUrl = true)
            ProtocolConstants.MsgType.LAN_HANDOFF_DONE -> {
                val tlvs = runCatching { TlvCodec.decode(message.payload) }.getOrNull()
                val ok = tlvs?.getBoolean(ProtocolConstants.TlvTag.STATUS_OK) ?: true
                lanServer.handleHandoffDone(tlvs?.getString(ProtocolConstants.TlvTag.ONE_TIME_TOKEN), statusOk = ok)
            }
            ProtocolConstants.MsgType.CMD_NOTIFICATION_DISMISS -> {
                handleRemoteNotificationDismiss(message.payload)
            }
        }
    }

    private fun handleRemoteNotificationDismiss(payload: ByteArray) {
        val key = PhoneNotificationCodec.decodeKey(payload) ?: return
        val cancelled = OtpNotificationListener.cancelByKey(key)
        Log.i(TAG, "Remote notification dismiss key=$key cancelled=$cancelled")
    }

    override fun getStatusSnapshotPayload(): ByteArray {
        val s = _uiState.value
        val hsCode = when (s.hotspotStatus) {
            HotspotStatus.OFF -> ProtocolConstants.HotspotStateCode.OFF
            HotspotStatus.STARTING -> ProtocolConstants.HotspotStateCode.STARTING
            HotspotStatus.ACTIVE -> ProtocolConstants.HotspotStateCode.ACTIVE
            HotspotStatus.STOPPING -> ProtocolConstants.HotspotStateCode.STOPPING
            HotspotStatus.ERROR -> ProtocolConstants.HotspotStateCode.ERROR
        }
        val bridgeCode = if (s.backgroundBridgeReady) {
            ProtocolConstants.ShizukuStatusCode.READY
        } else {
            ProtocolConstants.ShizukuStatusCode.UNAVAILABLE
        }
        return TlvCodec.encoder()
            .putByte(ProtocolConstants.TlvTag.HOTSPOT_STATE, hsCode)
            .putByte(ProtocolConstants.TlvTag.BATTERY_PCT, s.batteryPct.toByte())
            .putBoolean(ProtocolConstants.TlvTag.IS_CHARGING, s.isCharging)
            .putByte(ProtocolConstants.TlvTag.RSSI_DBM, s.rssiDbm.toByte())
            .putByte(ProtocolConstants.TlvTag.SHIZUKU_OK, bridgeCode)
            .putBoolean(ProtocolConstants.TlvTag.APPLE_IE_OK, s.appleVendorIeActive)
            .putString(ProtocolConstants.TlvTag.DEVICE_NAME, s.localDeviceName)
            .putBoolean(ProtocolConstants.TlvTag.NOTIFICATION_ACCESS_OK, s.notificationListenerEnabled)
            .putBoolean(ProtocolConstants.TlvTag.NOTIFICATION_SYNC_ENABLED, s.notificationSyncEnabled)
            .putBoolean(ProtocolConstants.TlvTag.PEER_WIFI_ON, s.wifiOn)
            .putBoolean(ProtocolConstants.TlvTag.PEER_BLUETOOTH_ON, s.bluetoothOn)
            .apply {
                s.hotspotSsid?.takeIf { it.isNotBlank() }?.let { putString(ProtocolConstants.TlvTag.SSID, it) }
            }
            .build()
    }

    // endregion

    private suspend fun sendControlToMac(msgType: Byte, payload: ByteArray): Boolean {
        // BLE-first (Apple Continuity style): stays continuously alive across Wi-Fi <-> Hotspot switches.
        if (bleConnected && gattServer.sendControlEvent(msgType, payload)) return true
        if (wifiConnected && wifiLinkServer.sendControlEvent(msgType, payload)) return true
        return false
    }

    private suspend fun sendSyncToMac(msgType: Byte, payload: ByteArray): Boolean {
        if (bleConnected && payload.size <= ProtocolConstants.MAX_BLE_PAYLOAD_BYTES &&
            gattServer.sendSyncFrame(msgType, payload)
        ) {
            return true
        }
        if (wifiConnected && wifiLinkServer.sendSyncFrame(msgType, payload)) return true
        return false
    }

    private fun recomputeTransportState(peerName: String?, peerAddress: String?, mtu: Int?) {
        val transport = when {
            wifiConnected && bleConnected -> LinkTransport.WIFI_AND_BLE
            wifiConnected -> LinkTransport.WIFI
            bleConnected -> LinkTransport.BLE
            else -> LinkTransport.NONE
        }
        _uiState.update { state ->
            val nowConnected = transport != LinkTransport.NONE
            state.copy(
                transport = transport,
                linkState = when {
                    nowConnected -> BleLinkState.CONNECTED
                    state.bluetoothOn && state.bluetoothPermissionGranted -> BleLinkState.ADVERTISING
                    else -> BleLinkState.IDLE
                },
                peerName = peerName?.takeIf { it.isNotBlank() && it != "Mac" } ?: state.peerName ?: peerName,
                peerAddress = peerAddress ?: state.peerAddress,
                peerBatteryPct = if (nowConnected) state.peerBatteryPct else null,
                peerIsCharging = if (nowConnected) state.peerIsCharging else false,
                negotiatedMtu = mtu ?: state.negotiatedMtu,
                lastError = if (nowConnected) null else state.lastError
            )
        }
    }

    private fun updatePrivilegedReadiness() {
        val ready = shellBridge.connected.value || shizukuClient.health.value == ShizukuHealth.READY
        _uiState.update {
            it.copy(
                backgroundBridgeReady = ready,
                shizukuHealth = shizukuClient.health.value
            )
        }
    }

    private fun pushStatusSnapshotIfConnected() {
        if (wifiConnected || bleConnected) {
            appScope.launch {
                sendControlToMac(ProtocolConstants.MsgType.EVT_STATUS, getStatusSnapshotPayload())
            }
        }
    }

    private suspend fun enableHotspotAndNotify(timeoutMs: Long) {
        val result = hotspotController.enableHotspot(shutdownTimeoutMs = timeoutMs)
        if (result.success) {
            val ssid = result.credentials?.ssid.orEmpty()
            val pass = result.credentials?.passphrase.orEmpty()
            val payload = TlvCodec.encoder()
                .putByte(ProtocolConstants.TlvTag.HOTSPOT_STATE, ProtocolConstants.HotspotStateCode.ACTIVE)
                .putBoolean(ProtocolConstants.TlvTag.APPLE_IE_OK, result.appleIeInjected)
                .apply {
                    if (ssid.isNotBlank()) {
                        putString(ProtocolConstants.TlvTag.SSID, ssid)
                        putString(ProtocolConstants.TlvTag.PASSPHRASE, pass)
                    }
                }
                .build()
            sendControlToMac(ProtocolConstants.MsgType.EVT_HOTSPOT_READY, payload)
            addActivity(
                ActivityKind.HOTSPOT,
                "Instant Hotspot active",
                "${ssid.ifBlank { "SoftAP" }} · ${result.tier}"
            )
            showToast("Hotspot active · ${ssid.ifBlank { "Ready" }}")
        } else {
            val payload = TlvCodec.encoder()
                .putByte(ProtocolConstants.TlvTag.HOTSPOT_STATE, ProtocolConstants.HotspotStateCode.ERROR)
                .putByte(ProtocolConstants.TlvTag.ERROR_CODE, result.errorCode)
                .putString(ProtocolConstants.TlvTag.ERROR_MSG, result.errorMessage ?: "Hotspot failed")
                .build()
            sendControlToMac(ProtocolConstants.MsgType.EVT_HOTSPOT_ERROR, payload)
            showToast(result.errorMessage ?: "Hotspot failed", isError = true)
            Log.w(TAG, "Hotspot enable failed: ${result.errorMessage}")
        }
    }

    private fun observeInternalFlows() {
        appScope.launch {
            shellBridge.connected.collect { connected ->
                updatePrivilegedReadiness()
                if (connected) {
                    hotspotController.refreshState()
                }
                pushStatusSnapshotIfConnected()
            }
        }
        appScope.launch {
            shizukuClient.health.collect { health ->
                updatePrivilegedReadiness()
                if (health == ShizukuHealth.READY) {
                    shizukuClient.bind { bridge ->
                        if (bridge != null) {
                            clipboardBridge.attach()
                            appScope.launch { hotspotController.refreshState() }
                            pushStatusSnapshotIfConnected()
                        }
                    }
                }
            }
        }
        appScope.launch {
            hotspotController.status.collect { status ->
                _uiState.update { it.copy(hotspotStatus = status) }
            }
        }
        appScope.launch {
            hotspotController.credentials.collect { creds ->
                creds?.ssid?.takeIf { it.isNotBlank() }?.let { ssid ->
                    _uiState.update { it.copy(hotspotSsid = ssid) }
                }
            }
        }
        appScope.launch {
            hotspotController.appleIeActive.collect { active ->
                _uiState.update { it.copy(appleVendorIeActive = active) }
            }
        }
    }

    private fun findLocalWifiIp(): String? {
        val interfaces = runCatching { NetworkInterface.getNetworkInterfaces() }.getOrNull() ?: return null
        var secondary: String? = null
        while (interfaces.hasMoreElements()) {
            val iface = interfaces.nextElement()
            if (!iface.isUp || iface.isLoopback) continue
            val name = iface.name.lowercase()
            val isWifiOrHotspot = name.startsWith("wlan") || name.startsWith("wlp") || name.startsWith("swlan") || name.startsWith("ap")
            val isWired = name.startsWith("eth") || name.startsWith("rndis") || name.startsWith("usb") || name.startsWith("en")
            if (!isWifiOrHotspot && !isWired) continue
            val addrs = iface.inetAddresses
            while (addrs.hasMoreElements()) {
                val addr = addrs.nextElement()
                if (addr is Inet4Address && !addr.isLoopbackAddress) {
                    val ip = addr.hostAddress ?: continue
                    if (ip.startsWith("169.254.")) continue
                    if (isWifiOrHotspot) return ip
                    if (secondary == null) secondary = ip
                }
            }
        }
        return secondary
    }

    private fun loadOrCreateIdentity() {
        val prefs = getSharedPreferences("continuity_identity", Context.MODE_PRIVATE)
        val existingId = prefs.getString("device_id", null)
        localDeviceId = existingId ?: UUID.randomUUID().toString().also {
            prefs.edit().putString("device_id", it).apply()
        }
        val existingSecret = prefs.getString("pairing_secret", null)
        pairingSecret = if (existingSecret != null) {
            runCatching { CryptoBox.decodeBase64Url(existingSecret) }.getOrNull()
                ?.takeIf { it.size == 32 } ?: CryptoBox.generateSecret()
        } else {
            CryptoBox.generateSecret().also {
                prefs.edit().putString("pairing_secret", CryptoBox.encodeBase64Url(it)).apply()
            }
        }
    }

    companion object {
        private const val TAG = "ContinuityBridgeApp"
        private const val PREFS_SETTINGS = "continuity_settings"
        private const val KEY_NOTIFICATION_SYNC_ENABLED = "notification_sync_enabled"
    }
}
