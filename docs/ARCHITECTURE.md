# Fusion architecture

## Chat and specialist execution

`MainActivity` renders the English-language chat and keeps recent messages in memory for the current session. It passes bounded text context and, when Vision is routed, the selected image URI to `AgentOrchestrator`; chat prompts and replies are not written to disk.

`AgentOrchestrator` runs one specialist at a time on a single background executor and selects by both role and explicit model format. Text and Code select `.gguf`; Vision selects `.litertlm`. It checks the Android `DownloadManager` record and file suffix before use. The pinned SmolVLM2 bundle also gets size and SHA-256 verification before first inference. Each runtime is released after its turn to reduce peak memory.

`LocalAiRuntime` remains the Kotlin bridge to the MIT-licensed [llama.cpp Android AAR](https://github.com/ffmpegkit-maintained/llama-android), pinned at version 0.1.1. It accepts GGUF only, uses a 2,048-token context, and returns a completed answer rather than streaming tokens. The AAR currently packages ARM64 native code, so the full APK targets ARM64 Android.

`LiteRtVisionRuntime` is separate and used only for `.litertlm` Vision turns. It uses the official [LiteRT-LM Android AAR](https://developers.google.com/edge/litert-lm/android), pinned at 0.19.1, with `EngineConfig(modelPath=..., backend=Backend.CPU(), visionBackend=Backend.CPU())`. It initializes the model on the orchestrator's background thread, starts a fresh `Conversation` for each image, submits `Contents.of(Content.Text(...), Content.ImageFile(path))`, caps output at 128 tokens, and closes both conversation and engine. It intentionally does not enable GPU acceleration.

The selected starter is the LiteRT Community [SmolVLM2-500M `.litertlm` bundle](https://huggingface.co/litert-community/SmolVLM2-500M), pinned to revision `307bf6d1018edd2c2d0903b92628151bdb5cc2b7`. Expected file size is 363,085,824 bytes and SHA-256 is `7b432bbc0a5c54ba15ecb2f039a7711c1cfb1fe38badec01397a076b5043f74e`. It is a small single-image visual-Q&A model, not a high-accuracy OCR engine. Its model card reports about 0.90 GB process peak during CPU inference on a Galaxy S26; the user's Galaxy Tab S10 FE has not been tested.

The smoke flavor intentionally excludes the Kotlin inference adapters and both runtime AARs, allowing the x86-64 CI emulator to exercise UI navigation without incompatible native libraries. The `full` flavor includes both AARs; duplicate native library packaging and final APK size still need full Gradle/CI verification.

## Models, downloads, and images

`ModelRegistry` stores role, format, path, download ID, size/hash expectation, and display metadata in app-private preferences. Older records without a `format` field default to `gguf`, preserving existing Text/Code registrations. Model files are downloaded only after the user confirms, and remain in Fusion's app-specific model directory; no model weights are bundled in the APK.

Vision's default download is the immutable SmolVLM2 revision and checks the expected bundle size and SHA-256 before runtime initialization. Custom direct HTTPS `.litertlm` links are supported without an expected digest. The selected image uses temporary `GetContent` access; Vision copies JPEG, PNG, or WebP content to a uniquely named cache file with its real extension (maximum 50 MiB) for `Content.ImageFile`, then deletes the staged file after inference. Runtime cache files may remain in the app cache until the OS clears them.

Text/Code's suggested starter is [Qwen2.5-0.5B-Instruct-GGUF](https://huggingface.co/Qwen/Qwen2.5-0.5B-Instruct-GGUF), Apache-2.0. The exact [prefilled Q4_K_M file](https://huggingface.co/Qwen/Qwen2.5-0.5B-Instruct-GGUF/blob/main/qwen2.5-0.5b-instruct-q4_k_m.gguf) is 491,400,032 bytes (491.4 MB / 468.6 MiB). The [llama-android README](https://github.com/ffmpegkit-maintained/llama-android/blob/main/README.md) recommends free RAM around model size plus 20%; for that file, about 590 MB (562 MiB) plus Android/Fusion overhead. These are estimates, not guarantees.

## Crash diagnosis and CI

The original report was a crash when opening Agents, but no device trace or log was available and static inspection did not establish a definitive cause. `ModelRegistry.getAll()` catches preference type errors and malformed JSON, which could otherwise escape before the parser's error handler. The emulator smoke test launches Fusion, taps Agents, and checks the Specialists page plus the model-format distinction. It is a regression test, not proof that it reproduces the original device-only failure.

The full APK and the x86-64 smoke APK are configured to build in GitHub Actions. The smoke APK is installed on an Android 16 emulator to verify navigation, not inference. In this change, no Gradle build, CI run, or physical-device Vision inference has been performed. The workspace had only 94 MB free, so local build/emulator work was deliberately skipped. Dependency resolution, combined native-library packaging, performance, model compatibility on the Galaxy Tab S10 FE, and the original crash remain unverified.

## Privacy

Prompts and responses remain in memory on the device. Image contents are handled locally; the selected content URI is temporary, and the staged image file is deleted after inference. Fusion does not use a remote AI service. The only expected network activity is a model download the user explicitly starts.

## Implementation references

- [Official LiteRT-LM Android documentation](https://developers.google.com/edge/litert-lm/android) documents `.litertlm`, `Engine`/`Conversation`, `Content.ImageFile`, and the Android Kotlin API.
- [LiteRT-LM repository](https://github.com/google-ai-edge/LiteRT-LM), [Maven metadata](https://dl.google.com/dl/android/maven2/com/google/ai/edge/litertlm/litertlm-android/maven-metadata.xml), and [pinned 0.19.1 POM](https://dl.google.com/dl/android/maven2/com/google/ai/edge/litertlm/litertlm-android/0.19.1/litertlm-android-0.19.1.pom) support the dependency choice. Version 0.20.0 has a direct POM and repository tag but was not listed in the metadata checked.
- [SmolVLM2-500M model page](https://huggingface.co/litert-community/SmolVLM2-500M) documents the exact `.litertlm` bundle, single-image usage, Android runtime observations, CPU memory measurements, and GPU/external-weight caveats.
- [Community Android LiteRT-LM chat sample](https://github.com/john-rocky/litertlm-chat-android) reports Pixel 8a testing and a cache-copy workflow that can require roughly twice the bundle size in free storage; Fusion downloads directly into its model directory instead.
- [llama-android AAR source/API](https://github.com/ffmpegkit-maintained/llama-android), its [README](https://github.com/ffmpegkit-maintained/llama-android/blob/main/README.md), and [published Maven POM](https://repo.maven.apache.org/maven2/dev/ffmpegkit-maintained/llama-android/0.1.1/llama-android-0.1.1.pom) document the GGUF runtime, ARM64-only free build, non-streaming API, RAM estimate, and MIT license.
- [Android Gradle Plugin 9 release notes](https://developer.android.com/build/releases/agp-9-0-0-release-notes) document built-in Kotlin support used by the inference adapters.
