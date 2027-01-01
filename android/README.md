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

### Optional persistent signing (so updates keep your data)
Run once on your computer (never commit the `.jks` file):
```bash
keytool -genkeypair -v -keystore mnemora-signing.jks -alias mnemora -keyalg RSA -keysize 2048 -validity 10000
base64 -w 0 mnemora-signing.jks   # macOS: base64 -i mnemora-signing.jks | tr -d '\n'
```
Add four GitHub repository secrets under **Settings → Secrets and variables → Actions**:
- `ANDROID_KEYSTORE_BASE64` — base64 output above
- `ANDROID_KEYSTORE_PASSWORD` — keystore password
- `ANDROID_KEY_ALIAS` — `mnemora`
- `ANDROID_KEY_PASSWORD` — key password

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
