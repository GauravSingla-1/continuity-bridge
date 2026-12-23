#!/usr/bin/env bash
set -euo pipefail

# Packages ContinuityBridge.app into a clean drag-to-Applications ContinuityBridge-macOS.dmg
# and ContinuityBridge-macOS.zip (which also bundles the `continuity-bridge` CLI).
#
# Usage:
#   ./scripts/package-macos-dmg.sh <app_path> <cli_path> <output_dir>

APP_SRC="${1:?Usage: package-macos-dmg.sh <app_path> <cli_path> <output_dir>}"
CLI_SRC="${2:?Usage: package-macos-dmg.sh <app_path> <cli_path> <output_dir>}"
OUT_DIR="${3:?Usage: package-macos-dmg.sh <app_path> <cli_path> <output_dir>}"

if [ ! -d "$APP_SRC" ]; then
  echo "✗ App bundle not found at $APP_SRC"
  exit 1
fi
if [ ! -f "$CLI_SRC" ]; then
  echo "✗ CLI binary not found at $CLI_SRC"
  exit 1
fi

mkdir -p "$OUT_DIR"
OUT_DIR="$(cd "$OUT_DIR" && pwd)"

STAGE_DMG="$(mktemp -d)"
STAGE_ZIP="$(mktemp -d)"
trap 'rm -rf "$STAGE_DMG" "$STAGE_ZIP"' EXIT

echo "▸ Staging ContinuityBridge-macOS.dmg..."
cp -R "$APP_SRC" "$STAGE_DMG/ContinuityBridge.app"
ln -s /Applications "$STAGE_DMG/Applications"

DMG_OUT="$OUT_DIR/ContinuityBridge-macOS.dmg"
rm -f "$DMG_OUT"
hdiutil create \
  -volname "ContinuityBridge" \
  -srcfolder "$STAGE_DMG" \
  -ov \
  -format UDZO \
  -imagekey zlib-level=9 \
  "$DMG_OUT" >/dev/null

echo "▸ Staging ContinuityBridge-macOS.zip..."
cp -R "$APP_SRC" "$STAGE_ZIP/ContinuityBridge.app"
cp "$CLI_SRC" "$STAGE_ZIP/continuity-bridge"
chmod +x "$STAGE_ZIP/continuity-bridge"

ZIP_OUT="$OUT_DIR/ContinuityBridge-macOS.zip"
rm -f "$ZIP_OUT"
(cd "$STAGE_ZIP" && zip -qry "$ZIP_OUT" ContinuityBridge.app continuity-bridge)

echo "✓ Created:"
ls -lh "$DMG_OUT" "$ZIP_OUT"
