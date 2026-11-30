# Fusion 0.1.1 architecture

## What the app does today

`AgentOrchestrator` uses a single-thread executor. The interface disables the run button while a task is active. In a multi-step workflow, a specialist finishes before the next one starts, and the next step receives the original request plus the previous result. Tasks are processed locally without a remote AI service.

`ModelRegistry` stores each downloaded model's role, display name, file path, and Android `DownloadManager` ID. The user explicitly starts the HTTPS download and can cancel or remove it from the app.

## What is not included

The APK does not include `llama.cpp` JNI libraries, LiteRT-LM, or another inference engine. Downloaded GGUF files are not loaded or executed. `PrototypeAnalyzer` is a deterministic teaching substitute: the image specialist reads file metadata but does not identify objects, while the code and text specialists return basic counts and heuristics rather than generated answers.

A future runtime should choose and test an Android ARM64 library, its model-loading and release API, supported multimodal formats, licensing, and memory requirements. `PrototypeAnalyzer.analyze(...)` is the current seam for that replacement. The coordinator already restricts execution to one specialist at a time. Do not show a model as loaded until the runtime confirms a real load.

## Data and network

- Prompts and results are not persisted.
- The app does not request broad storage access.
- Downloaded models go to the app-specific `Android/data/dev.fusion.local/files/models` directory.
- The only planned network operation is an HTTPS model download started by the user.
