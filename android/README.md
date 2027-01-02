# Mnemora Android (Kotlin + Jetpack Compose)

Private personal memory app for **Android 11+ (`minSdk = 30`, `targetSdk = 35`)**.

## Current status: v4 Sections 1–5 source complete (awaiting GitHub APK build & phone verification)

Implemented in `android/`:
- **Core vault & capture**: Encrypted Room + SQLCipher (v3, non-destructive migration) with Android Keystore AES-256-GCM passphrase wrapping, `AccessibilityService` with window-package verification & 450-node media-first traversal, `UsageStatsManager.queryEvents`, `MediaSession` listener, exact incoming notification capture (with OTP/verification code redaction), `MediaStore` matcher, AES-256-GCM cropped screenshots (with LRU cache & downsampling), first-run installed-app exclusion picker (PhonePe, Google Pay, SBI YONO always excluded), screen-off/lock ending, and closing active items on every app change.
- **Browser & links**: Built-in browser with SPA URL hooks, default-browser link recorder/forwarder, and honest `"link not available"` labels when an app doesn't expose an item URL — using direct YouTube/search URLs or exact-text copy + app launch instead of guessing IDs or phone numbers (YouTube Data API v3 removed).
- **Day Book, Flow, Seen, Ask, Loose ends**: Live **Now** card, compact **Visits / Items / Alerts** strip, **Rewind day** slider, **What led me here**, **Moments**, **Seen before**, **Alerts** tab in **Seen** (full captured notification details), Flow short-switch grouping with 4-digit step pills, **Continue**, **Daily recap**, **Weekly story**, **On this day**, scrolling spells, **Asked again**, **Compare**, and typed/spoken **Ask** searching screen items and notifications with follow-ups.
- **On-device OCR & image labeling**: Bundled ML Kit Latin OCR (`com.google.mlkit:text-recognition:16.0.1`) and image labeling (`com.google.mlkit:image-labeling:17.0.9`) combined with local pixel colour/brightness/orientation analysis.
- **Controls & maintenance**: **Capture check** (user-armed, deletable), **Evening summary** daily notification (`EveningSummaryWorker`), user-initiated **Encrypted backup** (`PBKDF2WithHmacSHA256` + `AES-256-GCM`, metadata only), **Pause 15 min**, **Forget 15 min**, retention controls, **Biometric / PIN app lock**, and home-screen widget.

## Automated APK build on GitHub Actions

`.github/workflows/android.yml` runs on every push and on demand (`workflow_dispatch`):
1. Uses JDK 17 (`temurin`) and Gradle `8.10.2` via `gradle/actions/setup-gradle`.
2. Runs `gradle testDebugUnitTest` and `gradle assembleDebug` inside `android/`.
3. Signs with your keystore secrets when set, or falls back to the standard debug key otherwise.
4. Uploads the installable APK artifact named **`mnemora-apk`**.

### Persistent signing (required for automatic in-place updates)
Android only installs an update APK over an existing install if both APKs are signed with the **exact same key**:
- **Without secrets**: `.github/workflows/android.yml` caches `~/.android/debug.keystore` (`mnemora-ci-debug-keystore-v1`) so consecutive debug builds reuse the same debug key until the GitHub cache expires (7 days of inactivity).
- **Permanent fix (recommended)**: Generate one release keystore locally (never commit it — `*.jks`/`*.keystore` are gitignored) and add the 4 secrets in GitHub:
```bash
bash android/scripts/generate-signing-secrets.sh
```
Add these four secrets under **Settings → Secrets and variables → Actions**:
- `ANDROID_KEYSTORE_BASE64` — single-line base64 printed by the script (CI also strips accidental spaces/newlines and validates with `keytool`)
- `ANDROID_KEYSTORE_PASSWORD` — keystore password
- `ANDROID_KEY_ALIAS` — `mnemora`
- `ANDROID_KEY_PASSWORD` — key password

**Switching from an older randomly-signed debug APK once:**
1. Open **Settings → Encrypted backup** in Mnemora and export a backup file.
2. Uninstall the old build once and install the new build from GitHub Releases.
3. Restore your encrypted backup. Every future GitHub release signed by that fixed key will now update cleanly in place.

