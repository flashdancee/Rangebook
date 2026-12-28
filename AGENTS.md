# Rangebook — Project Rules & Developer Guide

## 1. Architecture & Constraints
- **100% Standalone Android App:** On-prem Docker / Studio server is retired. Do not reintroduce server polling loops, `RANGEBOOK_URL`, or loopback servers.
- **Zero Gradle, Zero Third-Party Dependencies:** Pure Java 11 (`--release 11`), Android SDK 36 (`minSdkVersion=31`), package `com.rangebook.camera`.
- **SharedPreferences Compatibility:** Keep `"studio"` as the `SharedPreferences` file name in `MainActivity.java` so existing users keep their saved club, golfer, camera mode, and update settings across upgrades.
- **Release Allowlist (`android/check_release.py`):** Only allowlisted HTTPS hosts (`generativelanguage.googleapis.com`, `aistudio.google.com`, `accounts.google.com`, `oauth2.googleapis.com`, `www.googleapis.com`, `github.com`, `api.github.com`, `schemas.android.com`) and allowlisted drawables (`res/drawable/(?:flag|ic_nav_[a-z]+)\.xml`) may appear in the APK.

## 2. UI & UX Conventions ("Tour Sim Dark")
- **Palette:** Deep obsidian emerald (`PAPER=#0b1411`, `SURFACE=#12201b`, `SURFACE2=#192c25`, `EMERALD=#163829`, `GREEN=#c8f558` electric lime, `AMBER`, `WARN`, `INK`, `MUTED`). Avoid `Color.WHITE` on buttons/surfaces.
- **Navigation:** 4-tab bottom dock with 24dp golf-themed vector icons (`Practice`, `Train`, `Swings`, `Coach`) + top bar (`Rangebook`, `○ Cam`, `○ LM`, `⚙`).
- **Brand-Agnostic Launch Monitor Copy:** Use **"Launch Monitor"** / **"LM"** throughout the UI (not hardcoded `"Square"`), showing specific device names only inside Connectivity or once paired.
- **Zero-Scroll Settings Hub:** 5 compact rows (`Connectivity`, `Golfer Profile`, `AI Coach`, `Storage & Google Drive`, `Backups & App Updates`).
- **Modal Popup Replay:** Replaying a swing from **Coach** or **Train → Stats → Dispersion** must open `ReviewHub.playPopup(...)` so the user never loses their place.
- **1-Tap `★` Favorites:** Starring a swing pins it permanently on-device so it never rolls off under the 100-video rolling cap.

## 3. Launch Monitors (`LaunchMonitor` Interface)
- **Persistent Connection:** Never disconnect the launch monitor when switching golfer profiles (LH/RH updates automatically), toggling the camera, or briefly backgrounding the app (`stopCameraOnly()`). Only disconnect on explicit user disconnect or `onDestroy()`.
- **Built-in Drivers:**
  1. `Square.java` — Square Golf HE & Omni BLE (`0x82` club/hand, `0x87` → `11 07` club-sticker delivery metrics, `0x91` battery %, 1-tap reconnect by MAC, 15 clubs including `GW`).
  2. `GarminR10.java` — Garmin Approach R10 direct BLE (MultiLink `6a4e2800`, COBS, GFDI CRC-16/ARC, pure-Java Protobuf `ShotReadout` ball + club delivery).
  3. `OpenConnectMonitor.java` — Universal GSPro Open Connect v1 TCP JSON listener on local Wi-Fi port `9210` (works with Rapsodo MLM2PRO, FlightScope Mevo+, Bushnell LP/GC3, SkyTrak, Uneekor, Swing Caddie SC4, etc.).

## 4. Google Gemini AI Coach (`GeminiAccount.java` & `CoachPhysics.java`)
- **100% Google Gemini** (ChatGPT removed). Keys are encrypted with `AndroidKeyStore` AES-GCM and never logged.
- **Critical API Rules:**
  - Always send `Api-Revision: 2026-05-20` on `v1beta/interactions`.
  - Always use `thinking_level: "low"` (NEVER `"minimal"` — Gemini 4 models and `gemini-3.8-flash` reject `"minimal"` with HTTP 400) and `max_output_tokens >= 1024` so thinking tokens never exhaust the output budget.
  - On `HTTP 503` or `SocketTimeoutException` from `v1beta/interactions`, fall back to `:generateContent` on the same model before falling back across `FALLBACK_CHAIN`.
  - **Free Tier Reality:** `gemini-3.6-flash` (default) and `gemini-3.5-flash` reliably work on Free Tier; `gemini-4-hydrogen`, `gemini-helium`, and `gemini-3.8-flash` frequently hit Free-Tier 503/timeout spikes (use Paid Tier for production). Never silently overwrite the user's chosen model during **Test & save**; offer **Scan working models on my key** (`probeModels()`).
- **Coaching Prompt Rules:**
  - Always pass the active golfer profile's handedness (`LH`/`RH`) into system prompts and shot summaries so slice/hook directions are never inverted.
  - Use cross-sport analogies sparingly (only when helpful, not every block).
  - Forward all measured club-delivery metrics (path, face, face-to-path, AoA, loft, club speed, smash) and 6-frame swing stills, with a dedicated `What I see in the video` section.
  - Persist Active Coach Session state per golfer in `aiPrefs` across restarts, increment session numbers, and cap saved history at `PhoneLibrary.MAX_REVIEWS` (50).

## 5. Build, Test & Release Workflow
- **Ship Updates Directly:** User prefers updates bumped, tested, committed, pushed, and published to GitHub Releases without asking for confirmation each time.
- **Required Commands:**
  1. Bump `versionCode` and `versionName` in `android/AndroidManifest.xml` and update `android/RELEASE.md`.
  2. Run JVM tests, build, and release verification:
     ```bash
     bash tests/android/run.sh && bash android/build.sh && bash android/release.sh <BUILD_NUM>
     ```
  3. When modifying Android/protocol code, run the on-emulator instrumentation suite (`emulator-5554`):
     ```bash
     PATH="/home/miles/Android/Sdk/platform-tools:$PATH" ANDROID_SERIAL=emulator-5554 bash tests/android/phone.sh
     ```
  4. Commit, `git push origin main`, and publish with `bash android/release.sh <BUILD_NUM> --publish`.
- **Parked for Later (Do Not Implement Yet):** Play Store release items (`.aab` bundle, Play App Signing, removing in-app GitHub `AppUpdates`, Play Billing + backend Gemini proxy for \$4.99/mo Pro tier).
