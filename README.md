# Glasswing — Voice Assistant for Android

A single-screen voice assistant: hold-to-talk mic, live status text, chat log.
Speech goes through Android SpeechRecognizer (STT), the transcript is POSTed as
an OpenAI-compatible streaming chat-completion request to your OpenClaw
gateway, and the reply is spoken aloud with Android TTS.

- **Kotlin**, minSdk 24, targetSdk 34, Material 3 dark theme
- **Default endpoint:** `https://nebula-claw.tailed4b62.ts.net:8443` (OpenClaw gateway; client appends `/v1/chat/completions`)
- **Default model:** `gemini-3-8-flash`
- **Default key:** coarena API key (only the key changed; base URL stays as before)
- **Settings screen:** editable Base URL, API token, model, voice pitch/speed

## Build

1. Install Android Studio (or command-line tools) with SDK Platform 34.
2. Open this project (Gradle 8.7, AGP 8.5.2, Kotlin 1.9.24).
3. Build the APK:

```bash
./gradlew assembleRelease        # or assembleDebug
# APK lands at app/build/outputs/apk/release/app-release-unsigned.apk
```

For a signed release, add a `signingConfigs` block in `app/build.gradle.kts`.

## Usage

1. Launch Glasswing, tap ⚙ to set your Base URL and API token.
2. Hold the mic button, speak, release.
3. The transcript is sent to the gateway; the streamed reply is shown and spoken.

## Project layout

```
app/src/main/java/com/glasswing/assistant/
  MainActivity.kt      — mic button, STT wiring, chat log, TTS playback
  LlmClient.kt         — SSE streaming client for /v1/chat/completions
  SettingsActivity.kt  — Base URL, token, pitch/speed settings
```

The app streams an OpenAI-compatible chat completion from the configured
endpoint (default Coarena `gemini-3-8-flash`). The app sends only the user's
utterance; server-side behavior is controlled by the endpoint you point it at.