## Phone verification checklist (Section 4)
1. Open Chrome, YouTube, and Instagram — confirm all three appear in order with arrows and full times.
2. Watch one video and three reels — confirm each has a picture and time.
3. Open a gallery photo — confirm the file and folder are correct.
4. Lock the phone for five minutes — confirm that locked time is not counted.
5. Open a payment app (PhonePe, Google Pay, SBI YONO) — confirm nothing from it is saved.
6. Restart the phone — confirm everything is still there and capture resumes.

## Honest privacy & verification notes
- **ML Kit telemetry disclosure**: Bundled ML Kit models run on-device with no runtime model download, and image pixels / OCR text are never uploaded — however, Google ML Kit's libraries may send non-content diagnostic telemetry (device model, OS version, inference latency, error codes) to Google.
- **Encrypted backup scope**: Export/restore protects switches, screen items, and gaps with your passphrase (`PBKDF2` + `AES-256-GCM`); raw encrypted screenshot image files remain on this device.
- **Not compiled or device-tested here**: This AI Studio workspace has no JDK, Gradle, Android SDK, or `adb`. Check the GitHub Actions run (`mnemora-apk`) and paste any build errors back to fix.

## Mnemora Protected Screen Recorder

Native on-device screen recording built inside Mnemora using official Android `MediaProjection` APIs:
- **Visual identity**: Emerald (`#10B981`) shield-and-check icon (`ic_mnemora_protected_shield.xml`) and monochrome notification icon (`ic_mnemora_protected_mono.xml`).
- **Official APIs & privacy**: Uses `MediaProjectionManager`, `MediaProjection.Callback` (registered before `createVirtualDisplay` for Android 14+), `VirtualDisplay` (with `resize()` on rotation), `MediaRecorder`, and foreground service type `mediaProjection`. Always preserves Android SystemUI recording indicators and stop controls, and never silently restarts a terminated projection session.
- **Permissions declared in `AndroidManifest.xml`**: `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MEDIA_PROJECTION`, `POST_NOTIFICATIONS`, `USE_BIOMETRIC`. Export uses scoped `MediaStore.Video.Media` (`Movies/Mnemora Protected/`).
- **Encrypted storage (`EncryptedRecordingCrypto.kt`)**: Saved MP4 clips are encrypted by default in 256 KB streaming **AES-256-GCM** chunks (`.mnp`) using an **Android Keystore** 256-bit key (`mnemora_protected_recording_key_v1`) with a unique random GCM nonce per chunk, AAD chunk-index binding, SHA-256 prefix digest, and an end-of-stream chunk-count footer. Plaintext MP4s are header-wiped and deleted immediately after encryption. Decrypted temp playback files live briefly in `noBackupFilesDir/temp_playback` and are wiped on close and app startup.
- **Owner authentication**: Biometric / device credential / Mnemora PIN verification gates playback, export, deletion, and disabling security settings (when enabled). Stopping an active recording is always immediately accessible from both the app dashboard and notification.
- **Quality & performance**: Selectable `480p` / `720p` / `1080p` and `24` / `30` / `60 FPS` (capped to device display capability) with adaptive H.264 bitrate, 80 MB free-space watchdog, auto-segmentation, orphan MP4 recovery on startup, duplicate-session guard, and automatic fallback to `720p · 30 FPS` if an encoder refuses high settings.
- **Library & player**: Async video thumbnails (in-memory LRU cache), encryption/recovery/corruption badges, clickable app-switch timeline markers, `TextureView` + `MediaPlayer` playback with seek bar, speed chips (`0.5×`–`2×`), and full-screen mode.
- **Verification**: Unit tests in `MnemoraDomainTest.kt` cover FPS capping, adaptive bitrate, storage safety checks, state transitions, and MP4 header validation. On-device MediaProjection consent, rotation, encryption, and playback must be verified via the APK built by GitHub Actions (`.github/workflows/android.yml`).

