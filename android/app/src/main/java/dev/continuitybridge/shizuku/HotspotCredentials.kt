package dev.continuitybridge.shizuku

import android.os.Parcelable
import kotlinx.parcelize.Parcelize

@Parcelize
data class HotspotCredentials(
    val ssid: String,
    val passphrase: String,
    val securityType: Int = 0,
    val appleVendorIeEnabled: Boolean = false
) : Parcelable
