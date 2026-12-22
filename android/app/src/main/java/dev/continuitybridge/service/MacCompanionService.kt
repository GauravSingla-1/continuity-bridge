package dev.continuitybridge.service

import android.companion.AssociationInfo
import android.companion.CompanionDeviceService
import android.content.Intent
import android.util.Log
import dev.continuitybridge.ContinuityBridgeApp

/**
 * CompanionDeviceService enabling Android to resolve rotating Mac BLE RPAs
 * and wake the ContinuityBridge control plane reliably without polling.
 */
class MacCompanionService : CompanionDeviceService() {

    @Suppress("OVERRIDE_DEPRECATION", "DEPRECATION")
    override fun onDeviceAppeared(associationInfo: AssociationInfo) {
        super.onDeviceAppeared(associationInfo)
        Log.i(TAG, "Companion Mac appeared: ${associationInfo.displayName}")
        val intent = Intent(this, BridgeForegroundService::class.java)
        runCatching { startForegroundService(intent) }
        (application as? ContinuityBridgeApp)?.startBridgeLink()
    }

    @Suppress("OVERRIDE_DEPRECATION", "DEPRECATION")
    override fun onDeviceDisappeared(associationInfo: AssociationInfo) {
        super.onDeviceDisappeared(associationInfo)
        Log.i(TAG, "Companion Mac disappeared: ${associationInfo.displayName}")
    }

    companion object {
        private const val TAG = "MacCompanionService"
    }
}
