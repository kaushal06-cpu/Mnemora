# Mnemora Android (Kotlin + Jetpack Compose)

Offline-only, private personal memory for **Android 11+ (`minSdk = 30`)**.

- **Zero `INTERNET` permission** in `AndroidManifest.xml`.
- **No demo, sample, or seed data** anywhere under `app/src/main/`. Test fixtures live strictly inside `app/src/test/`.
- **Encrypted local storage**: Room + SQLCipher schema with Android Keystore key wrapping (`allowBackup="false"`, `data_extraction_rules.xml` blocks cloud backup and device transfer). Images live as encrypted files on internal storage.

## Setup on your phone (Phase 0)

1. Open `android/` in **Android Studio** (or build with `./gradlew assembleDebug` once you have Gradle Wrapper + JDK 17 + Android SDK 35 installed).
2. Install the APK directly on your Android 11+ phone over USB (`adb install app/build/outputs/apk/debug/app-debug.apk`).
3. On Android 13–16 sideloaded APKs, open **App info → ⋮ → Allow restricted settings** before enabling the **Mnemora Memory Capture** Accessibility service.
4. Grant **Usage access** (`Settings → Apps → Special app access → Usage access → Mnemora`).
5. Exempt Mnemora from **Battery optimisation** so the system does not silently stop capture.
6. Confirm **Health screen** shows the timestamp of your last captured app switch and opened photo.

## Build phases

| Phase | Build | Proof on your phone |
| --- | --- | --- |
| 0 | Real capture & gallery matching spike | Real app switch & opened photo appear, with a report of what failed |
| 1 | Encrypted SQLCipher DB, `SavedStateHandle`, usage & media capture, health screen | Type question, switch tabs, rotate, force close, restart — nothing lost |
| 2 | Accessibility capture + 11 app adapters | Table of what each app truly reveals |
| 3 | Recognition engine (SHA-256, dHash, SigLIP 2 vs MobileCLIP, OCR, face safety) | Measured accuracy on ~300 labelled images |
| 4 | Search, grounded answers, comparisons | Real queries return exact sources and pause gaps |
| 5 | Full Loom design, Remembrance String icon, Threads, Loose ends, Rewind | Approved screens + full-day battery check |

## Honest Android limits

- `FLAG_SECURE` screens (banking, some private chats) cannot be captured and are never bypassed.
- Apps like Instagram, Telegram, and X rarely expose exact post URLs in the accessibility tree; context falls back to app, account/chat, time, and cropped snapshot.
- Screen content from before installation cannot be recovered — only recent `UsageStatsManager` buckets and `MediaStore` files can be imported on first run (tagged `"imported"`).
