# Fusion design

## Surface

Fusion is a native Android app using Material 3 components and the system theme. Compact screens use bottom navigation; screens at 600 dp or wider use a navigation rail. The root view applies system-bar and keyboard insets.

## Organization

- **Home:** a session-only chat for Text, Code, and Vision requests, with automatic, text, code, vision, and sequential routing. An attached image is local input to Vision; Text and Code cannot read images.
- **Agents:** three specialist cards show required model format. Text and Code use `.gguf` with llama.cpp; Vision uses `.litertlm` with LiteRT-LM. The Vision card offers the pinned SmolVLM2-500M starter model. Downloads can be monitored, cancelled, or removed.
- **Activity:** a short in-memory list of completed specialist workflows. Prompts and replies are not persisted.

The distinctive interaction is sequential handoff: each specialist finishes and returns its result before the next one starts. Layouts follow Material guidance rather than imitating a console or admin dashboard.

## Theme and type

The app uses the system Roboto font, theme-resolved Material colors, a fallback indigo palette, and Dynamic Color when available. Cards use restrained rounded corners and subtle outlines.

## States and transparency

The empty conversation explains that separate model formats are required. The add-model dialog displays the required extension, exact starter size, and relevant memory/storage guidance. Attaching an image while Text or Code is selected produces an explicit format limitation rather than silently ignoring the image. While a model is generating, the send action is disabled and the active turn is identified. Failures appear in context without clearing the user's prompt.

Vision uses one image in a fresh conversation, CPU backends, and a 128-token output cap. The selected `content://` image is copied to a cache file with a real supported image extension and deleted after the turn; the app uses temporary content access rather than a persistent photo grant. Image attachments are limited to JPEG, PNG, or WebP up to 50 MiB. Token streaming is not available; chat history and recent context live only in memory for the current process.

## Verification

The GitHub Actions workflow builds `full` and `smoke`, then installs the x86-64 `smoke` APK on an Android 16 tablet emulator and navigates to Agents. The smoke test now checks that Agents visibly distinguishes the `.litertlm` Vision path. It does not exercise either local runtime. The LiteRT-LM dependency/native packaging and real-device image inference still need a successful full build and ARM64 device validation. The original device-only Agents crash has no confirmed root cause or reproduction.
