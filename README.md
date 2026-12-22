# ContinuityBridge

A single, open-source, **BLE-first Android ↔ macOS continuity daemon** bringing Apple-style **Instant Hotspot**, **Universal Clipboard**, **2FA OTP Autofill**, and **On-Demand File Transfer** to non-rooted Android phones (API 33+) and SIP-enabled Macs (macOS 14+).

> **Target battery impact:** < 1–2% per day. BLE is the always-on encrypted control plane; Wi-Fi/LAN spins up only for payloads > 4 KB and tears down immediately.

---

## Monorepo Layout
```text
continuity-bridge/
├── protocol/ble_spec.md          # Canonical GATT UUIDs, 6-byte framing, TLV tags, Apple Vendor IE
├── android/                      # Kotlin 2.2, Jetpack Compose, minSdk 33, targetSdk 36, Shizuku UID 2000
├── macos/                        # Swift 6, SwiftPM, macOS 14+ (ContinuityBridgeCore + MenuBar app + CLI)
└── docs/architecture.md          # System diagram, battery budget, security model
```

---

## Android Setup (No Root)
1. **Install Shizuku** on your Android phone (Pixel / Samsung, Android 13+).
2. Enable **Developer Options → Wireless Debugging**.
3. Open **Shizuku → Pairing → Start via Wireless Debugging** and pair with the 6-digit code.
4. Build & install ContinuityBridge:
   ```bash
   cd android
   ./gradlew assembleDebug
   adb install -r app/build/outputs/apk/debug/app-debug.apk
   ```
5. Inside ContinuityBridge:
   - Grant **Bluetooth & Notifications** permissions.
   - Tap the **Finish Setup** pill (top-right sliders icon) and complete the 3 guided steps:
     1. **Shizuku Access** → Grant
     2. **2FA Code Access** → Allow notification access
     3. **Unrestricted Battery** → Disable Samsung OneUI Deep Sleep / battery optimization
   - Tap the **QR icon** to pair with your Mac.

> **Samsung Galaxy (OneUI 6/7/8) Note:** ContinuityBridge uses a 4-tier hotspot activation cascade (`TetheringManager` → `WifiManager.startTetheredHotspot` → Samsung `SemWifiManager` → `ConnectivityManager`). If a carrier/driver strips the Apple `0xDD` Vendor IE, Instant Hotspot still triggers and auto-joins on Mac automatically.
> **After reboot:** Wireless Debugging turns off automatically on Android; ContinuityBridge posts a single actionable notification to relaunch Shizuku.

---

## macOS Setup (SIP Enabled, macOS 14+)
### One-Command Install (Recommended)
```bash
git clone https://github.com/GauravSingla-1/continuity-bridge.git
cd continuity-bridge
./scripts/install-macos.sh
```
This compiles `ContinuityBridge` (Swift 6 release), creates `/Applications/ContinuityBridge.app` (`LSUIElement = true`), signs it with Bluetooth + Location entitlements, installs the `continuity-bridge` CLI into `/usr/local/bin`, and launches it in your menu bar.

### Manual Build & Test
```bash
cd macos
swift test
swift build -c release
```

### Signing & Entitlements
1. Wrap the release binary inside `ContinuityBridge.app/Contents/MacOS/ContinuityBridge` with `macos/Info.plist` (`LSUIElement = true`, no Dock icon).
2. Sign with the included entitlements (`macos/ContinuityBridge.entitlements`):
   ```bash
   codesign --force --options runtime \
     --entitlements ContinuityBridge.entitlements \
     --sign "Developer ID Application: YOUR NAME" \
     ContinuityBridge.app
   ```
   Key entitlements:
   - `com.apple.security.device.bluetooth`
   - `com.apple.security.network.client`
   - `com.apple.security.personal-information.location`
3. **Important macOS 14+ Location Note:** Apple requires Location Services permission for `CoreWLAN` (`interface.ssid()`) to read the current Wi-Fi network name. Grant Location access in **System Settings → Privacy & Security → Location Services** so offline auto-hotspot detection works reliably.
4. **Auto-start at Login:** Click **Settings → Open at Login** inside the menu bar popover (`SMAppService.mainApp`).

### CLI & SketchyBar Integration
```bash
continuity-bridge hotspot on
continuity-bridge hotspot off
continuity-bridge hotspot status   # JSON output for SketchyBar / scripts
continuity-bridge ping
```

---

## Running Unit Tests
### Android (JUnit 4)
```bash
cd android
./gradlew testDebugUnitTest
```
Covers:
- `PacketChunkerTest` — single/multi-chunk, out-of-order reassembly, MTU 512/185/64, 5s timeout eviction, 4 KB LAN escalation threshold, malformed frames.
- `TlvCodecAndCryptoTest` — binary TLV round-trip, truncation guards, AES-256-GCM encryption/decryption & tamper detection, QR URI format.
- `DedupeCacheTest` — `source_device_id` echo suppression, SHA-256 hit within 5s TTL, expiry.
- `OtpExtractorTest` — 20+ real SMS/2FA formats and false-positive rejection (currency, phone numbers, dates, order numbers, years).
- `HotspotConfigTest` — canonical Apple Vendor IE bytes (`0xDD`, `00:17:F2:06:01:01:03:01:00:00`) and GATT UUID prefix check.

### macOS (XCTest)
```bash
cd macos
swift test
```
Covers:
- `PacketChunkerTests`
- `HotspotStateMachineTests`
- `TlvAndCryptoTests`

---

## Hardware Verification Checklist
- [ ] **Phase 1 — BLE Link & Instant Hotspot:** Pair Android ↔ Mac via Bluetooth; confirm encrypted GATT link in both UIs; disconnect Mac Wi-Fi and verify 5s debounce triggers `CMD_HOTSPOT_ON`; verify macOS displays the native chain-link Personal Hotspot icon (Apple IE `0xDD`) and auto-joins.
- [ ] **Phase 2 — Universal Clipboard & 2FA OTP:** Copy text/URL on Android → appears on Mac with no echo back; copy on Mac → appears on Android via Shizuku `IClipboard` while app is backgrounded; send test SMS `"Your verification code is 482910"` → Mac copies `482910` and shows native banner.
- [ ] **Phase 3 — Ephemeral LAN Transfer (> 4 KB):** Share an image > 4 KB via Air Send on Android → verify `LAN_HANDOFF_REQ` over BLE, AES-256-GCM fetch, SHA-256 match, file saved to `~/Downloads`, and ephemeral server immediately closed.
- [ ] **Phase 4 — Hardening:** Reboot Android → confirm single actionable Shizuku restart notification; test Mac display sleep/wake pauses `PasteboardMonitor`; verify `continuity-bridge hotspot status` returns JSON.
