package dev.continuitybridge.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

/**
 * Automatically resumes the background BLE + Wi-Fi Continuity link after reboot or app upgrade
 * so users never have to re-open the app manually.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED ||
            intent.action == Intent.ACTION_MY_PACKAGE_REPLACED
        ) {
            runCatching {
                context.startForegroundService(Intent(context, BridgeForegroundService::class.java))
            }.onFailure { err ->
                Log.w("BootReceiver", "Deferred foreground start on ${intent.action}: ${err.message}")
            }
        }
    }
}
