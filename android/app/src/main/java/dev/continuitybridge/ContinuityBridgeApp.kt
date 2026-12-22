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
import dev.continuitybridge.core.ProtocolConstants
import dev.continuitybridge.core.ShizukuHealth
import dev.continuitybridge.core.TlvCodec
import dev.continuitybridge.core.TlvCodec.getString
import dev.continuitybridge.core.TlvCodec.getUInt64
import dev.continuitybridge.hotspot.HotspotController
import dev.continuitybridge.service.BridgeForegroundService
import dev.continuitybridge.shizuku.ShizukuBridgeClient
import dev.continuitybridge.sync.ClipboardBridge
import dev.continuitybridge.sync.LanTransferServer
import dev.continuitybridge.sync.OtpNotificationListener
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID

/**
 * Application-scoped orchestrator connecting BLE GATT Server, Shizuku UID 2000 bridge,
 * Apple Vendor IE HotspotController, ClipboardBridge, OTP Listener, and LanTransferServer.
 */
class ContinuityBridgeApp : Application(), GattServerManager.Listener {

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    lateinit var localDeviceId: String
        private set
    lateinit var pairingSecret: ByteArray
        private set

    lateinit var shizukuClient: ShizukuBridgeClient
        private set
    lateinit var hotspotController: HotspotController
        private set
    lateinit var gattServer: GattServerManager
        private set
    lateinit var bleAdvertiser: BleAdvertiser
        private set
    lateinit var clipboardBridge: ClipboardBridge
        private set
    lateinit var lanServer: LanTransferServer
        private set

    private val _uiState = MutableStateFlow(BridgeUiState())
    val uiState: StateFlow<BridgeUiState> = _uiState.asStateFlow()

    override fun onCreate() {
        super.onCreate()
        loadOrCreateIdentity()

        val deviceName = "${Build.MANUFACTURER.replaceFirstChar { it.uppercase() }} ${Build.MODEL}"
        val pairingUri = CryptoBox.buildPairingUri(localDeviceId, deviceName, pairingSecret)

        _uiState.update {
            it.copy(
                localDeviceId = localDeviceId,
                localDeviceName = deviceName,
                pairingUri = pairingUri
            )
        }

        shizukuClient = ShizukuBridgeClient(
            context = this,
            onBinderDiedCallback = {
                _uiState.update { it.copy(shizukuHealth = ShizukuHealth.UNAVAILABLE) }
                clipboardBridge.detach()
                BridgeForegroundService.postShizukuRecoveryNotification(this)
                addActivity(ActivityKind.SYSTEM, "Shizuku disconnected", "Restart via Wireless Debugging", isOutgoing = false)
            }
        )
        hotspotController = HotspotController(shizukuClient)
        gattServer = GattServerManager(this, this)
        bleAdvertiser = BleAdvertiser(this) { advertising, error ->
            _uiState.update { state ->
                val nextLink = when {
                    state.linkState == BleLinkState.CONNECTED -> BleLinkState.CONNECTED
                    advertising -> BleLinkState.ADVERTISING
                    error != null -> BleLinkState.ERROR
                    else -> BleLinkState.IDLE
                }
                state.copy(linkState = nextLink, lastError = error)
            }
        }
        clipboardBridge = ClipboardBridge(
            localDeviceId = localDeviceId,
            shizukuClient = shizukuClient,
            isEnabled = { _uiState.value.clipboardSyncEnabled },
            onOutgoingClip = { msgType, payload, preview ->
                val sent = gattServer.sendSyncFrame(msgType, payload)
                addActivity(
                    kind = ActivityKind.CLIPBOARD,
                    title = if (msgType == ProtocolConstants.MsgType.HANDOFF_URL) "URL sent to Mac" else "Clipboard sent",
                    subtitle = if (sent) preview else "Queued (Mac not connected)",
                    copyableText = preview,
                    isOutgoing = true
                )
            },
            onIncomingClipApplied = { preview, isUrl ->
                addActivity(
                    kind = ActivityKind.CLIPBOARD,
                    title = if (isUrl) "URL from Mac" else "Clipboard from Mac",
                    subtitle = preview,
                    copyableText = preview,
                    isOutgoing = false
                )
            }
        )
        lanServer = LanTransferServer(
            pairingSecret = pairingSecret,
            onProgress = { progress, label ->
                _uiState.update { it.copy(activeTransferProgress = progress, activeTransferLabel = label) }
            },
            onComplete = { fileName ->
                _uiState.update { it.copy(activeTransferProgress = null, activeTransferLabel = null) }
                addActivity(ActivityKind.FILE_TRANSFER, "Sent $fileName", "Ephemeral LAN link closed", isOutgoing = true)
            }
        )

        observeInternalFlows()
        shizukuClient.start()
        refreshSystemPermissions()
    }

    fun startBridgeLink() {
        val started = gattServer.start()
        if (started) {
            bleAdvertiser.start()
        }
        shizukuClient.bind { bridge ->
            if (bridge != null) {
                clipboardBridge.attach()
                appScope.launch { hotspotController.refreshState() }
            }
        }
    }

