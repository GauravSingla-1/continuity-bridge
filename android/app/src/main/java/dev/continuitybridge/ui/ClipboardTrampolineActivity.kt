package dev.continuitybridge.ui

import android.app.Activity
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import dev.continuitybridge.ContinuityBridgeApp

/**
 * Invisible 80ms focus trampoline so tapping "Send Clipboard" in the notification shade
 * cleanly satisfies Android 10-17's window-focus requirement for reading `ClipboardManager`,
 * beams the current clip to Mac, and exits without leaving the user's current app.
 */
class ClipboardTrampolineActivity : Activity() {
    private var handled = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Handler(Looper.getMainLooper()).postDelayed({
            if (!handled) finishQuietly()
        }, 600L)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && !handled) {
            handled = true
            (application as? ContinuityBridgeApp)?.pushClipboardNow(forceResend = true)
            finishQuietly()
        }
    }

    private fun finishQuietly() {
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }
}
