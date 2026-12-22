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

echo "▸ Signing bundle with Bluetooth & Location entitlements..."
codesign --force --deep --sign - \
  --entitlements "$MACOS_DIR/ContinuityBridge.entitlements" \
  "$APP_DIR"

echo "▸ Installing continuity-bridge CLI to /usr/local/bin..."
mkdir -p /usr/local/bin
if [ -w /usr/local/bin ]; then
  cp "$BIN_DIR/continuity-bridge" /usr/local/bin/continuity-bridge
else
  sudo cp "$BIN_DIR/continuity-bridge" /usr/local/bin/continuity-bridge
fi

echo "▸ Launching ContinuityBridge in your menu bar..."
open "$APP_DIR"
echo "✓ Installed! Look for the ContinuityBridge icon in your macOS menu bar."
echo "  Tip: Grant Bluetooth + Location Services in System Settings so auto-hotspot works on macOS 14+."
