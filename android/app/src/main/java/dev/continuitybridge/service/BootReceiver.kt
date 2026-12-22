package dev.continuitybridge.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import rikka.shizuku.Shizuku

/**
 * Surfaces a single actionable notification after reboot if Shizuku needs Wireless Debugging restart.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED ||
            intent.action == Intent.ACTION_MY_PACKAGE_REPLACED
        ) {
            if (!Shizuku.pingBinder()) {
                BridgeForegroundService.postShizukuRecoveryNotification(context)
            }
        }
    }
}
