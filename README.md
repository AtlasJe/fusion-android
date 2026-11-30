# Fusion

Fusion is an early-stage Android prototype that demonstrates a coordinator handing work to one specialist at a time, then collecting each result before the next handoff.

[![Android build](https://github.com/AtlasJe/fusion-android/actions/workflows/android.yml/badge.svg)](https://github.com/AtlasJe/fusion-android/actions/workflows/android.yml)

## What this version does

- Runs a visible, sequential workflow for image, code, and text roles.
- Performs small, deterministic, offline checks so the handoff flow can be tested.
- Lets you download and remove GGUF files in Fusion's app-specific storage.
- Keeps prompts and results on the device; a network request happens only when you explicitly start a model download.

## Important limitations

This release does **not** include an AI inference engine. Downloaded GGUF files cannot be loaded or run yet. The image role reads file metadata only; the code and text roles produce simple local statistics, not AI-generated answers. No model weights are bundled with the app.

## Install

Download the latest `app-release.apk` from [GitHub Releases](https://github.com/AtlasJe/fusion-android/releases), open it on Android, and approve installation if Android asks. The app supports Android 10 (API 29) and later. If you previously installed a build signed with a different key, Android may require you to uninstall that build before installing this one.

## Build from source

Requirements: JDK 17 and Android SDK Platform 36.

```bash
./gradlew assembleDebug
```

The debug APK is written to `app/build/outputs/apk/debug/app-debug.apk`.

## GitHub Actions

Every push to `main` and every pull request builds a debug APK and runs a launch smoke test on an Android 16 tablet emulator. The debug APK is available as a downloadable Actions artifact. Pushing a `v*` tag also creates a signed APK and publishes it as a GitHub Release asset.

## Project details

- Package: `dev.fusion.local`
- Language: Java 17
- Minimum Android version: Android 10 (API 29)
- Target Android version: Android 16 (API 36)

See [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) for the runtime boundary and privacy details. This project is licensed under the MIT License; see [LICENSE](LICENSE).
