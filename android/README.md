# Mnemora Android (Kotlin + Jetpack Compose)

Private personal memory app for **Android 11+ (`minSdk = 30`, `targetSdk = 35`)**.

## Current status: Phases 0–5 source complete (not yet compiled or tested on a device)

Everything requested across Phases 0–5 is implemented in source under `android/`:
- **Phase 0 · Foundation & Permissions**: `gradle-wrapper.properties` (Gradle 8.10.2), removal of manual Share/Tile capture, `PermissionHelpers` (including Android 13+ "Allow restricted settings" guidance), `CaptureKeepAliveService` (persistent notification + Pause/Resume), `BootAndRestartReceiver`.
- **Phase 1 · Encrypted Vault & Day Book**: Room + SQLCipher (v2) with Android Keystore AES-256-GCM passphrase wrapping and `MIGRATION_1_2`, `DayBookBuilder` date pages with per-app totals, session details, `FlowGraphScreen` numbered steps/arrows/`opened link` labels/dashed gaps.
- **Phase 2 · Automatic Screen Capture**: 12 app adapters + general fallback, `MnemoraAccessibilityService` screen & feed capture, AES-256-GCM encrypted cropped screenshots with SHA-256 & 64-bit dHash dedup (`EncryptedImageStore`), `MnemoraMediaListenerService` (`MediaSession`), `UsageAndMediaImporter` (`UsageStatsManager.queryEvents` + `MediaStore` matching & file changes), `SeenScreen` with in-memory decryption & `skimmed` flag.
- **Phase 3 · Browser & Exact Links**: `MnemoraBrowserActivity` with SPA route-change hook (`history.pushState`/`replaceState`/`popstate`), `LinkInterceptorActivity` default-browser forwarding without extra taps or loops, `YouTubeLookupClient` optional YouTube Data API v3 search with duration comparison & encrypted SQLCipher cache (`"matched by search"`), honest `"link not captured"` + Open account / Search in app buttons.
- **Phase 4 · Search, Ask & On-Device Analysis**: `QuestionParser`, `MemoryQueryEngine`, `AskScreen` (typed + spoken via `RecognizerIntent`, persistent SQLCipher `ask_history`, encrypted previews, overlapping capture gaps), `OnDeviceImageAnalyzer` (local pixel colour/brightness/orientation, honestly flagged `uncertain = true`), charging-only `RecognitionWorker`.
- **Phase 5 · Logo, Insights, Privacy & Widget**:
  - Exact Study 1 `finger_knot` mark ported from `RemembranceStringLogo.tsx` to Android adaptive icon drawables (`ic_remembrance_string_fg.xml`, `ic_remembrance_string_mono.xml`, `mnemora_raw_silk = #E4E7E4`) and Compose `FingerKnotLogo`.
  - **`LooseEndsAndInsightsScreen`** (`Loose ends` tab): **Continue** (unfinished videos at saved playback position & unskimmed pages), **Daily recap**, **Weekly story**, **On this day** (shown only when prior-year data exists), **Time truth** (scrolling spells ≥ 10 min), **Asked again** (repeated searches & questions), and side-by-side **Compare** using only recorded facts.
  - **Rewind day** slider (`RewindSliderCard`) on `Today` and **What led me here** chain inside `SessionDetailDialog`.
  - **Privacy, lock & retention** in `Settings`: **Pause 15 min** (auto-resumes), **Forget 15 min** (deletes SQLCipher events + encrypted snapshots and logs a gap), user-configurable **Excluded apps** (honored by both Accessibility and `UsageEvents`), **Storage limit (MB)** & **Auto-delete age (days)** with live usage readout & **Clean up now**, and **Biometric / PIN app lock** (`MainActivity` uses `FragmentActivity` + `BiometricPrompt`, safe fallback if no screen lock is enrolled).
  - **Home-screen widget** (`MnemoraWidgetProvider`, `widget_mnemora.xml`, `mnemora_widget_info.xml`).

No demo, sample, or seed data exists anywhere under `android/app/src/main/`. On-screen text is stored strictly as data.

## Build & test on your computer (Android Studio + USB phone)

```bash
cd android
gradle wrapper --gradle-version 8.10.2
./gradlew testDebugUnitTest
./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

### Device verification checklist
1. Open **Today** — confirm the Study 1 `finger_knot` mark renders beside **Day Book** in Loom Day/Night theme (no pure black theme).
2. Grant Usage access, Allow restricted settings, Accessibility, Notifications, Battery exemption, Notification access, and Media access.
3. Verify switching apps, YouTube videos, Instagram reels, Pinterest pins, Gallery photos, and built-in/default-browser links record cleanly with real timestamps and no fake entries.
4. Test **Ask** (typed and **Speak**), **Loose ends** (Continue, recaps, scrolling spells, Asked again, Compare), **Rewind day**, and **What led me here** inside a session dialog.
5. In **Settings**, test **Pause 15 min**, **Forget 15 min**, extra excluded packages, retention **Clean up now**, and **Biometric / PIN app lock**; add the **Mnemora** home-screen widget.
6. Monitor battery usage over a day of normal capture and tune screenshot throttling or adapter node selectors on your specific phone.

## Known limits (honest list)

- **Not compiled or device-tested here**: This AI Studio workspace has no JDK, `javac`, Gradle, Android SDK, or `adb`. `./gradlew testDebugUnitTest` and `./gradlew assembleDebug` must be run on a machine with Android Studio / SDK.
- **No generated `gradlew` / `gradle-wrapper.jar`**: Only `gradle/wrapper/gradle-wrapper.properties` is committed; run `gradle wrapper --gradle-version 8.10.2` locally once.
- **Lightweight on-device image analysis only**: Dominant colour, brightness, and orientation run locally with zero downloads and are always marked `uncertain`. Neural object detection (SigLIP 2 / MobileCLIP), OCR, and face-embedding model weights are not bundled.
- **Web companion files kept intact**: The React web app (`src/`, `package.json`, `server.ts`, `index.html`) remains in the repo root so this AI Studio workspace continues to run.
- **Per-app tuning required**: Android app layouts (YouTube, Instagram, Pinterest, Chrome, Gallery, WhatsApp, Telegram, Reddit, X) vary by version/manufacturer and should be verified on your phone.
