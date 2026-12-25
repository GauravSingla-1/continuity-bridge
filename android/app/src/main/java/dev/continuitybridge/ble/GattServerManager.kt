package dev.continuitybridge.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothGattServer
import android.bluetooth.BluetoothGattServerCallback
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.os.Build
import android.util.Log
import dev.continuitybridge.core.BleLinkState
import dev.continuitybridge.core.ProtocolConstants
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Bonded, MITM-encrypted BLE GATT Server implementing `protocol/ble_spec.md`.
 * Rejects any peer whose `bondState != BOND_BONDED`.
 */
class GattServerManager(
    private val context: Context,
    private val listener: Listener
) {
    interface Listener {
        fun onLinkStateChanged(state: BleLinkState, deviceName: String?, address: String?, mtu: Int)
        fun onControlCommand(message: ReassembledMessage)
        fun onSyncMessage(message: ReassembledMessage)
        fun onPeerRssiUpdated(rssiDbm: Int) {}
        fun getStatusSnapshotPayload(): ByteArray
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val sendMutex = Mutex()
    private val controlChunker = PacketChunker()
    private val syncChunker = PacketChunker()
    private val subscribedDevices = ConcurrentHashMap<String, MutableSet<UUID>>()
    private val deviceMtus = ConcurrentHashMap<String, Int>()
    private val cccdValues = ConcurrentHashMap<String, ByteArray>()
    private val cccdPrefs by lazy {
        context.getSharedPreferences(CCCD_PREFS_NAME, Context.MODE_PRIVATE)
    }

    @Volatile
    private var gattServer: BluetoothGattServer? = null

    @Volatile
    private var connectedDevice: BluetoothDevice? = null

    @Volatile
    private var notifyAckChannel: Channel<Int>? = null

    private lateinit var controlEventChar: BluetoothGattCharacteristic
    private lateinit var syncTxChar: BluetoothGattCharacteristic

    private val serverCallback = object : BluetoothGattServerCallback() {
        @SuppressLint("MissingPermission")
        override fun onConnectionStateChange(device: BluetoothDevice, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                if (device.bondState != BluetoothDevice.BOND_BONDED) {
                    Log.w(TAG, "Connected peer ${device.address} not yet bonded; prompting bond")
                    runCatching { device.createBond() }
                }
                connectedDevice = device
                if (isBonded(device)) {
                    restorePersistedSubscriptions(device)
                }
                val mtu = deviceMtus[device.address] ?: ProtocolConstants.FALLBACK_MTU
                listener.onLinkStateChanged(BleLinkState.CONNECTED, safeDeviceName(device), device.address, mtu)
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                subscribedDevices.remove(device.address)
                deviceMtus.remove(device.address)
                controlChunker.clear()
                syncChunker.clear()
                notifyAckChannel?.trySend(BluetoothGatt.GATT_FAILURE)
                notifyAckChannel?.close()
                if (connectedDevice?.address == device.address) {
                    connectedDevice = null
                    listener.onLinkStateChanged(BleLinkState.ADVERTISING, null, null, ProtocolConstants.FALLBACK_MTU)
                }
            }
        }

        override fun onMtuChanged(device: BluetoothDevice, mtu: Int) {
            val clamped = mtu.coerceIn(ProtocolConstants.MIN_MTU, ProtocolConstants.TARGET_MTU)
            deviceMtus[device.address] = clamped
            Log.i(TAG, "Negotiated MTU=$clamped with ${device.address}")
            if (connectedDevice?.address == device.address) {
                listener.onLinkStateChanged(BleLinkState.CONNECTED, safeDeviceName(device), device.address, clamped)
            }
        }

        @SuppressLint("MissingPermission")
        override fun onCharacteristicReadRequest(
            device: BluetoothDevice,
            requestId: Int,
            offset: Int,
            characteristic: BluetoothGattCharacteristic
        ) {
            if (!isBonded(device)) {
                gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_INSUFFICIENT_AUTHENTICATION, offset, null)
                return
            }
            if (characteristic.uuid == ProtocolConstants.CONTROL_EVENT_UUID) {
                val payload = listener.getStatusSnapshotPayload()
                val frames = controlChunker.chunk(
                    msgType = ProtocolConstants.MsgType.EVT_STATUS,
                    payload = payload,
                    negotiatedMtu = currentMtu(device)
                )
                val data = frames.firstOrNull() ?: ByteArray(0)
                val slice = if (offset < data.size) data.copyOfRange(offset, data.size) else ByteArray(0)
                gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, slice)
            } else {
                gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_READ_NOT_PERMITTED, offset, null)
            }
        }

        @SuppressLint("MissingPermission")
        override fun onCharacteristicWriteRequest(
            device: BluetoothDevice,
            requestId: Int,
            characteristic: BluetoothGattCharacteristic,
            preparedWrite: Boolean,
            responseNeeded: Boolean,
            offset: Int,
            value: ByteArray?
        ) {
            if (!isBonded(device)) {
                if (responseNeeded) {
                    gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_INSUFFICIENT_AUTHENTICATION, offset, null)
                }
                Log.w(TAG, "Rejected unbonded write to ${characteristic.uuid} from ${device.address}")
                return
            }
            if (connectedDevice == null) {
                connectedDevice = device
                restorePersistedSubscriptions(device)
            }

            if (responseNeeded) {
                gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, value)
            }

            val bytes = value ?: return
            when (characteristic.uuid) {
                ProtocolConstants.CONTROL_CMD_UUID -> {
                    controlChunker.onFrameReceived(bytes)?.let { msg ->
                        scope.launch { listener.onControlCommand(msg) }
                    }
                }
                ProtocolConstants.SYNC_RX_UUID -> {
                    syncChunker.onFrameReceived(bytes)?.let { msg ->
                        scope.launch { listener.onSyncMessage(msg) }
                    }
                }
            }
        }

        @SuppressLint("MissingPermission")
        override fun onDescriptorReadRequest(
            device: BluetoothDevice,
            requestId: Int,
            offset: Int,
            descriptor: BluetoothGattDescriptor
        ) {
            if (!isBonded(device)) {
                gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_INSUFFICIENT_AUTHENTICATION, offset, null)
                return
            }
            val key = "${device.address}:${descriptor.characteristic.uuid}"
            val stored = cccdValues[key] ?: BluetoothGattDescriptor.DISABLE_NOTIFICATION_VALUE
            gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, stored)
        }

        @SuppressLint("MissingPermission")
        override fun onDescriptorWriteRequest(
            device: BluetoothDevice,
            requestId: Int,
            descriptor: BluetoothGattDescriptor,
            preparedWrite: Boolean,
            responseNeeded: Boolean,
            offset: Int,
            value: ByteArray?
        ) {
            if (!isBonded(device)) {
                if (responseNeeded) {
                    gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_INSUFFICIENT_AUTHENTICATION, offset, null)
                }
                return
            }
            if (descriptor.uuid == ProtocolConstants.CCCD_UUID && value != null) {
                val charUuid = descriptor.characteristic.uuid
                val key = "${device.address}:$charUuid"
                cccdValues[key] = value.copyOf()
                val set = subscribedDevices.getOrPut(device.address) { ConcurrentHashMap.newKeySet() }
                if (value.contentEquals(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE) ||
                    value.contentEquals(BluetoothGattDescriptor.ENABLE_INDICATION_VALUE)
                ) {
                    set.add(charUuid)
                    persistSubscription(device.address, charUuid, enabled = true)
                    if (charUuid == ProtocolConstants.CONTROL_EVENT_UUID) {
                        scope.launch {
                            kotlinx.coroutines.delay(150)
                            sendControlEvent(ProtocolConstants.MsgType.EVT_STATUS, listener.getStatusSnapshotPayload())
                        }
                    }
                } else {
                    set.remove(charUuid)
                    persistSubscription(device.address, charUuid, enabled = false)
                }
            }
            if (responseNeeded) {
                gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, value)
            }
        }

        override fun onNotificationSent(device: BluetoothDevice, status: Int) {
            notifyAckChannel?.trySend(status)
        }
    }

    @SuppressLint("MissingPermission")
    fun start(): Boolean {
        val btManager = context.getSystemService(BluetoothManager::class.java) ?: return false
        val adapter = btManager.adapter ?: return false
        if (!adapter.isEnabled) {
            stop()
            return false
        }
        if (gattServer != null) return true
        val server = btManager.openGattServer(context, serverCallback) ?: return false

        val service = BluetoothGattService(
            ProtocolConstants.SERVICE_UUID,
            BluetoothGattService.SERVICE_TYPE_PRIMARY
        )

        val controlCmdChar = BluetoothGattCharacteristic(
            ProtocolConstants.CONTROL_CMD_UUID,
            BluetoothGattCharacteristic.PROPERTY_WRITE,
            BluetoothGattCharacteristic.PERMISSION_WRITE_ENCRYPTED_MITM
        )

        controlEventChar = BluetoothGattCharacteristic(
            ProtocolConstants.CONTROL_EVENT_UUID,
            BluetoothGattCharacteristic.PROPERTY_READ or BluetoothGattCharacteristic.PROPERTY_NOTIFY,
            BluetoothGattCharacteristic.PERMISSION_READ_ENCRYPTED_MITM
        ).apply {
            addDescriptor(createEncryptedCccd())
        }

        syncTxChar = BluetoothGattCharacteristic(
            ProtocolConstants.SYNC_TX_UUID,
            BluetoothGattCharacteristic.PROPERTY_NOTIFY,
            BluetoothGattCharacteristic.PERMISSION_READ_ENCRYPTED_MITM
        ).apply {
            addDescriptor(createEncryptedCccd())
        }

        val syncRxChar = BluetoothGattCharacteristic(
            ProtocolConstants.SYNC_RX_UUID,
            BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE or BluetoothGattCharacteristic.PROPERTY_WRITE,
            BluetoothGattCharacteristic.PERMISSION_WRITE_ENCRYPTED_MITM
        )

        service.addCharacteristic(controlCmdChar)
        service.addCharacteristic(controlEventChar)
        service.addCharacteristic(syncTxChar)
        service.addCharacteristic(syncRxChar)

        val added = server.addService(service)
        if (!added) {
            server.close()
            Log.e(TAG, "Failed to register ContinuityBridge GATT service")
            return false
        }
        gattServer = server
        Log.i(TAG, "ContinuityBridge encrypted GATT server started")
        return true
    }

    @SuppressLint("MissingPermission")
    fun stop() {
        notifyAckChannel?.trySend(BluetoothGatt.GATT_FAILURE)
        notifyAckChannel?.close()
        notifyAckChannel = null
        runCatching {
            gattServer?.clearServices()
            gattServer?.close()
        }
        gattServer = null
        connectedDevice = null
        subscribedDevices.clear()
        deviceMtus.clear()
        controlChunker.clear()
        syncChunker.clear()
    }

    suspend fun sendControlEvent(msgType: Byte, payload: ByteArray): Boolean =
        sendNotification(controlEventChar, ProtocolConstants.CONTROL_EVENT_UUID, controlChunker, msgType, payload)

    suspend fun sendSyncFrame(msgType: Byte, payload: ByteArray): Boolean =
        sendNotification(syncTxChar, ProtocolConstants.SYNC_TX_UUID, syncChunker, msgType, payload)

    @SuppressLint("MissingPermission")
    private suspend fun sendNotification(
        characteristic: BluetoothGattCharacteristic,
        charUuid: UUID,
        chunker: PacketChunker,
        msgType: Byte,
        payload: ByteArray
    ): Boolean = sendMutex.withLock {
        val server = gattServer ?: return false
        val device = connectedDevice ?: return false
        if (!isBonded(device)) return false
        if (subscribedDevices[device.address]?.contains(charUuid) != true) {
            Log.d(TAG, "Peer not subscribed to $charUuid yet")
            return false
        }

        val mtu = currentMtu(device)
        if (payload.size > chunker.maxPayloadSize(mtu)) {
            Log.w(TAG, "Payload (${payload.size}B) exceeds BLE limit for MTU=$mtu; caller should use Wi-Fi")
            return false
        }
        val frames = runCatching {
            chunker.chunk(msgType, payload, negotiatedMtu = mtu)
        }.getOrElse { err ->
            Log.w(TAG, "BLE chunking skipped: ${err.message}")
            return false
        }
        for (frame in frames) {
            val ack = Channel<Int>(1)
            notifyAckChannel = ack
            val dispatched = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                server.notifyCharacteristicChanged(device, characteristic, false, frame) == BluetoothGatt.GATT_SUCCESS
            } else {
                @Suppress("DEPRECATION")
                run {
                    characteristic.value = frame
                    server.notifyCharacteristicChanged(device, characteristic, false)
                }
            }
            if (!dispatched) {
                notifyAckChannel = null
                return false
            }
            val status = withTimeoutOrNull(3_000L) { ack.receiveCatching().getOrNull() }
            notifyAckChannel = null
            if (status != BluetoothGatt.GATT_SUCCESS) {
                Log.w(TAG, "Notification chunk failed/timed out with status=$status")
                return false
            }
        }
        return true
    }

    private fun createEncryptedCccd(): BluetoothGattDescriptor =
        BluetoothGattDescriptor(
            ProtocolConstants.CCCD_UUID,
            BluetoothGattDescriptor.PERMISSION_READ_ENCRYPTED_MITM or
                BluetoothGattDescriptor.PERMISSION_WRITE_ENCRYPTED_MITM
        )

    @SuppressLint("MissingPermission")
    private fun isBonded(device: BluetoothDevice): Boolean =
        device.bondState == BluetoothDevice.BOND_BONDED

    @SuppressLint("MissingPermission")
    private fun safeDeviceName(device: BluetoothDevice): String? =
        runCatching { device.name }.getOrNull()

    private fun currentMtu(device: BluetoothDevice): Int =
        deviceMtus[device.address] ?: ProtocolConstants.FALLBACK_MTU

    private fun persistSubscription(address: String, charUuid: UUID, enabled: Boolean) {
        cccdPrefs.edit().putBoolean("$address:$charUuid", enabled).apply()
    }

    private fun restorePersistedSubscriptions(device: BluetoothDevice) {
        val set = subscribedDevices.getOrPut(device.address) { ConcurrentHashMap.newKeySet() }
        for (uuid in listOf(ProtocolConstants.CONTROL_EVENT_UUID, ProtocolConstants.SYNC_TX_UUID)) {
            val key = "${device.address}:$uuid"
            if (cccdPrefs.getBoolean(key, false)) {
                set.add(uuid)
                cccdValues[key] = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE.copyOf()
            }
        }
        if (set.isNotEmpty()) {
            Log.i(TAG, "Restored ${set.size} bonded BLE CCCD subscription(s) for ${device.address}")
        }
    }

    companion object {
        private const val TAG = "GattServerManager"
        private const val CCCD_PREFS_NAME = "continuity_ble_cccd"
    }
}
