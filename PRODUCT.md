# Product

## Platform

Native Android app for phones and tablets.

## Stack

Java 17 with AndroidX and Material 3 components. The project builds an installable APK with Gradle.

## Users

Fusion is an open-source prototype for exploring sequential local-agent coordination on Android.

## Product purpose

Fusion demonstrates a coordinator passing a task to image, code, or text specialists one at a time. Each specialist returns a result before the next specialist begins, reducing the peak memory use that would come from keeping several large models active at once.

## Current capabilities and constraints

- The coordinator can route a task to the image, code, or text role, or run a short sequential workflow.
- Only one specialist runs at a time; each result is passed to the next step.
- The current release has no generative inference runtime. Its local analyzers are deterministic demonstrations, not AI.
- GGUF files can be downloaded and registered in app-specific storage, but they cannot yet be loaded or executed.
- No model weights are included in the APK.
- Prompts and results stay on the device. The app uses the network only for a model download explicitly started by the user.

## Product principles

- Keep specialist execution sequential to limit memory pressure.
- Give the user control over model downloads and removal.
- Clearly distinguish real capabilities from demo behavior.
- Do not send task content to a remote service.
- Keep the app interface and project documentation in English.