    fun stopBridgeLink() {
        bleAdvertiser.stop()
        gattServer.stop()
        clipboardBridge.detach()
        lanServer.stop()
    }

    fun refreshSystemPermissions() {
        val enabledListeners = Settings.Secure.getString(contentResolver, "enabled_notification_listeners").orEmpty()
        val otpComponent = ComponentName(this, OtpNotificationListener::class.java).flattenToString()
        val pm = getSystemService(PowerManager::class.java)
        _uiState.update {
            it.copy(
                shizukuHealth = shizukuClient.refreshHealth(),
                notificationListenerEnabled = enabledListeners.contains(otpComponent),
                batteryOptimizationIgnored = pm?.isIgnoringBatteryOptimizations(packageName) == true
            )
        }
    }

    fun setClipboardSyncEnabled(enabled: Boolean) {
        _uiState.update { it.copy(clipboardSyncEnabled = enabled) }
    }

    fun setOtpSyncEnabled(enabled: Boolean) {
        _uiState.update { it.copy(otpSyncEnabled = enabled) }
    }

    fun setCompanionAssociated(associated: Boolean) {
        _uiState.update { it.copy(companionAssociated = associated) }
    }

    fun toggleHotspot() {
        appScope.launch {
            if (_uiState.value.hotspotStatus == HotspotStatus.ACTIVE) {
                val ok = hotspotController.disableHotspot()
                if (ok) {
                    val payload = TlvCodec.encoder()
                        .putByte(ProtocolConstants.TlvTag.HOTSPOT_STATE, ProtocolConstants.HotspotStateCode.OFF)
                        .build()
                    gattServer.sendControlEvent(ProtocolConstants.MsgType.EVT_HOTSPOT_STOPPED, payload)
                    addActivity(ActivityKind.HOTSPOT, "Instant Hotspot stopped", "Auto-shutdown timer cleared")
                }
            } else {
                enableHotspotAndNotify(ProtocolConstants.DEFAULT_HOTSPOT_TIMEOUT_MS)
            }
        }
    }

    fun shareBytesOverLan(bytes: ByteArray, fileName: String, contentType: String) {
        appScope.launch {
            val offer = lanServer.startOffer(bytes, fileName, contentType) ?: run {
                _uiState.update { it.copy(lastError = "No local Wi-Fi/Hotspot IP for transfer") }
                return@launch
            }
            val sent = gattServer.sendSyncFrame(ProtocolConstants.MsgType.LAN_HANDOFF_REQ, offer.toTlvPayload())
            addActivity(
                kind = ActivityKind.FILE_TRANSFER,
                title = "Offering $fileName",
                subtitle = if (sent) "${bytes.size / 1024} KB · Ephemeral AES-GCM link" else "Waiting for BLE peer",
                isOutgoing = true
            )
        }
    }

    fun dispatchOtpEvent(code: String, sender: String, payload: ByteArray) {
        appScope.launch {
            val sent = gattServer.sendSyncFrame(ProtocolConstants.MsgType.OTP_EVENT, payload)
            addActivity(
                kind = ActivityKind.OTP,
                title = "2FA OTP · $code",
                subtitle = if (sent) "Pushed from $sender to Mac" else "Captured from $sender (Mac offline)",
                copyableText = code,
                isOutgoing = true
            )
        }
    }

