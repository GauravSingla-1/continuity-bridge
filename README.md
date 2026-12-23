<p align="center">
  <img src="docs/assets/app-icon.png" width="108" height="108" alt="ContinuityBridge icon" />
</p>

<h1 align="center">ContinuityBridge</h1>

<p align="center">
  <strong>Apple-style Instant Hotspot, Universal Clipboard, 2FA SMS autofill, and local file handoff between Android and macOS.</strong><br/>
  No root, no SIP disable, no cloud relay, and no extra helper apps like Shizuku.
</p>

<p align="center">
  <a href="https://github.com/GauravSingla-1/continuity-bridge/actions/workflows/ci.yml"><img src="https://github.com/GauravSingla-1/continuity-bridge/actions/workflows/ci.yml/badge.svg" alt="Build and Test" /></a>
  <img src="https://img.shields.io/badge/macOS-14%2B-11151A?logo=apple&logoColor=white" alt="macOS 14+" />
  <img src="https://img.shields.io/badge/Android-13%2B-11151A?logo=android&logoColor=2CE584" alt="Android 13+" />
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-MIT-2CE584" alt="MIT License" /></a>
</p>

<br/>

I use a Samsung Galaxy alongside a MacBook every day. The only thing I genuinely missed from owning an iPhone was the quiet stuff: turning on my phone's hotspot from the Mac menu bar while the phone stays locked in my bag, pasting 2FA SMS codes with `Cmd+V`, and copying text between both devices without opening an app.

Most workarounds either required rooting the phone, keeping a third-party app like Shizuku running, or only worked when both devices were already on the same Wi-Fi (which defeats the point of Instant Hotspot). ContinuityBridge keeps an encrypted Bluetooth LE link active all the time and uses local Wi-Fi as a fast lane when both devices are on the same network.

---

## Screenshots

### macOS Menu Bar

![ContinuityBridge macOS menu bar app showing Linked activity view and Beaming Instant Hotspot](docs/screenshots/macos-menubar.png)

### Android Companion

![ContinuityBridge Android companion app showing Linked and Beaming Instant Hotspot states](docs/screenshots/android-app.png)

---

## What it does

- **Instant Hotspot (works offline, screen locked):** Flip your phone's hotspot on and join it from the Mac menu bar over Bluetooth LE, even when there is no Wi-Fi around. Injects Apple's `0xDD` hotspot vendor IE when supported by the phone's Wi-Fi driver, and cleanly returns your Mac to home Wi-Fi when you turn it off.
- **Universal Clipboard:** Copy text or links on your Mac and paste them on your phone, and vice versa. Uses SHA-256 content deduplication with a 5-second TTL so it never gets stuck in an echo loop.
- **2FA SMS OTP forwarding:** Incoming verification codes on your phone are extracted locally and copied straight to your Mac clipboard with a native macOS banner, ready for `Cmd+V`.
- **Fast local file handoff:** Share any photo or file from Android's system Share sheet (`Share -> Continuity`) or inside the app. Payloads over 4 KB spin up a one-time AES-256-GCM HTTP server on local Wi-Fi or your hotspot subnet, verify SHA-256 on arrival, drop the file into `~/Downloads`, and shut the server down immediately.

---

## Install

### Requirements
- **Mac:** macOS 14+ (works with SIP enabled; builds with either Xcode or standalone Command Line Tools).
- **Phone:** Android 13+ (tested heavily on Samsung Galaxy S25 Ultra / OneUI 9.0 / Android 17).
- **One-time USB or Wireless ADB** to start the built-in background shell daemon on Android.

### Option 1: Install both Mac and Android in one command
Connect your Android phone over USB (or Wireless Debugging) with `adb` available, then run:

```bash
git clone https://github.com/GauravSingla-1/continuity-bridge.git
cd continuity-bridge
./scripts/install-all.sh
```

### Option 2: Install separately

**macOS:**
```bash
./scripts/install-macos.sh
```
This builds `ContinuityBridge` in release mode, creates a dedicated one-time local signing keychain (`~/Library/Keychains/continuity-bridge.keychain-db`, leaving your personal login Keychain untouched) so future `git pull && ./scripts/install-macos.sh` updates keep all macOS permissions without re-prompting, packages `/Applications/ContinuityBridge.app` (`LSUIElement = true`), installs the `continuity-bridge` CLI, and opens it in your menu bar. Approve the macOS **Bluetooth**, **Location**, **Local Network**, and **Notifications** prompts once.

