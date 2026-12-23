#!/usr/bin/env bash
set -euo pipefail

# One-command macOS installer for ContinuityBridge (macOS 14+, SIP enabled).
# Automatically creates & reuses a dedicated local Code Signing keychain
# (~/Library/Keychains/continuity-bridge.keychain-db) so every future
# `git pull && ./scripts/install-macos.sh` update signs with the EXACT same
# certificate leaf hash — preserving macOS Bluetooth, Location, Local Network,
# and Notification approvals permanently with zero Keychain popups.

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(cd "$SCRIPT_DIR/.." && pwd)"
MACOS_DIR="$REPO_ROOT/macos"
APP_DIR="/Applications/ContinuityBridge.app"

CB_CONFIG_DIR="$HOME/.config/continuity-bridge"
CB_KEYCHAIN="$HOME/Library/Keychains/continuity-bridge.keychain-db"
CB_PASS_FILE="$CB_CONFIG_DIR/signing.pass"
LOCAL_CERT_NAME="ContinuityBridge Local"

SIGN_IDENTITY="-"
SIGN_KEYCHAIN=""

setup_signing_identity() {
  # 1. Explicit user override
  if [ -n "${CODESIGN_IDENTITY:-}" ]; then
    SIGN_IDENTITY="$CODESIGN_IDENTITY"
    return 0
  fi

  # 2. Prefer any trusted Apple Developer / Developer ID cert already in the user's Keychain
  local trusted
  trusted="$(security find-identity -v -p codesigning 2>/dev/null \
    | awk '/"Developer ID Application|"Apple Development/ {print $2; exit}' || true)"
  if [ -n "$trusted" ]; then
    SIGN_IDENTITY="$trusted"
    return 0
  fi

  # 3. Dedicated zero-prompt local signing keychain (keeps login.keychain untouched)
  if command -v openssl >/dev/null 2>&1; then
    mkdir -p "$CB_CONFIG_DIR" "$HOME/Library/Keychains"
    chmod 700 "$CB_CONFIG_DIR"

    if [ ! -f "$CB_PASS_FILE" ]; then
      openssl rand -hex 24 > "$CB_PASS_FILE"
      chmod 600 "$CB_PASS_FILE"
    fi
    local kc_pass
    kc_pass="$(cat "$CB_PASS_FILE")"

    if [ ! -f "$CB_KEYCHAIN" ]; then
      echo "▸ Creating one-time local signing identity ($LOCAL_CERT_NAME) so future updates keep macOS permissions..."
      security create-keychain -p "$kc_pass" "$CB_KEYCHAIN"
      security set-keychain-settings "$CB_KEYCHAIN"
    fi

    security unlock-keychain -p "$kc_pass" "$CB_KEYCHAIN"

    local local_hash
    local_hash="$(security find-identity -p codesigning "$CB_KEYCHAIN" 2>/dev/null \
      | awk -v name="\"$LOCAL_CERT_NAME\"" 'index($0, name) {print $2; exit}' || true)"

    if [ -z "$local_hash" ]; then
      local tmpdir
      tmpdir="$(mktemp -d)"
      cat > "$tmpdir/ext.cnf" << EOF
[ req ]
distinguished_name = dn
x509_extensions = v3_codesign
prompt = no

[ dn ]
CN = $LOCAL_CERT_NAME

[ v3_codesign ]
basicConstraints = critical, CA:FALSE
keyUsage = critical, digitalSignature
extendedKeyUsage = critical, codeSigning
EOF
      openssl req -x509 -newkey rsa:2048 -nodes \
        -keyout "$tmpdir/key.pem" -out "$tmpdir/cert.pem" \
        -days 3650 -config "$tmpdir/ext.cnf" >/dev/null 2>&1
      if ! openssl pkcs12 -export -legacy \
          -inkey "$tmpdir/key.pem" -in "$tmpdir/cert.pem" \
          -out "$tmpdir/cert.p12" -passout "pass:$kc_pass" >/dev/null 2>&1; then
        openssl pkcs12 -export \
          -inkey "$tmpdir/key.pem" -in "$tmpdir/cert.pem" \
          -out "$tmpdir/cert.p12" -passout "pass:$kc_pass" >/dev/null 2>&1
      fi
      security import "$tmpdir/cert.p12" \
        -k "$CB_KEYCHAIN" \
        -P "$kc_pass" \
        -A -t cert -f pkcs12 \
        -T /usr/bin/codesign >/dev/null 2>&1
      security set-key-partition-list -S apple-tool:,apple:,codesign: -s -k "$kc_pass" "$CB_KEYCHAIN" >/dev/null 2>&1
      rm -rf "$tmpdir"

      local_hash="$(security find-identity -p codesigning "$CB_KEYCHAIN" 2>/dev/null \
        | awk -v name="\"$LOCAL_CERT_NAME\"" 'index($0, name) {print $2; exit}' || true)"
    fi

    if [ -n "$local_hash" ]; then
      SIGN_IDENTITY="$local_hash"
      SIGN_KEYCHAIN="$CB_KEYCHAIN"
      return 0
    fi
  fi

  SIGN_IDENTITY="-"
  SIGN_KEYCHAIN=""
}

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

setup_signing_identity
if [ -n "$SIGN_KEYCHAIN" ]; then
  echo "▸ Signing bundle with persistent local identity ($SIGN_IDENTITY)..."
  codesign --force --deep --keychain "$SIGN_KEYCHAIN" --sign "$SIGN_IDENTITY" \
    --entitlements "$MACOS_DIR/ContinuityBridge.entitlements" \
    "$APP_DIR"
elif [ "$SIGN_IDENTITY" != "-" ]; then
  echo "▸ Signing bundle with Keychain identity ($SIGN_IDENTITY)..."
  codesign --force --deep --sign "$SIGN_IDENTITY" \
    --entitlements "$MACOS_DIR/ContinuityBridge.entitlements" \
    "$APP_DIR"
else
  echo "▸ Signing bundle ad-hoc (no openssl/Keychain signing identity available)..."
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
echo "  Approve Bluetooth & Local Network once — Location and Notifications stay quiet until needed, and future updates reuse this signing identity."
