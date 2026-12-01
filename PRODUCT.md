# Product

## Platform

android

## Stack

Java 17 with AndroidX and Material 3 components. Kotlin bridges to llama.cpp and LiteRT-LM provide local inference in the `full` variant.

## Users

Fusion is an open-source Android app for private, on-device AI chat and sequential specialist workflows.

## Product purpose

Fusion lets a coordinator pass a task to a specialist, wait for a generated result, then pass that result to the next specialist. Only one model is loaded for inference at a time to limit peak memory use.

## Current capabilities and constraints

- Text and Code use local llama.cpp inference with user-selected **GGUF (`.gguf`)** files on ARM64 Android devices. Text and Code may share a GGUF.
- Vision is a separate LiteRT-LM path requiring a **`.litertlm`** image-and-text bundle; `.litertlm` cannot be sent to llama.cpp and `.gguf` cannot be sent to LiteRT-LM.
- The suggested Vision starter is the LiteRT Community SmolVLM2-500M bundle, pinned to an immutable model revision and checked against its expected size and SHA-256 on first use. It is 363,085,824 bytes (about 346 MiB), not included in the APK.
- The first Vision runtime uses LiteRT-LM 0.19.1, CPU for both text and vision, a new conversation for each request, one image, and at most 128 output tokens. JPEG, PNG, and WebP images up to 50 MiB are copied from their temporary content URI to an app-cache file with an actual image extension; the staged image file is deleted after inference.
- SmolVLM2 is a small visual-Q&A model; do not present it as high-accuracy OCR. Its model card reports approximately 0.90 GB process peak on a Galaxy S26 CPU run. Performance and memory on the Galaxy Tab S10 FE are unverified; leave additional cache and system memory available.
- GPU acceleration is intentionally not enabled for this initial implementation because the selected bundle has version-specific GPU/external-weight caveats.
- Chat turns and responses remain in memory while the app is open; prompts and replies are not persisted. The image model receives the selected image locally; Fusion sends no image or chat content to a remote AI service.
- GGUF downloads are started explicitly by the user and saved in app-specific storage. The LiteRT-LM bundle is downloaded directly to app-specific storage to avoid a second import copy; runtime cache can require additional storage.
- The suggested Text/Code model is Apache-2.0 Qwen2.5 0.5B Q4_K_M. Its exact prefilled file is 491,400,032 bytes (491.4 MB / 468.6 MiB); the runtime README's model-size-plus-20% rule implies roughly 590 MB (562 MiB) free RAM, plus Android and Fusion overhead.
- The free llama-android API returns complete answers; it does not stream partial tokens.
- The full APK includes the ARM64 llama.cpp library and both source-level adapters. The smoke-test flavor omits inference and remains x86-64 emulator compatible.
- The new LiteRT-LM integration has not yet passed a full Android build or real-device image inference. CI smoke navigation alone verifies neither.

## Product principles

- Keep specialist execution sequential to limit memory pressure.
- Give the user control over model downloads and removal.
- Display the model format required by each role and reject mismatched extensions.
- Distinguish source-level integration from verified device capability.
- Do not send task content or images to a remote AI service.
- Keep the app interface and project documentation in English.
