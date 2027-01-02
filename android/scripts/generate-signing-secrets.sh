#!/usr/bin/env bash
set -euo pipefail

# Generates a single permanent Android release signing keystore outside this git repo
# and prints the exact values to add in GitHub → Settings → Secrets and variables → Actions.

OUT_DIR="${HOME}/.mnemora-signing"
KEYSTORE="${OUT_DIR}/mnemora-signing.jks"
ALIAS="${MNEMORA_KEY_ALIAS:-mnemora}"

if ! command -v keytool >/dev/null 2>&1; then
  echo "Error: keytool not found. Install JDK 17+ first." >&2
  exit 1
fi

mkdir -p "$OUT_DIR"
chmod 700 "$OUT_DIR"

if [ -f "$KEYSTORE" ]; then
  echo "Existing keystore found at: $KEYSTORE"
  echo "Refusing to overwrite it (losing your key prevents in-place updates)."
else
  echo "Creating a new permanent signing keystore at: $KEYSTORE"
  echo "Choose a strong password and store it in a password manager (same password can be used for both prompts)."
  keytool -genkeypair -v \
    -keystore "$KEYSTORE" \
    -alias "$ALIAS" \
    -keyalg RSA \
    -keysize 2048 \
    -validity 10000 \
    -dname "CN=Mnemora,O=Mnemora,C=US"
  chmod 600 "$KEYSTORE"
fi

echo
echo "=== Signing certificate SHA-256 prefix (compare with GitHub Release notes) ==="
keytool -list -v -keystore "$KEYSTORE" -alias "$ALIAS" | awk -F': ' '/SHA256:/ {gsub(/:/,"",$2); print substr(toupper($2),1,12); exit}'

echo
echo "=== Add these 4 GitHub repository secrets ==="
echo "Repo URL: https://github.com/kaushal06-cpu/Mnemora/settings/secrets/actions"
echo
echo "1. ANDROID_KEY_ALIAS       = $ALIAS"
echo "2. ANDROID_KEYSTORE_PASSWORD = <your keystore password>"
echo "3. ANDROID_KEY_PASSWORD      = <your key password>"
echo "4. ANDROID_KEYSTORE_BASE64   = (single line below)"
echo
if base64 -w 0 "$KEYSTORE" >/dev/null 2>&1; then
  base64 -w 0 "$KEYSTORE"
else
  base64 < "$KEYSTORE" | tr -d '[:space:]'
fi
echo
echo
echo "Keep $KEYSTORE backed up privately. NEVER commit it to git."
