# Sakura Mate8 Lite CI branch

This branch is based on `jumpbeat-mate8-poc` so it can reuse the proven XiangXiang Jump Rope Android CI pattern.

## Build target

- Android 7 / API 24+
- Package: `com.sakuralite.mate8`
- No Google Play Services / ML Kit dependency
- Phone side: screen capture + LAN request + floating translation display
- Mac side: OCR + Sakura translation

## CI

Workflow: `.github/workflows/sakura-mate8-lite.yml`

Artifact: `SakuraMate8Lite-Android7-debug`

The workflow unpacks `SakuraMate8Lite-source.zip`, builds with Java 17 + Gradle 8.9 + Android SDK 35, then installs and launches the APK on an API 24 emulator.
