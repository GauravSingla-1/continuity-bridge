#!/usr/bin/env bash
set -euo pipefail

# One-command macOS installer for ContinuityBridge (macOS 14+, SIP enabled)
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "$SCRIPT_DIR/.." && pwd)"
MACOS_DIR="$REPO_ROOT/macos"
APP_DIR="/Applications/ContinuityBridge.app"

echo "▸ Building ContinuityBridge for macOS..."
cd "$MACOS_DIR"
swift build -c release

BIN_DIR="$(swift build -c release --show-bin-path)"

echo "▸ Creating app bundle at $APP_DIR..."
rm -rf "$APP_DIR"
mkdir -p "$APP_DIR/Contents/MacOS" "$APP_DIR/Contents/Resources"
cp "$BIN_DIR/ContinuityBridge" "$APP_DIR/Contents/MacOS/ContinuityBridge"
cp "$MACOS_DIR/Info.plist" "$APP_DIR/Contents/Info.plist"
if [ -f "$MACOS_DIR/Resources/AppIcon.icns" ]; then
  cp "$MACOS_DIR/Resources/AppIcon.icns" "$APP_DIR/Contents/Resources/AppIcon.icns"
fi

echo "▸ Signing bundle with Bluetooth & Location entitlements..."
SIGN_IDENTITY="${CODESIGN_IDENTITY:-}"
if [ -z "$SIGN_IDENTITY" ]; then
  SIGN_IDENTITY="$(security find-identity -v -p codesigning 2>/dev/null | awk -F'"' '/Apple Development|ContinuityBridge/ {print $2; exit}' || true)"
fi
if [ -n "$SIGN_IDENTITY" ]; then
  echo "  Using persistent signing identity: $SIGN_IDENTITY (preserves macOS Bluetooth & Location permissions)"
  codesign --force --deep --sign "$SIGN_IDENTITY" \
    --entitlements "$MACOS_DIR/ContinuityBridge.entitlements" \
    "$APP_DIR"
else
  codesign --force --deep --sign - \
    --entitlements "$MACOS_DIR/ContinuityBridge.entitlements" \
    "$APP_DIR"
fi

echo "▸ Installing continuity-bridge CLI..."
if [ -f /usr/local/bin/continuity-bridge ] && cmp -s "$BIN_DIR/continuity-bridge" /usr/local/bin/continuity-bridge; then
  echo "  CLI already up to date at /usr/local/bin/continuity-bridge"
elif [ -w /usr/local/bin ] || [ -w /usr/local/bin/continuity-bridge ]; then
  mkdir -p /usr/local/bin
  cp "$BIN_DIR/continuity-bridge" /usr/local/bin/continuity-bridge
elif sudo -n true 2>/dev/null; then
  sudo mkdir -p /usr/local/bin
  sudo cp "$BIN_DIR/continuity-bridge" /usr/local/bin/continuity-bridge
elif [ -f /usr/local/bin/continuity-bridge ]; then
  echo "  Keeping existing /usr/local/bin/continuity-bridge (run with sudo to overwrite)"
else
  mkdir -p "$HOME/.local/bin"
  cp "$BIN_DIR/continuity-bridge" "$HOME/.local/bin/continuity-bridge"
  echo "  Installed CLI to $HOME/.local/bin/continuity-bridge"
fi

echo "▸ Launching ContinuityBridge in your menu bar..."
open "$APP_DIR"
echo "✓ Installed! Look for the ContinuityBridge icon in your macOS menu bar."
echo "  Tip: Grant Bluetooth + Location Services in System Settings so auto-hotspot works on macOS 14+."