**Android:**
Download the latest prebuilt APK from [GitHub Releases](https://github.com/GauravSingla-1/continuity-bridge/releases/latest) (or build from source with `cd android && ./gradlew assembleDebug`), then run:

```bash
adb install -r ContinuityBridge-debug.apk
./scripts/start-phone-bridge.sh
```

Finally, pair your Mac and phone once in Bluetooth Settings so encrypted BLE works anywhere without Wi-Fi. After that, you shouldn't need to open either app again.

---

## How it works

1. **Encrypted BLE control plane:** Android runs a bonded MITM-encrypted GATT server (`7A3F0001-...`) with MTU-safe 6-byte framing and persisted CCCD subscriptions. macOS connects as a `CBCentralManager` and automatically recovers GATT handles on `didModifyServices` (needed on Samsung OneUI, where `mcfserver` updates the GATT database when SoftAP toggles).
2. **Built-in UID 2000 daemon (no Shizuku):** `start-phone-bridge.sh` launches `ShellBridgeMain` from ContinuityBridge's own APK via `app_process` under `com.android.shell`. It binds a loopback-only `127.0.0.1` socket protected by a 256-bit random token handed to the app through an `INTERACT_ACROSS_USERS_FULL`-gated `ContentProvider`. That gives silent `TetheringManager` SoftAP control, Apple `0xDD` vendor IE injection, and background `ClipboardManager` observation without installing any third-party app.
3. **Zero-config Wi-Fi fast lane:** When both devices share a Wi-Fi network (or the phone's hotspot subnet), Bonjour/NSD (`_continuitybridge._tcp`) and UDP discovery automatically establish a direct TCP link for low-latency transfers.
4. **Everything stays local:** There is no account, no server, and no telemetry. Clipboard and OTPs travel directly over bonded BLE or local LAN; files use a per-transfer AES-256-GCM key and a single-use token.

---

## CLI & SketchyBar

The macOS installer bundles a small Unix-socket CLI:

```bash
continuity-bridge status        # JSON status (transport, battery, hotspot, ssid, rssi)
continuity-bridge hotspot on
continuity-bridge hotspot off
continuity-bridge rescan
continuity-bridge ping
```

---

## Trade-offs and limitations

Being upfront about what requires workarounds on stock, unrooted OSes:

- **Re-running after a phone reboot:** Android stops `app_process` shell daemons on reboot, so you need to run `./scripts/start-phone-bridge.sh` (over USB or Wireless Debugging) once after restarting your phone to re-enable silent locked-screen hotspot and background clipboard reading.
- **Updating without losing macOS permissions:** `./scripts/install-macos.sh` automatically creates and reuses a dedicated local code-signing keychain (`~/Library/Keychains/continuity-bridge.keychain-db`, or uses your existing `Developer ID Application` / `Apple Development` cert if present), giving every rebuild the exact same Designated Requirement (`certificate leaf`) so pulling updates and re-running `./scripts/install-macos.sh` preserves Bluetooth, Location, Local Network, and Notification approvals permanently. Prebuilt CI zip downloads are signed ad-hoc unless `MACOS_CERT_P12_BASE64` is configured in GitHub Secrets, so building via `./scripts/install-macos.sh` is recommended for seamless updates.
- **Lock screen clipboard policy on Android 14+:** Android blocks background clipboard reads while the keyguard is locked. Copies from Mac still write to your phone while locked (ready the moment you unlock), and copies from Phone to Mac sync whenever the phone is unlocked.
- **OEM quirks:** Tested primarily on Samsung Galaxy S25 Ultra (OneUI 9.0 / Android 17). AOSP `TetheringManager`, `WifiManager.startTetheredHotspot`, Samsung `SemWifiManager`, and legacy `ConnectivityManager` fallbacks are all included, though carrier-locked hotspot plans can still block tethering at the OS level.

---

## Project layout & tests

```text
continuity-bridge/
├── android/     # Kotlin, Jetpack Compose, BLE GATT server, built-in shell daemon (minSdk 33)
├── macos/       # Swift 6, SwiftPM, CoreBluetooth, CoreWLAN, MenuBarExtra app & CLI (macOS 14+)
├── protocol/    # BLE GATT UUIDs, 6-byte chunk framing, TLV tags, Apple Vendor IE spec
├── scripts/     # macOS, Android daemon, and all-in-one install scripts
└── docs/        # Architecture notes and screenshots
```

Run the unit test suites locally:

```bash
# macOS (Swift Testing — works with standalone Command Line Tools or Xcode)
cd macos && swift test

# Android (JUnit 4)
cd android && ./gradlew testDebugUnitTest
```

---

## License

MIT. See [LICENSE](LICENSE).
