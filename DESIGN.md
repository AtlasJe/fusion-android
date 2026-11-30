# Fusion design

## Surface

Fusion is a native Android task app, not a web interface. It uses Material 3 components and the system theme. Compact screens use bottom navigation; screens at 600 dp or wider use a navigation rail. The root view applies system-bar and keyboard insets.

## Organization

- **Home:** enter a task, choose a route, see the coordinator/specialist/return sequence, and copy results.
- **Agents:** view three roles, start an HTTPS GGUF download, monitor it, or remove a file saved by Fusion. The inference limitation is shown before a download can be started.
- **Activity:** a short in-memory list for the current session; prompts and results are not persisted.

The distinctive interaction is the visible three-stage handoff. Layouts follow Material guidance instead of imitating a console or admin dashboard.

## Theme and type

The app uses the system Roboto font, theme-resolved Material colors, a fallback indigo palette, and Dynamic Color when available. Cards use restrained rounded corners and subtle outlines.

## States and transparency

Home always labels the app as a demo, and Agents explains that downloaded models cannot be run yet. During a workflow, the active specialist is identified, the run button is disabled, and results appear one at a time. Download validation and errors appear in context. The app never labels a model as loaded.

## Verification

GitHub Actions builds the debug APK and launches it on an Android 16 tablet emulator before publishing the artifact. This verifies that the application process survives startup; it is not a substitute for checking the UI on a physical Samsung Galaxy Tab S10 FE. Touch targets and font scaling should be checked on hardware before a wider release.
