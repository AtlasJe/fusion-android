# Fusion

Fusion is an open-source Android app for private, on-device AI chat and sequential specialist workflows.

[![Android build](https://github.com/AtlasJe/fusion-android/actions/workflows/android.yml/badge.svg)](https://github.com/AtlasJe/fusion-android/actions/workflows/android.yml)

## What the source includes

- Session-only chat context and sequential specialist handoff.
- **Text and Code:** llama.cpp Android runtime with user-downloaded **GGUF (`.gguf`)** models.
- **Vision:** a separate LiteRT-LM runtime with user-downloaded **`.litertlm`** image-and-text bundles. The two model formats are not interchangeable.
- User-controlled model downloads and removal in app-specific storage. Downloads start only after confirmation in Fusion.
- Prompts, responses, and image inference stay on the device; Fusion does not send chat or image content to a remote AI service.

## Model setup and limitations

Text and Code can share a GGUF model. Vision requires a separate `.litertlm` bundle. Fusion suggests the LiteRT Community [SmolVLM2-500M bundle](https://huggingface.co/litert-community/SmolVLM2-500M), pinned to an immutable revision: **363,085,824 bytes** (about 346 MiB) with SHA-256 verification. Fusion downloads the model directly to app-specific storage rather than making a second imported copy. LiteRT-LM can still create runtime cache files, so leave extra storage available.

The first Vision implementation uses LiteRT-LM 0.19.1 on CPU for both text and vision, one image per fresh conversation, and up to 128 answer tokens. JPEG, PNG, and WebP attachments up to 50 MiB are staged temporarily with their file extension and deleted after the turn. SmolVLM2 is a small visual-question-answering model, not a dependable high-accuracy OCR system. Its model card reports about 0.90 GB process memory during a CPU run on a Galaxy S26; actual memory and speed on other devices will vary. Atlas's Galaxy Tab S10 FE has not been tested.

The default Vision file and SHA-256 are recorded in [LiteRT-LM Vision source notes](docs/LITERT_LM_VISION_NOTES.md). No model weights are bundled in the APK.

The Text/Code starter is [Qwen2.5-0.5B-Instruct-GGUF](https://huggingface.co/Qwen/Qwen2.5-0.5B-Instruct-GGUF), Apache-2.0. The exact [Q4_K_M file prefilled by Fusion](https://huggingface.co/Qwen/Qwen2.5-0.5B-Instruct-GGUF/blob/main/qwen2.5-0.5b-instruct-q4_k_m.gguf) is 491,400,032 bytes (491.4 MB / 468.6 MiB). The llama-android README's model-size-plus-20% rule implies about 590 MB (562 MiB) free RAM for that GGUF, plus Android and Fusion overhead.

The full inference build remains ARM64 Android because its free llama-android runtime is ARM64-only. The x86-64 `smoke` variant excludes both inference adapters and tests navigation/UI only. LiteRT-LM's GPU backend is intentionally not enabled in this first path because the selected bundle has runtime-specific GPU caveats.

## Validation status

The LiteRT-LM source path has been added, but this change has **not** been compiled into a full APK and has **not** been tested with image inference on a physical Android device. The CI workflow, when run, builds both variants and the smoke test checks that the Agents screen exposes the separate Vision format; that UI test does not prove dependency packaging or image inference. The original Agents-screen crash also remains without a confirmed device reproduction or root cause.

## Install

Download `app-full-debug.apk` from [GitHub Releases](https://github.com/AtlasJe/fusion-android/releases), open it on an ARM64 Android device, and approve installation if Android asks. The app supports Android 10 (API 29) and later. GitHub-hosted debug builds use runner-generated signing keys, so Android may require you to uninstall an older build before installing or updating.

## Build from source

Requirements: JDK 17 and Android SDK Platform 36.

```bash
./gradlew assembleFullDebug
```

The full debug APK is written to `app/build/outputs/apk/full/debug/app-full-debug.apk`. `./gradlew assembleSmokeDebug` builds the x86-compatible UI-test APK without either local inference runtime.

## GitHub Actions

Every push to `main` and every pull request builds the full inference APK and a smoke-test APK, then uses an Android 16 emulator to open the app and navigate to Agents. The full APK is available as a downloadable Actions artifact. Pushing a `v*` tag publishes the full APK as a GitHub Release asset.

## Project details

- Package: `dev.fusion.local`
- UI and project documentation: English
- Minimum Android version: Android 10 (API 29)
- Target Android version: Android 16 (API 36)
- Text/Code: GGUF with llama.cpp; Vision: LiteRT-LM `.litertlm`

See [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) for runtime and privacy details. This project is licensed under the MIT License; see [LICENSE](LICENSE).
