<p align="center">
  <img src="docs/assets/app-icon.png" width="108" height="108" alt="ContinuityBridge icon" />
</p>

<h1 align="center">Continuity</h1>

<p align="center">
  <strong>Apple-style Instant Hotspot, Universal Clipboard, Live Notification Mirroring, MacBook Notch Pill, 2FA SMS autofill, and local file handoff between Android and macOS.</strong><br/>
  No root, no SIP disable, no cloud relay, and no extra helper apps like Shizuku.
</p>

<p align="center">
  <a href="https://github.com/GauravSingla-1/continuity-bridge/releases/latest"><img src="https://img.shields.io/badge/Download-macOS%20%26%20Android-2CE584?style=flat&logo=github&logoColor=11151A" alt="Download Latest Release" /></a>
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

![Continuity macOS menu bar popover showing Linked smoked-rose view and Beaming Instant Hotspot with live file transfer](docs/screenshots/macos-menubar.png)

### MacBook Notch Pill

![Continuity MacBook Notch Pill blooming for mirrored WhatsApp messages and 1-tap 2FA verification codes](docs/screenshots/macos-notch.png)

### Continuity Hub Window (Notifications, Clipboard & Transfers)

![Continuity macOS Hub window showing live mirrored Android notifications, 2FA codes, and encrypted local LAN file transfers](docs/screenshots/macos-hub.png)

### Android Companion

![Continuity Android companion app showing Linked MacBook battery gauge, file handoff, clipboard bridge, and settings](docs/screenshots/android-app.png)

---

## What it does

- **Instant Hotspot (works offline, screen locked):** Flip your phone's hotspot on and join it from the Mac menu bar over Bluetooth LE, even when there is no Wi-Fi around (automatically wakes Mac Wi-Fi when turned off). Injects Apple's `0xDD` hotspot vendor IE when supported by the phone's Wi-Fi driver, and cleanly returns your Mac to home Wi-Fi when you turn it off.
- **Live Android → Mac Notification Mirroring + Continuity Hub:** Mirror phone notifications (WhatsApp, SMS, Slack, Gmail, and more) directly to your MacBook in real time—complete with an openable **Continuity Hub** window to browse, filter, search, copy, and dismiss notifications, clipboard history, and file transfers.
- **MacBook Notch Pill:** Non-intrusive hardware-aware HUD blooming smoothly out of the MacBook notch for incoming 2FA codes (`⌘V`), mirrored messages (`Open`), clipboard syncs, and active file beams (automatically suppressed when the menu popover or Hub window is already open).
- **Universal Clipboard:** Copy text or links on your Mac and paste them on your phone, and vice versa. Uses SHA-256 content deduplication with a 5-second TTL so it never gets stuck in an echo loop.
- **2FA SMS OTP forwarding:** Incoming verification codes on your phone are extracted locally and copied straight to your Mac clipboard with a native notch banner, ready for `Cmd+V`.
- **Fast local file handoff:** Share any photo or file from Android's system Share sheet (`Share -> Continuity`) or inside the app. Payloads over 4 KB spin up a one-time AES-256-GCM HTTP server on local Wi-Fi or your hotspot subnet, verify SHA-256 on arrival, drop the file into `~/Downloads`, and shut the server down immediately.
- **3-Step Guided Onboarding & Smart Radio Validation:** Guided Android first-run setup with live Bluetooth/Wi-Fi readiness validation so both Mac and phone always show exact actionable prompts when Bluetooth or Wi-Fi is switched off.

---

## Download & Install

### Option 1: Direct downloads (no terminal required)

| Platform | Direct Download | How to install |
| :--- | :--- | :--- |
| **macOS** (14+, Apple Silicon) | **[Download ContinuityBridge-macOS.dmg](https://github.com/GauravSingla-1/continuity-bridge/releases/latest/download/ContinuityBridge-macOS.dmg)** · [`.zip` + CLI](https://github.com/GauravSingla-1/continuity-bridge/releases/latest/download/ContinuityBridge-macOS.zip) | Open the `.dmg`, drag **ContinuityBridge** to **Applications**, and launch it. On first launch of an indie build without Apple notarization, **Right-click → Open** (or **System Settings → Privacy & Security → Open Anyway**) once. |
| **Android** (13+) | **[Download ContinuityBridge-Android.apk](https://github.com/GauravSingla-1/continuity-bridge/releases/latest/download/ContinuityBridge-Android.apk)** | Download on your phone, tap the APK to install, and approve the single **Nearby devices** prompt. |

Pair your Mac and phone once in **Bluetooth Settings**, and they will link automatically over Bluetooth LE and local Wi-Fi.

- **Minimal one-time prompts:** macOS only asks for **Bluetooth** and **Local Network** on first launch — Location (only used if you enable *Auto-Join Hotspot*) and Notifications stay out of your way until you actually need them. Android asks for a single **Nearby devices** permission on launch, and only opens 2FA Notification access if you toggle *2FA Auto-Fill* on.
- **Permissions survive updates:** Every official release is signed with a persistent release signing identity on both macOS and Android, so installing future `.dmg` or `.apk` updates on top keeps your permissions without re-prompting or uninstalling.
- **Optional — unlock silent locked-screen Instant Hotspot & background Phone → Mac clipboard:** Stock Android restricts apps from flipping Mobile Hotspot or reading the clipboard while in the background. Connect your phone over USB or Wireless Debugging and run one command to start ContinuityBridge's built-in background shell helper (no third-party app like Shizuku needed):
  ```bash
  ./scripts/start-phone-bridge.sh
  ```

---

### Option 2: Build from source / all-in-one CLI setup

If you prefer building locally (works with Xcode or standalone macOS Command Line Tools, no SIP disable) and activating the silent Android background engine in one shot:

```bash
git clone https://github.com/GauravSingla-1/continuity-bridge.git
cd continuity-bridge
./scripts/install-all.sh
```

Or install only the macOS app from source:

```bash
./scripts/install-macos.sh
```
This builds `ContinuityBridge` in release mode, creates a dedicated one-time local signing keychain (`~/Library/Keychains/continuity-bridge.keychain-db`, leaving your personal login Keychain untouched) so future `git pull && ./scripts/install-macos.sh` updates keep all macOS permissions without re-prompting, packages `/Applications/ContinuityBridge.app` (`LSUIElement = true`), installs the `continuity-bridge` CLI, and opens it in your menu bar.

All downloads are also listed on the [GitHub Releases](https://github.com/GauravSingla-1/continuity-bridge/releases/latest) page.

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
- **Updating without losing permissions:** Official `ContinuityBridge-macOS.dmg` and `ContinuityBridge-Android.apk` releases are signed with persistent CI release certificates so downloading newer versions keeps your macOS and Android permissions intact. If you build locally from source instead, `./scripts/install-macos.sh` automatically creates and reuses a dedicated local signing keychain (`~/Library/Keychains/continuity-bridge.keychain-db`, or uses your existing Apple Developer cert if present) so `git pull && ./scripts/install-macos.sh` keeps your approvals permanently too. Note that direct `.dmg` builds are not notarized by Apple ($99/yr Developer Program), so macOS asks for a one-time **Right-click → Open** (or *Open Anyway*) when launching a freshly downloaded build.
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
