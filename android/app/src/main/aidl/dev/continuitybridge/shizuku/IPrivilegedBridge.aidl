package dev.continuitybridge.shizuku;

import dev.continuitybridge.shizuku.HotspotCredentials;
import dev.continuitybridge.shizuku.IClipboardCallback;

interface IPrivilegedBridge {
    void destroy() = 16777114;

    boolean ping() = 1;
    boolean setAppleHotspotVendorElement(boolean enabled, long shutdownTimeoutMs) = 2;
    boolean startHotspot() = 3;
    boolean stopHotspot() = 4;
    boolean isHotspotActive() = 5;
    HotspotCredentials getHotspotCredentials() = 6;

    void registerClipboardListener(IClipboardCallback callback) = 7;
    void unregisterClipboardListener() = 8;
    void setPrimaryClip(String text) = 9;
}
