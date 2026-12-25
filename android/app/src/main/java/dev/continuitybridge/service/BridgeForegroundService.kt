package dev.continuitybridge.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.BatteryManager
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import dev.continuitybridge.ContinuityBridgeApp
import dev.continuitybridge.R
import dev.continuitybridge.core.BridgeUiState
import dev.continuitybridge.core.HotspotStatus
import dev.continuitybridge.core.LinkTransport
import dev.continuitybridge.hotspot.HotspotController
import dev.continuitybridge.ui.ClipboardTrampolineActivity
import dev.continuitybridge.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Low-priority foreground service hosting the always-on Wi-Fi + BLE Continuity link,
 * live battery updates, live Samsung Mobile Hotspot broadcast monitor, and 1-tap clipboard push.
 */
class BridgeForegroundService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
            val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
            val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
            val charging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
                status == BatteryManager.BATTERY_STATUS_FULL
            if (level >= 0 && scale > 0) {
                val pct = ((level * 100f) / scale).toInt().coerceIn(0, 100)
                (application as? ContinuityBridgeApp)?.onBatteryUpdated(pct, charging)
            }
        }
    }

    private val wifiApStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == HotspotController.ACTION_WIFI_AP_STATE_CHANGED) {
                val state = intent.getIntExtra(HotspotController.EXTRA_WIFI_AP_STATE, -1)
                if (state != -1) {
                    (application as? ContinuityBridgeApp)?.onSystemHotspotStateChanged(state)
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        ensureNotificationChannels(this)
        val fgType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
        } else {
            0
        }
        val app = application as? ContinuityBridgeApp
        app?.radioStateMonitor?.start()
        val initialText = app?.uiState?.value?.let(::formatStatusSubtitle)
            ?: "Waiting for Mac · Keep your Mac nearby"
        try {
            startForeground(
                NOTIFICATION_ID,
                buildStatusNotification(initialText),
                fgType
            )
        } catch (_: SecurityException) {
            // Bluetooth Nearby Devices permission not yet granted on first launch — skip FGS cleanly until approved.
            stopSelf()
            return
        }
        registerReceiver(batteryReceiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val apFilter = IntentFilter(HotspotController.ACTION_WIFI_AP_STATE_CHANGED)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(wifiApStateReceiver, apFilter, Context.RECEIVER_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            registerReceiver(wifiApStateReceiver, apFilter)
        }
        app?.let { bridgeApp ->
            serviceScope.launch {
                bridgeApp.uiState
                    .map(::formatStatusSubtitle)
                    .distinctUntilChanged()
                    .collect { subtitle ->
                        updateStatusNotification(subtitle)
                    }
            }
            bridgeApp.startBridgeLink()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val app = application as? ContinuityBridgeApp
        when (intent?.action) {
            ACTION_STOP -> {
                app?.stopBridgeLink()
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_PUSH_CLIPBOARD -> {
                app?.pushClipboardNow()
            }
        }
        val subtitle = app?.uiState?.value?.let(::formatStatusSubtitle)
            ?: "Waiting for Mac · Keep your Mac nearby"
        updateStatusNotification(subtitle)
        return START_STICKY
    }

    override fun onDestroy() {
        serviceScope.cancel()
        runCatching { unregisterReceiver(batteryReceiver) }
        runCatching { unregisterReceiver(wifiApStateReceiver) }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun updateStatusNotification(subtitle: String) {
        runCatching {
            getSystemService(NotificationManager::class.java)
                ?.notify(NOTIFICATION_ID, buildStatusNotification(subtitle))
        }
    }

    private fun formatStatusSubtitle(state: BridgeUiState): String {
        val peer = state.peerName?.takeIf { it.isNotBlank() } ?: "Mac"
        if (state.hotspotStatus == HotspotStatus.ACTIVE) {
            return "$peer is using your Hotspot"
        }
        if (state.hotspotStatus == HotspotStatus.STARTING) {
            return "Starting Hotspot for $peer…"
        }
        val readiness = state.readiness
        if (state.isConnected) {
            val via = when (state.transport) {
                LinkTransport.WIFI -> "Wi-Fi"
                LinkTransport.BLE -> "Bluetooth"
                LinkTransport.WIFI_AND_BLE -> "Wi-Fi + BT"
                LinkTransport.NONE -> "Linked"
            }
            val macBat = state.peerBatteryPct?.let { pct ->
                if (state.peerIsCharging) "$pct% · Charging" else "$pct%"
            }
            val warningSuffix = readiness.warning?.let { " · ${it.title}" }.orEmpty()
            return if (macBat != null) {
                "$peer · $macBat · $via$warningSuffix"
            } else {
                "Connected to $peer · $via$warningSuffix"
            }
        }
        if (readiness.isBlocked) {
            return "${readiness.title} · ${readiness.subtitle}"
        }
        return "Waiting for Mac · ${readiness.subtitle}"
    }

    private fun buildStatusNotification(content: String): Notification {
        val launchIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
            ),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val pushClipIntent = PendingIntent.getActivity(
            this,
            1,
            Intent(this, ClipboardTrampolineActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_BRIDGE)
            .setSmallIcon(R.drawable.ic_stat_continuity)
            .setColor(0xFFF0788D.toInt())
            .setContentTitle("Continuity")
            .setContentText(content)
            .setContentIntent(launchIntent)
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .addAction(0, "Send Clipboard", pushClipIntent)
            .build()
    }

    companion object {
        const val CHANNEL_BRIDGE = "continuity_bridge_link"
        const val CHANNEL_ALERTS = "continuity_bridge_alerts"
        const val NOTIFICATION_ID = 1001
        const val HOTSPOT_PROMPT_ID = 1003
        const val SHIZUKU_ALERT_ID = 1002
        const val ACTION_STOP = "dev.continuitybridge.action.STOP"
        const val ACTION_PUSH_CLIPBOARD = "dev.continuitybridge.action.PUSH_CLIPBOARD"
        const val ACTION_OPEN_HOTSPOT_SETTINGS = "dev.continuitybridge.action.OPEN_HOTSPOT_SETTINGS"

        fun ensureNotificationChannels(context: Context) {
            val nm = context.getSystemService(NotificationManager::class.java) ?: return
            val bridgeChannel = NotificationChannel(
                CHANNEL_BRIDGE,
                context.getString(R.string.channel_bridge_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = context.getString(R.string.channel_bridge_desc)
                setShowBadge(false)
            }
            val alertChannel = NotificationChannel(
                CHANNEL_ALERTS,
                context.getString(R.string.channel_alerts_name),
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = context.getString(R.string.channel_alerts_desc)
            }
            nm.createNotificationChannels(listOf(bridgeChannel, alertChannel))
        }

        fun postHotspotRequestNotification(context: Context, turningOn: Boolean) {
            ensureNotificationChannels(context)
            val intent = Intent("android.settings.TETHER_SETTINGS").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val pi = PendingIntent.getActivity(
                context,
                3,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val title = if (turningOn) "Mac requested Hotspot" else "Turn off Hotspot"
            val body = if (turningOn) {
                "Tap to flip Mobile Hotspot ON — your Mac will join automatically."
            } else {
                "Tap to turn off Mobile Hotspot and save battery."
            }
            val notification = NotificationCompat.Builder(context, CHANNEL_ALERTS)
                .setSmallIcon(R.drawable.ic_stat_continuity)
                .setColor(0xFFF0788D.toInt())
                .setContentTitle(title)
                .setContentText(body)
                .setContentIntent(pi)
                .setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .addAction(0, "Open Hotspot", pi)
                .build()
            context.getSystemService(NotificationManager::class.java)
                ?.notify(HOTSPOT_PROMPT_ID, notification)
        }

        fun postShizukuRecoveryNotification(context: Context) {
            // Shizuku is optional — never spam recovery notifications for users who don't use it.
        }
    }
}
