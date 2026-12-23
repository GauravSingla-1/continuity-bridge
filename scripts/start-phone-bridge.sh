#!/usr/bin/env bash
set -euo pipefail

# Starts ContinuityBridge's built-in UID 2000 (shell) silent background daemon on the connected Android phone.
# Zero extra third-party apps (no Shizuku needed!).
PKG="${1:-}"
SERIAL="${ADB_SERIAL:-$(adb devices | awk 'NR>1 && $2=="device" {print $1; exit}')}"

if [ -z "${SERIAL}" ]; then
  echo "✗ No authorized Android device connected to adb."
  exit 1
fi

if [ -z "${PKG}" ]; then
  if [ -n "$(adb -s "${SERIAL}" shell pm path dev.continuitybridge 2>/dev/null | tr -d '\r')" ]; then
    PKG="dev.continuitybridge"
  else
    PKG="dev.continuitybridge.debug"
  fi
fi

APK_PATH="$(adb -s "${SERIAL}" shell pm path "${PKG}" | tr -d '\r' | sed 's/^package://' | head -n 1)"
if [ -z "${APK_PATH}" ]; then
  echo "✗ Package ${PKG} is not installed on ${SERIAL}."
  exit 1
fi

echo "▸ Configuring permissions on ${SERIAL} (zero manual taps needed)..."
adb -s "${SERIAL}" shell pm grant "${PKG}" android.permission.BLUETOOTH_ADVERTISE >/dev/null 2>&1 || true
adb -s "${SERIAL}" shell pm grant "${PKG}" android.permission.BLUETOOTH_CONNECT >/dev/null 2>&1 || true
adb -s "${SERIAL}" shell pm grant "${PKG}" android.permission.BLUETOOTH_SCAN >/dev/null 2>&1 || true
adb -s "${SERIAL}" shell pm grant "${PKG}" android.permission.POST_NOTIFICATIONS >/dev/null 2>&1 || true
adb -s "${SERIAL}" shell dumpsys deviceidle whitelist +"${PKG}" >/dev/null 2>&1 || true
adb -s "${SERIAL}" shell cmd notification allow_listener "${PKG}/dev.continuitybridge.sync.OtpNotificationListener" >/dev/null 2>&1 || true
adb -s "${SERIAL}" shell appops set "${PKG}" RECEIVE_SENSITIVE_NOTIFICATIONS allow >/dev/null 2>&1 || true

echo "▸ Starting ContinuityBridge built-in silent UID 2000 daemon..."
# Stop any prior instance cleanly
adb -s "${SERIAL}" shell "pkill -f dev.continuitybridge.daemon.ShellBridgeMain || true" >/dev/null 2>&1 || true
sleep 0.4

# Launch detached background app_process using the app's own APK (zero extra APKs!)
adb -s "${SERIAL}" shell "setsid app_process -Djava.class.path='${APK_PATH}' /system/bin dev.continuitybridge.daemon.ShellBridgeMain </dev/null >/dev/null 2>&1 &"
sleep 1

if adb -s "${SERIAL}" shell "ps -A | grep -F app_process" | grep -q "shell"; then
  echo "✓ Silent background engine running as UID 2000 on ${SERIAL}!"
else
  echo "⚠ Background engine process check inconclusive — inspect logcat -s ShellBridgeDaemon PrivilegedBridge."
fi
