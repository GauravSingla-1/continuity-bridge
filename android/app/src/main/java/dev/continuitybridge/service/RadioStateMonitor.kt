package dev.continuitybridge.service

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import dev.continuitybridge.sync.OtpNotificationListener
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Live OS radio and permission snapshot produced by [RadioStateMonitor].
 */
data class RadioSnapshot(
    val bluetoothOn: Boolean,
    val wifiOn: Boolean,
    val bluetoothPermissionGranted: Boolean,
    val locationPermissionGranted: Boolean,
    val postNotificationsPermissionGranted: Boolean,
    val notificationAccessGranted: Boolean
)

/**
 * Event-driven monitor observing Android Bluetooth state, Wi-Fi state, ConnectivityManager Wi-Fi network
 * availability, runtime permissions, and Notification Listener enablement in real time.
 */
class RadioStateMonitor(
    private val context: Context,
    private val onSnapshotChanged: (RadioSnapshot) -> Unit = {}
) {
    private val started = AtomicBoolean(false)
    private val mainHandler = Handler(Looper.getMainLooper())

    private val _snapshot = MutableStateFlow(readCurrentSnapshot())
    val snapshot: StateFlow<RadioSnapshot> = _snapshot.asStateFlow()

    private var wifiNetworkCallback: ConnectivityManager.NetworkCallback? = null

    private val radioReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context, intent: Intent) {
            when (intent.action) {
                BluetoothAdapter.ACTION_STATE_CHANGED -> {
                    val state = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)
                    val btOn = state == BluetoothAdapter.STATE_ON
                    publishOverride(bluetoothOn = btOn)
                }
                WifiManager.WIFI_STATE_CHANGED_ACTION -> {
                    val state = intent.getIntExtra(WifiManager.EXTRA_WIFI_STATE, WifiManager.WIFI_STATE_UNKNOWN)
                    val wifiOn = state == WifiManager.WIFI_STATE_ENABLED
                    publishOverride(wifiOn = wifiOn)
                }
            }
        }
    }

    private val notificationListenerObserver = object : ContentObserver(mainHandler) {
        override fun onChange(selfChange: Boolean) {
            refresh()
        }
    }

    fun start() {
        if (!started.compareAndSet(false, true)) {
            refresh()
            return
        }
        val filter = IntentFilter().apply {
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
            addAction(WifiManager.WIFI_STATE_CHANGED_ACTION)
        }
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.registerReceiver(radioReceiver, filter, Context.RECEIVER_EXPORTED)
            } else {
                @Suppress("UnspecifiedRegisterReceiverFlag")
                context.registerReceiver(radioReceiver, filter)
            }
        }

        runCatching {
            val cm = context.getSystemService(ConnectivityManager::class.java)
            if (cm != null) {
                val request = NetworkRequest.Builder()
                    .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                    .build()
                val cb = object : ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(network: Network) {
                        refresh()
                    }

                    override fun onLost(network: Network) {
                        refresh()
                    }
                }
                wifiNetworkCallback = cb
                cm.registerNetworkCallback(request, cb)
            }
        }

        runCatching {
            val uri = Settings.Secure.getUriFor("enabled_notification_listeners")
            if (uri != null) {
                context.contentResolver.registerContentObserver(uri, false, notificationListenerObserver)
            }
        }

        refresh()
    }

    fun stop() {
        if (!started.compareAndSet(true, false)) return
        runCatching { context.unregisterReceiver(radioReceiver) }
        runCatching {
            val cm = context.getSystemService(ConnectivityManager::class.java)
            wifiNetworkCallback?.let { cm?.unregisterNetworkCallback(it) }
            wifiNetworkCallback = null
        }
        runCatching {
            context.contentResolver.unregisterContentObserver(notificationListenerObserver)
        }
    }

    fun refresh(): RadioSnapshot {
        val fresh = readCurrentSnapshot()
        emitIfChanged(fresh)
        return fresh
    }

    private fun publishOverride(bluetoothOn: Boolean? = null, wifiOn: Boolean? = null) {
        val base = readCurrentSnapshot()
        val updated = base.copy(
            bluetoothOn = bluetoothOn ?: base.bluetoothOn,
            wifiOn = wifiOn ?: base.wifiOn
        )
        emitIfChanged(updated)
    }

    private fun emitIfChanged(next: RadioSnapshot) {
        val previous = _snapshot.value
        _snapshot.value = next
        if (next != previous) {
            onSnapshotChanged(next)
        }
    }

    private fun readCurrentSnapshot(): RadioSnapshot {
        val btOn = runCatching {
            val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
            adapter != null && adapter.isEnabled && adapter.state == BluetoothAdapter.STATE_ON
        }.getOrDefault(false)

        val wifiOn = runCatching {
            val wm = context.applicationContext.getSystemService(WifiManager::class.java)
            wm != null && (wm.wifiState == WifiManager.WIFI_STATE_ENABLED || wm.isWifiEnabled)
        }.getOrDefault(false)

        val btPermissionGranted = hasBluetoothPermissions()
        val locationGranted = hasLocationPermission()
        val postNotifGranted = hasPostNotificationsPermission()
        val notifAccessGranted = isNotificationListenerEnabled()

        return RadioSnapshot(
            bluetoothOn = btOn,
            wifiOn = wifiOn,
            bluetoothPermissionGranted = btPermissionGranted,
            locationPermissionGranted = locationGranted,
            postNotificationsPermissionGranted = postNotifGranted,
            notificationAccessGranted = notifAccessGranted
        )
    }

    private fun hasBluetoothPermissions(): Boolean {
        val required = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            listOf(
                Manifest.permission.BLUETOOTH_CONNECT,
                Manifest.permission.BLUETOOTH_ADVERTISE,
                Manifest.permission.BLUETOOTH_SCAN
            )
        } else {
            emptyList()
        }
        return required.all { perm ->
            ContextCompat.checkSelfPermission(context, perm) == PackageManager.PERMISSION_GRANTED
        }
    }

    private fun hasLocationPermission(): Boolean {
        val fine = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        return fine || coarse
    }

    private fun hasPostNotificationsPermission(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun isNotificationListenerEnabled(): Boolean {
        val viaCompat = runCatching {
            NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)
        }.getOrDefault(false)
        if (viaCompat) return true

        return runCatching {
            val flat = Settings.Secure.getString(
                context.contentResolver,
                "enabled_notification_listeners"
            ).orEmpty()
            val component = ComponentName(context, OtpNotificationListener::class.java).flattenToString()
            flat.contains(component) || flat.contains(context.packageName)
        }.getOrDefault(false)
    }
}
