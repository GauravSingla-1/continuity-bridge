# ContinuityBridge Architecture

## Overview
ContinuityBridge implements Apple-style Continuity features between Android (no root, API 33+) and macOS (SIP enabled, macOS 14+) using a **dual-plane architecture**:

```mermaid
flowchart LR
    subgraph Android["Android (Pixel / Samsung, API 33+)"]
        UI["Jetpack Compose UI\n(Vivid Obsidian)"]
        FGS["BridgeForegroundService\n(connectedDevice)"]
        CDM["MacCompanionService\n(RPA presence wakeup)"]
        GATT["GattServerManager\n(MITM Encrypted)"]
        SZ["Shizuku UserService\n(UID 2000 + HiddenApiBypass)"]
        AP["SoftApConfiguration\n+ Apple IE 0xDD"]
        CB["IClipboard Hook"]
        OTP["OtpNotificationListener"]
        LAN_S["LanTransferServer\n(Ephemeral AES-GCM)"]
    end

    subgraph macOS["macOS 14+ (SIP Enabled)"]
        MBA["MenuBarExtra\n(LSUIElement=true)"]
        CLI["continuity-bridge CLI\n(Unix Socket / SketchyBar)"]
        CEN["CBCentralManager\n(State Restoration)"]
        WLAN["CWWiFiClient Delegate\n(Zero Polling)"]
        PB["PasteboardMonitor\n(Pauses on Display Sleep)"]
        NOTIF["UNUserNotificationCenter"]
        LAN_C["LanTransferClient"]
    end

    GATT <-->|"Bonded Encrypted BLE\n(≤ 4 KB, MTU-Chunked)"| CEN
    LAN_S <-->|"On-Demand Local HTTP\n+ AES-256-GCM (> 4 KB)"| LAN_C
    FGS --> GATT
    CDM --> FGS
    SZ --> AP
    SZ --> CB
    OTP --> GATT
    CB --> GATT
    WLAN --> MBA
    CLI --> MBA
    CEN --> PB
    CEN --> NOTIF
    UI --> FGS
```

## Battery Budget (< 1–2% Daily Impact)
1. **No polling sockets or mDNS beacons:** BLE GATT uses `ADVERTISE_MODE_LOW_POWER` on Android and hardware-offloaded scan filtering on macOS.
2. **Android Doze Survival:** `CompanionDeviceService` with `REQUEST_OBSERVE_COMPANION_DEVICE_PRESENCE` resolves rotating BLE RPAs at the Bluetooth controller level and wakes the `connectedDevice` foreground service only when the bonded Mac is in range.
3. **Display-sleep pause on macOS:** `PasteboardMonitor` unschedules its 500ms `changeCount` check on `NSWorkspace.screensDidSleepNotification` and resumes on `screensDidWakeNotification`.
4. **Ephemeral Data Plane:** `LanTransferServer` opens a TCP listener only when a payload exceeds 4,096 bytes and tears down immediately after the single GET request, upon `LAN_HANDOFF_DONE`, or after a 30-second idle timeout.

## Security Model
- **Link-layer authentication:** Every GATT characteristic (`CONTROL_CMD`, `CONTROL_EVENT`, `SYNC_TX`, `SYNC_RX`) and CCCD enforces `PERMISSION_READ_ENCRYPTED_MITM` / `PERMISSION_WRITE_ENCRYPTED_MITM`. Any write or read from a device with `bondState != BOND_BONDED` is rejected with `GATT_INSUFFICIENT_AUTHENTICATION`.
- **Pairing secret (32 bytes):** Generated via CSPRNG and encoded in the QR URI (`continuitybridge://pair?id=...&name=...&secret=...`). Used for optional AES-256-GCM framing over LAN transfers (`[nonce:12B][ciphertext+tag]`, `AAD = one_time_token`).
- **Constant-time token check:** `X-Continuity-Token` is validated via `MessageDigest.isEqual` and invalidated immediately after one fetch (`410 Gone` on replay).
- **Echo-loop prevention:** Both platforms record SHA-256 digests with a 5-second TTL **before** mutating the local clipboard or pasteboard and ignore any packet whose `source_device_id` matches the local device.

## OEM Compatibility Notes
- **Pixel / AOSP:** Uses `TetheringManager#startTethering` and `SoftApConfiguration.Builder#setVendorElements` directly via UID 2000.
- **Samsung OneUI:** Automatically falls back to `ConnectivityManager#startTethering` reflection if `TetheringManager` signature differs.
- **Post-reboot Shizuku:** Because Wireless Debugging resets on reboot, `BootReceiver` and `Shizuku.OnBinderDeadListener` surface a single actionable notification to relaunch Shizuku.
