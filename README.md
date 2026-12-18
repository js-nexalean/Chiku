# AI-Writer (v3.5) — Floating AI Translator, Writer & Smart Reply

## Update & Signature Notice
- Rebranded all visible app names, text-selection actions, Accessibility label, notifications, and footer links from `FloatWrite AI` to **`AI-Writer`** (easy to remember and pronounce).
- **`applicationId` kept as `com.nexalean.chiku`** and **`app/release.jks`** preserved byte-for-byte so this APK updates directly over any previously installed Chiku AI / FloatWrite AI build without uninstalling.
- **`versionCode = 9`**, **`versionName = "3.5"`**.
- `.github/workflows/build-apk.yml` fails with a clear error if `app/release.jks` is missing instead of silently generating a new keystore.

## Included Store-Readiness Setup
- `compileSdk = 35` and `targetSdk = 35` with Android 15 edge-to-edge inset padding.
- No `WRITE_SECURE_SETTINGS` permission.
- Prominent Accessibility disclosure dialog shown before opening Settings both in setup and on direct row tap.
- In-app **Privacy Policy** (`https://jsappstudio.vercel.app/ai-writer-privacy.html`) and **Support** (`jsconsultanttt@gmail.com`) links.
- All 5 launcher icon densities (`mipmap-mdpi` to `xxxhdpi`) plus `app_icon_512.png`.

## Build Steps
1. Ensure **`GEMINI_API_KEY`** is saved in **GitHub Repo Settings → Secrets and variables → Actions**.
2. Keep this repository **Private** (because `app/release.jks` is inside `app/`).
3. Unzip and push all files (including `.github` and `app/release.jks`) to `main`.
4. Download **`AI-Writer-Release-APK`** from **Actions → Artifacts**, unzip, and upload **`app-release.apk`**.

## v3.5 Fixes
- Restored original working `Chiku-main` 5-model fallback list in `GeminiClient.kt` (`gemini-3.5-flash-lite`, `gemini-3.8-flash`, `gemini-3.5-flash`, `gemini-flash-latest`, `gemini-2.5-flash`).
- Restored clear HTTP status + API error reporting instead of generic masked errors so key/quota/model issues are visible immediately.
- Added safe `GEMINI_API_KEY` length-only logging in both `.github/workflows/build-apk.yml` and `app/build.gradle.kts` (never prints the key itself).
