# BONO AI ROBOT — Android Native POC

Minimal Java diagnostic APK validating the Android-native architecture
on Infinix Smart 8 X6525-OP (Android 13 Go / SDK 33). Built **only** on
GitHub Actions (ubuntu-24.04, JDK 17, Gradle 8.9, AGP 8.7.3) — no local
Android Studio / SDK / emulator.

Linux kernel phase archived as BOOTLOADER_BLOCKED (see ../ phases v1.0–v1.4,
firmware verified, unlock = MANUFACTURER_AUTHORIZATION_REQUIRED).

Build: workflow `build-apk.yml` (workflow_dispatch) in repo BONOHACK2/bono-x6525-build.
Signing: POC uses debug signing; persistent release keystore via CI secrets (TODO before distribution).

## Layout
- `app/src/main/java/ai/bono/robot/MainActivity.java` — native core + diagnostics
- `app/src/main/assets/poc.html` — local WebView graphics runtime probe (Canvas/WebGL/FPS/touch)
- No third-party libraries. No network endpoints hardcoded.
