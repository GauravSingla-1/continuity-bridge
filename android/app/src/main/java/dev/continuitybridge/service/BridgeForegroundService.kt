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
import android.os.IBinder
import androidx.core.app.NotificationCompat
import dev.continuitybridge.ContinuityBridgeApp
import dev.continuitybridge.R
import dev.continuitybridge.core.BleLinkState
import dev.continuitybridge.ui.MainActivity

/**
 * Low-priority `connectedDevice` foreground service hosting the always-on BLE GATT control plane.
 * Uses pure broadcast/callback events (battery change, GATT callbacks, IClipboard) — zero polling loops.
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

    override fun onCreate() {
        super.onCreate()
        ensureNotificationChannels(this)
        startForeground(
            NOTIFICATION_ID,
            buildStatusNotification("Ready for Mac link over BLE"),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
        )
        registerReceiver(batteryReceiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        (application as? ContinuityBridgeApp)?.startBridgeLink()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            (application as? ContinuityBridgeApp)?.stopBridgeLink()
            stopSelf()
            return START_NOT_STICKY
        }
        val app = application as? ContinuityBridgeApp
        val state = app?.uiState?.value
        val subtitle = when (state?.linkState) {
            BleLinkState.CONNECTED -> "Linked to ${state.peerName ?: "Mac"} · Encrypted BLE"
            BleLinkState.ADVERTISING -> "Advertising · Waiting for Mac"
            else -> "Standby · Zero polling"
        }
        getSystemService(NotificationManager::class.java)
            ?.notify(NOTIFICATION_ID, buildStatusNotification(subtitle))
        return START_STICKY
    }

    override fun onDestroy() {
        runCatching { unregisterReceiver(batteryReceiver) }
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
        return NotificationCompat.Builder(this, CHANNEL_BRIDGE)
            .setSmallIcon(R.drawable.ic_launcher)
            .setContentTitle("ContinuityBridge")
            .setContentText(content)
            .setContentIntent(launchIntent)
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .build()
    }

    companion object {
        const val CHANNEL_BRIDGE = "continuity_bridge_link"
        const val CHANNEL_ALERTS = "continuity_bridge_alerts"
        const val NOTIFICATION_ID = 1001
        const val SHIZUKU_ALERT_ID = 1002
        const val ACTION_STOP = "dev.continuitybridge.action.STOP"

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
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = context.getString(R.string.channel_alerts_desc)
            }
            nm.createNotificationChannels(listOf(bridgeChannel, alertChannel))
        }

        fun postShizukuRecoveryNotification(context: Context) {
            ensureNotificationChannels(context)
            val openShizukuIntent = context.packageManager
                .getLaunchIntentForPackage("moe.shizuku.privileged.api")
                ?: Intent(context, MainActivity::class.java)
            val pi = PendingIntent.getActivity(
                context,
                2,
                openShizukuIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val notification = NotificationCompat.Builder(context, CHANNEL_ALERTS)
                .setSmallIcon(R.drawable.ic_launcher)
                .setContentTitle("Restart Shizuku to restore Hotspot & Clipboard")
                .setContentText("Tap to open Shizuku and re-enable Wireless Debugging after reboot.")
                .setContentIntent(pi)
                .setAutoCancel(true)
                .addAction(0, "Open Shizuku", pi)
                .build()
            context.getSystemService(NotificationManager::class.java)
                ?.notify(SHIZUKU_ALERT_ID, notification)
        }
    }
}