    fun onBatteryUpdated(pct: Int, charging: Boolean) {
        _uiState.update { it.copy(batteryPct = pct, isCharging = charging) }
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

    // region GattServerManager.Listener

    override fun onLinkStateChanged(state: BleLinkState, deviceName: String?, address: String?, mtu: Int) {
        _uiState.update {
            it.copy(
                linkState = state,
                peerName = deviceName ?: it.peerName,
                peerAddress = address,
                negotiatedMtu = mtu
            )
        }
        if (state == BleLinkState.CONNECTED) {
            addActivity(ActivityKind.SYSTEM, "Linked to ${deviceName ?: "Mac"}", "Encrypted BLE · MTU $mtu")
            appScope.launch {
                gattServer.sendControlEvent(ProtocolConstants.MsgType.EVT_STATUS, getStatusSnapshotPayload())
            }
        }
    }

    override fun onControlCommand(message: ReassembledMessage) {
        appScope.launch {
            val tlvs = runCatching { TlvCodec.decode(message.payload) }.getOrDefault(emptyMap())
            when (message.msgType) {
                ProtocolConstants.MsgType.CMD_HOTSPOT_ON -> {
                    val timeout = tlvs.getUInt64(ProtocolConstants.TlvTag.TIMEOUT_MS)
                        ?: ProtocolConstants.DEFAULT_HOTSPOT_TIMEOUT_MS
                    enableHotspotAndNotify(timeout)
                }
                ProtocolConstants.MsgType.CMD_HOTSPOT_OFF -> {
                    hotspotController.disableHotspot()
                    val payload = TlvCodec.encoder()
                        .putByte(ProtocolConstants.TlvTag.HOTSPOT_STATE, ProtocolConstants.HotspotStateCode.OFF)
                        .build()
                    gattServer.sendControlEvent(ProtocolConstants.MsgType.EVT_HOTSPOT_STOPPED, payload)
                }
                ProtocolConstants.MsgType.CMD_REQUEST_STATUS -> {
                    gattServer.sendControlEvent(ProtocolConstants.MsgType.EVT_STATUS, getStatusSnapshotPayload())
                }
                ProtocolConstants.MsgType.CMD_PING -> {
                    val ts = tlvs.getUInt64(ProtocolConstants.TlvTag.TIMESTAMP_MS) ?: System.currentTimeMillis()
                    val pong = TlvCodec.encoder()
                        .putUInt64(ProtocolConstants.TlvTag.TIMESTAMP_MS, ts)
                        .putByte(ProtocolConstants.TlvTag.BATTERY_PCT, _uiState.value.batteryPct.toByte())
                        .build()
                    gattServer.sendControlEvent(ProtocolConstants.MsgType.EVT_PONG, pong)
                }
                ProtocolConstants.MsgType.LAN_HANDOFF_DONE -> {
                    lanServer.handleHandoffDone(tlvs.getString(ProtocolConstants.TlvTag.ONE_TIME_TOKEN))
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
                lanServer.handleHandoffDone(tlvs?.getString(ProtocolConstants.TlvTag.ONE_TIME_TOKEN))
            }
        }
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
        val szCode = when (s.shizukuHealth) {
            ShizukuHealth.UNAVAILABLE -> ProtocolConstants.ShizukuStatusCode.UNAVAILABLE
            ShizukuHealth.READY -> ProtocolConstants.ShizukuStatusCode.READY
            ShizukuHealth.PERMISSION_NEEDED -> ProtocolConstants.ShizukuStatusCode.PERMISSION_NEEDED
        }
        return TlvCodec.encoder()
            .putByte(ProtocolConstants.TlvTag.HOTSPOT_STATE, hsCode)
            .putByte(ProtocolConstants.TlvTag.BATTERY_PCT, s.batteryPct.toByte())
            .putBoolean(ProtocolConstants.TlvTag.IS_CHARGING, s.isCharging)
            .putByte(ProtocolConstants.TlvTag.RSSI_DBM, s.rssiDbm.toByte())
            .putByte(ProtocolConstants.TlvTag.SHIZUKU_OK, szCode)
            .putBoolean(ProtocolConstants.TlvTag.APPLE_IE_OK, s.appleVendorIeActive)
            .putString(ProtocolConstants.TlvTag.DEVICE_NAME, s.localDeviceName)
            .apply {
                s.hotspotSsid?.let { putString(ProtocolConstants.TlvTag.SSID, it) }
            }
            .build()
    }

    // endregion

    private suspend fun enableHotspotAndNotify(timeoutMs: Long) {
        val result = hotspotController.enableHotspot(timeoutMs)
        if (result.success) {
            val payload = TlvCodec.encoder()
                .putByte(ProtocolConstants.TlvTag.HOTSPOT_STATE, ProtocolConstants.HotspotStateCode.ACTIVE)
                .putBoolean(ProtocolConstants.TlvTag.APPLE_IE_OK, result.appleIeInjected)
                .apply {
                    result.credentials?.let {
                        putString(ProtocolConstants.TlvTag.SSID, it.ssid)
                        putString(ProtocolConstants.TlvTag.PASSPHRASE, it.passphrase)
                    }
                }
                .build()
            gattServer.sendControlEvent(ProtocolConstants.MsgType.EVT_HOTSPOT_READY, payload)
            addActivity(
                kind = ActivityKind.HOTSPOT,
                title = "Instant Hotspot active",
                subtitle = "${result.credentials?.ssid ?: "SoftAP"} · ${if (result.appleIeInjected) "Apple IE 0xDD active" else "Standard AP"}"
            )
        } else {
            val payload = TlvCodec.encoder()
                .putByte(ProtocolConstants.TlvTag.HOTSPOT_STATE, ProtocolConstants.HotspotStateCode.ERROR)
                .putByte(ProtocolConstants.TlvTag.ERROR_CODE, result.errorCode)
                .putString(ProtocolConstants.TlvTag.ERROR_MSG, result.errorMessage ?: "Hotspot failed")
                .build()
            gattServer.sendControlEvent(ProtocolConstants.MsgType.EVT_HOTSPOT_ERROR, payload)
            _uiState.update { it.copy(lastError = result.errorMessage) }
            Log.w(TAG, "Hotspot enable failed: ${result.errorMessage}")
        }
    }

    private fun observeInternalFlows() {
        appScope.launch {
            shizukuClient.health.collect { health ->
                _uiState.update { it.copy(shizukuHealth = health) }
                if (health == ShizukuHealth.READY) {
                    shizukuClient.bind { bridge ->
                        if (bridge != null) clipboardBridge.attach()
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
                _uiState.update { it.copy(hotspotSsid = creds?.ssid) }
            }
        }
        appScope.launch {
            hotspotController.appleIeActive.collect { active ->
                _uiState.update { it.copy(appleVendorIeActive = active) }
            }
        }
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
    }
}
