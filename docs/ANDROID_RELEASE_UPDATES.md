# Mnemora Android release updates

Mnemora can check GitHub Releases, verify the APK checksum and package identity, and hand the update to Android's installer. For an update to replace the installed app, every release must be signed with the same signing certificate as the installed app.

## Configure a persistent signing key

1. Create a keystore on a trusted computer and keep a secure backup outside this repository:

   ```powershell
   keytool -genkeypair -v -keystore mnemora-release.jks -storetype JKS -alias mnemora -keyalg RSA -keysize 2048 -validity 10000
   ```

2. Convert the keystore file to one Base64 string in PowerShell:

   ```powershell
   $bytes = [System.IO.File]::ReadAllBytes((Resolve-Path ".\mnemora-release.jks"))
   $base64 = [Convert]::ToBase64String($bytes)
   Set-Clipboard $base64
   ```

3. In GitHub, open **Settings → Secrets and variables → Actions → New repository secret**. Add these four secrets:

   | Secret name | Value |
   |---|---|
   | `ANDROID_KEYSTORE_BASE64` | Base64 text copied in step 2 |
   | `ANDROID_KEYSTORE_PASSWORD` | Keystore password |
   | `ANDROID_KEY_ALIAS` | `mnemora` |
   | `ANDROID_KEY_PASSWORD` | Key password |

4. Keep the keystore and passwords private. Do not commit the keystore, paste it into an issue, or put passwords in workflow YAML.

When these secrets are present, a push or merge to `main` builds the minified and resource-shrunk release APK, creates its SHA-256 sidecar, and publishes both to the GitHub Release. The app updater prefers `app-release.apk`. Builds on other branches still run tests and produce a debug APK artifact; they do not publish update releases.

## Important: existing installations

An APK can be updated in place only when its signing certificate matches the new release. The signing key used for an APK already installed on your phone cannot be replaced by a different key through an update.

Before changing the signing key for an existing installation, export and verify a Mnemora backup. If the installed APK was signed with a different or temporary CI debug key, you may need a one-time reinstall of the first APK signed with the persistent key. Reinstalling an Android app can remove its private local data, so do not proceed until the backup is confirmed.

After the first install signed with this persistent key, future releases can be verified and installed over the existing app. Android may still ask for one-time permission to install apps from Mnemora or show an installation approval prompt, depending on the device and Android version.
