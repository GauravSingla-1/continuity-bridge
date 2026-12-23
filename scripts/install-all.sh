#!/usr/bin/env bash
set -euo pipefail

REPO_SLUG="GauravSingla-1/continuity-bridge"
REPO_URL="https://github.com/${REPO_SLUG}.git"
INSTALL_DIR="${HOME}/continuity-bridge"
APK_URL="https://github.com/${REPO_SLUG}/releases/latest/download/ContinuityBridge-Android.apk"
APK_FALLBACK_URL="https://github.com/${REPO_SLUG}/releases/latest/download/ContinuityBridge-debug.apk"
TMP_APK="/tmp/ContinuityBridge-Android.apk"

echo "━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━"
echo "  ContinuityBridge — Mac + Android All-in-One Setup"
echo "━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━"

# 1. Clone or update repository
if [ -d "${INSTALL_DIR}/.git" ]; then
  echo "▸ Updating ${INSTALL_DIR}..."
  git -C "${INSTALL_DIR}" pull --ff-only
else
  echo "▸ Cloning ${REPO_SLUG} to ${INSTALL_DIR}..."
  git clone --depth 1 "${REPO_URL}" "${INSTALL_DIR}"
fi

# 2. Build, sign & launch macOS menu bar app
echo ""
echo "▸ [1/2] Installing ContinuityBridge on this Mac..."
bash "${INSTALL_DIR}/scripts/install-macos.sh"

# 3. Ensure adb is available
echo ""
echo "▸ [2/2] Installing ContinuityBridge on your Samsung phone..."
if ! command -v adb >/dev/null 2>&1; then
  if command -v brew >/dev/null 2>&1; then
    echo "▸ Installing adb via Homebrew..."
    brew install android-platform-tools
  else
    echo "✗ 'adb' not found and Homebrew is not installed."
    echo "  Install Android Platform Tools from https://developer.android.com/tools/releases/platform-tools and re-run."
    exit 1
  fi
fi

# 4. Connect Samsung via Wireless Debugging (if no device already attached)
CONNECTED_COUNT="$(adb devices | awk 'NR>1 && $2=="device" {c++} END {print c+0}')"
if [ "${CONNECTED_COUNT}" -eq 0 ]; then
  echo ""
  echo "  On your Samsung: Settings → Developer options → Wireless debugging"
  read -r -p "  Already paired this Mac before? [y/N]: " ALREADY_PAIRED </dev/tty
  if [[ ! "${ALREADY_PAIRED}" =~ ^[Yy]$ ]]; then
    echo "  Tap 'Pair device with pairing code' on your phone:"
    read -r -p "  Pairing IP:Port (e.g. 192.168.1.42:37891): " PAIR_ADDR </dev/tty
    read -r -p "  6-digit Wi-Fi pairing code: " PAIR_CODE </dev/tty
    adb pair "${PAIR_ADDR}" "${PAIR_CODE}"
  fi
  echo "  Look at the main 'Wireless debugging' screen for IP address & Port:"
  read -r -p "  Connect IP:Port (e.g. 192.168.1.42:41235): " CONN_ADDR </dev/tty
  adb connect "${CONN_ADDR}"
fi

# 5. Fetch prebuilt APK from GitHub Releases (fallback to debug APK, gh artifact, or local Gradle)
echo "▸ Downloading prebuilt ContinuityBridge APK..."
if curl -fsSL "${APK_URL}" -o "${TMP_APK}" && [ -s "${TMP_APK}" ]; then
  APK_PATH="${TMP_APK}"
elif curl -fsSL "${APK_FALLBACK_URL}" -o "${TMP_APK}" && [ -s "${TMP_APK}" ]; then
  APK_PATH="${TMP_APK}"
elif command -v gh >/dev/null 2>&1 && gh run download -R "${REPO_SLUG}" -n ContinuityBridge-Android-APK -D /tmp/cb-apk >/dev/null 2>&1 && [ -f /tmp/cb-apk/ContinuityBridge-Android.apk ]; then
  APK_PATH="/tmp/cb-apk/ContinuityBridge-Android.apk"
else
  echo "▸ Prebuilt APK not published yet; building locally with Gradle..."
  (cd "${INSTALL_DIR}/android" && ./gradlew assembleRelease)
  APK_PATH="${INSTALL_DIR}/android/app/build/outputs/apk/release/app-release.apk"
fi

echo "▸ Installing APK onto Android phone..."
adb install -r "${APK_PATH}"

echo "▸ Activating ContinuityBridge built-in silent background engine (zero extra apps)..."
bash "${INSTALL_DIR}/scripts/start-phone-bridge.sh"

INSTALLED_PKG="dev.continuitybridge"
if [ -z "$(adb shell pm path dev.continuitybridge 2>/dev/null | tr -d '\r')" ]; then
  INSTALLED_PKG="dev.continuitybridge.debug"
fi

echo "▸ Launching Continuity on your phone..."
adb shell monkey -p "${INSTALLED_PKG}" -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1 || true

echo ""
echo "━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━"
echo "✓ ContinuityBridge is installed on BOTH Mac & Phone!"
echo "  Zero extra apps installed. Once Bluetooth-paired once,"
echo "  you never have to open either app again — Instant Hotspot,"
echo "  Universal Clipboard, and 2FA work silently in the background."
echo "━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━"
