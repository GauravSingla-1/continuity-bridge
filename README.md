# ContinuityBridge

A single, open-source, **zero-extra-app Android ↔ macOS continuity daemon** bringing Apple-style **Instant Hotspot**, **Universal Clipboard**, **2FA OTP Autofill**, and **Encrypted LAN File Handoff** to non-rooted Android phones (API 33+) and SIP-enabled Macs (macOS 14+).

> **No extra apps required:** Works standalone out of the box — **no Shizuku required**, no root, no SIP disable. Always-on **encrypted Bluetooth LE** keeps Instant Hotspot, Clipboard, and 2FA working **even with zero Wi-Fi**, while automatic **local Wi-Fi (Bonjour/NSD + UDP)** adds an instant zero-pairing fast lane whenever both devices share a network.

---

## Monorepo Layout
```text
continuity-bridge/
├── protocol/ble_spec.md          # Canonical GATT UUIDs, 6-byte framing, TLV tags, Apple Vendor IE
├── android/                      # Kotlin 2.2, Jetpack Compose, minSdk 33, targetSdk 36
├── macos/                        # Swift 6, SwiftPM, macOS 14+ (ContinuityBridgeCore + MenuBar app + CLI)
├── scripts/                      # One-command macOS & all-in-one installers
└── docs/architecture.md          # System diagram, battery budget, security model
```

---

## Quick Setup (Zero Extra Apps)

### 1. macOS (SIP Enabled, macOS 14+)
```bash
git clone https://github.com/GauravSingla-1/continuity-bridge.git
cd continuity-bridge
./scripts/install-macos.sh
```
This builds `ContinuityBridge` (Swift 6 release — works on both full Xcode and standalone CommandLineTools), creates `/Applications/ContinuityBridge.app` (`LSUIElement = true`), signs it with Bluetooth + Location entitlements, installs the `continuity-bridge` CLI into `/usr/local/bin`, and launches it in your menu bar.
- Approve macOS **Bluetooth** and **Location Services** prompts (Location is required on macOS 14+ for `CoreWLAN` Wi-Fi SSID access).

### 2. Android (Samsung Galaxy / Pixel, Android 13–17)
Install BOTH Mac & Android and activate ContinuityBridge's built-in silent UID 2000 engine (**zero extra apps — no Shizuku needed!**) in one command:
```bash
./scripts/install-all.sh
```
Or install manually:
```bash
cd android && ./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
../scripts/start-phone-bridge.sh
```

What `./scripts/start-phone-bridge.sh` sets up automatically (zero manual taps):
- Grants Bluetooth, Notification, Unrestricted Battery, Notification Listener (`OtpNotificationListener`), and Android 15–17 `RECEIVE_SENSITIVE_NOTIFICATIONS` (for unredacted 2FA SMS OTPs).
- Starts ContinuityBridge's own built-in `ShellBridgeMain` daemon as UID 2000 (`com.android.shell`) over an authenticated `127.0.0.1` loopback socket (256-bit CSPRNG token delivered via kernel-gated `INTERACT_ACROSS_USERS_FULL` `ContentProvider`).
- Enables **100% silent, locked-screen Instant Hotspot** (`TetheringManager` + **Apple 802.11 Vendor IE `0xDD`** verified on Samsung Galaxy S25 Ultra / OneUI 9.0 / Android 17) and **background two-way Universal Clipboard** with zero Settings popups and zero third-party apps.
- Pair your Mac & phone once in **Bluetooth Settings** so Instant Hotspot, Clipboard, and 2FA work anywhere with **zero Wi-Fi**.
- Tap **Share → Continuity** from Gallery, Chrome, or Files to beam photos/files (> 4 KB) straight into Mac `~/Downloads` over ephemeral AES-256-GCM LAN transfer.

> **Tip for Mac developers:** If you have a local code-signing certificate in Keychain (e.g., `Apple Development` or a self-signed `ContinuityBridge` cert), `./scripts/install-macos.sh` automatically uses it so macOS preserves Bluetooth & Location permissions across rebuilds.

---

## CLI & SketchyBar Integration
```bash
continuity-bridge status        # Live JSON (transport, ble_link, wifi_link, battery, hotspot, etc.)
continuity-bridge hotspot on
continuity-bridge hotspot off
continuity-bridge rescan
continuity-bridge ping
```

---

## Running Unit Tests

### Android (JUnit 4)
```bash
cd android
./gradlew testDebugUnitTest
```
Covers `PacketChunkerTest`, `TlvCodecAndCryptoTest` (incl. 200-cycle crypto/TLV/chunker stress), `DedupeCacheTest`, `OtpExtractorTest`, `HotspotConfigTest`, and `LanTransferServerTest`.

### macOS (Swift Testing — works on both Xcode and standalone CommandLineTools)
```bash
cd macos
swift test
```
Covers `PacketChunkerTests` (incl. 150-cycle multi-MTU + empty control frame tests), `HotspotStateMachineTests` (incl. manual-off suppression & stale-callback guards), and `TlvAndCryptoTests` (incl. 200-cycle AES-256-GCM + `LAN_KEY` TLV stress).
