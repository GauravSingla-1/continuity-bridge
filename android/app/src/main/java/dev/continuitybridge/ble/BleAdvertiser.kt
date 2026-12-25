package dev.continuitybridge.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.bluetooth.le.BluetoothLeAdvertiser
import android.content.Context
import android.os.ParcelUuid
import android.util.Log
import dev.continuitybridge.core.ProtocolConstants

/**
 * Low-power BLE peripheral advertiser exposing only the canonical ContinuityBridge service UUID.
 */
class BleAdvertiser(
    private val context: Context,
    private val onStateChanged: (advertising: Boolean, error: String?) -> Unit = { _, _ -> }
) {
    private var advertiser: BluetoothLeAdvertiser? = null
    private var isAdvertising = false

    private val advertiseCallback = object : AdvertiseCallback() {
        override fun onStartSuccess(settingsInEffect: AdvertiseSettings) {
            isAdvertising = true
            Log.i(TAG, "BLE advertising active (low power balanced mode)")
            onStateChanged(true, null)
        }

        override fun onStartFailure(errorCode: Int) {
            if (errorCode == ADVERTISE_FAILED_ALREADY_STARTED) {
                isAdvertising = true
                Log.d(TAG, "BLE advertising already active")
                onStateChanged(true, null)
                return
            }
            isAdvertising = false
            val msg = "BLE advertise failed (code=$errorCode)"
            Log.w(TAG, msg)
            onStateChanged(false, msg)
        }
    }

    @SuppressLint("MissingPermission")
    fun start() {
        val btManager = context.getSystemService(BluetoothManager::class.java) ?: return
        val adapter = btManager.adapter ?: return
        if (!adapter.isEnabled) {
            isAdvertising = false
            advertiser = null
            onStateChanged(false, "Bluetooth is turned off")
            return
        }
        if (isAdvertising && advertiser != null) return
        val leAdvertiser = adapter.bluetoothLeAdvertiser
        if (leAdvertiser == null) {
            isAdvertising = false
            advertiser = null
            onStateChanged(false, "BLE peripheral advertising unsupported on this device")
            return
        }

        advertiser = leAdvertiser

        val settings = AdvertiseSettings.Builder()
            .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_POWER)
            .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_MEDIUM)
            .setConnectable(true)
            .setTimeout(0)
            .build()

        val advData = AdvertiseData.Builder()
            .setIncludeDeviceName(false)
            .addServiceUuid(ParcelUuid(ProtocolConstants.SERVICE_UUID))
            .build()

        val scanResponse = AdvertiseData.Builder()
            .setIncludeDeviceName(true)
            .build()

        runCatching {
            leAdvertiser.startAdvertising(settings, advData, scanResponse, advertiseCallback)
        }.onFailure { err ->
            Log.e(TAG, "Failed to start BLE advertising", err)
            onStateChanged(false, err.message ?: "Missing Bluetooth permission")
        }
    }

    @SuppressLint("MissingPermission")
    fun stop() {
        val wasActive = isAdvertising || advertiser != null
        runCatching {
            advertiser?.stopAdvertising(advertiseCallback)
        }.onFailure { err ->
            Log.w(TAG, "Error stopping advertising: ${err.message}")
        }
        advertiser = null
        isAdvertising = false
        if (wasActive) {
            onStateChanged(false, null)
        }
    }

    companion object {
        private const val TAG = "BleAdvertiser"
    }
}
