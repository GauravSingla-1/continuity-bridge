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
import dev.continuitybridge.core.LinkTransport
import dev.continuitybridge.hotspot.HotspotController
import dev.continuitybridge.ui.ClipboardTrampolineActivity
import dev.continuitybridge.ui.MainActivity

/**
 * Low-priority foreground service hosting the always-on Wi-Fi + BLE Continuity link,
 * live battery updates, live Samsung Mobile Hotspot broadcast monitor, and 1-tap clipboard push.
 */
class BridgeForegroundService : Service() {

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
        try {
            startForeground(
                NOTIFICATION_ID,
                buildStatusNotification("Ready for Mac on Wi-Fi & Bluetooth"),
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
        (application as? ContinuityBridgeApp)?.startBridgeLink()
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
        val state = app?.uiState?.value
        val subtitle = when {
            state?.isConnected == true -> {
                val via = when (state.transport) {
                    LinkTransport.WIFI -> "Wi-Fi"
                    LinkTransport.BLE -> "Bluetooth"
                    LinkTransport.WIFI_AND_BLE -> "Wi-Fi + Bluetooth"
                    LinkTransport.NONE -> "Connected"
                }
                "Connected to ${state.peerName ?: "Mac"} · $via"
            }
            else -> "Ready · Open Continuity on your Mac"
        }
        getSystemService(NotificationManager::class.java)
            ?.notify(NOTIFICATION_ID, buildStatusNotification(subtitle))
        return START_STICKY
    }

    override fun onDestroy() {
        runCatching { unregisterReceiver(batteryReceiver) }
        runCatching { unregisterReceiver(wifiApStateReceiver) }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun buildStatusNotification(content: String): Notification {
        val launchIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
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
