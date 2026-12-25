# FATEH JARVIS – Offline Edition

Android personal assistant for POCO X7 Pro and Android 12+.

## Offline architecture (0.2.0)

- Local GGUF inference through llama.cpp (ARM64 CPU).
- Qwen2.5-1.5B-Instruct Q4_K_M model (about 1.12 GB).
- No OpenAI, Gemini, or remote inference API.
- On-device speech recognition through Android's on-device SpeechRecognizer when the Arabic offline pack is available.
- Android Text-to-Speech configured to prefer an installed offline Arabic voice and a lower pitch.
- Accessibility service foundation and local command routing.
- Model download is a one-time setup step; after it finishes, inference does not require internet.

## Install and first setup

1. Install the APK from the GitHub Actions artifact.
2. Open FATEH JARVIS and tap **Download AI model**. This one-time download is about 1.12 GB.
3. Wait for the Android download notification to finish.
4. Tap **Start local brain**. The first model load may take some time.
5. Enable FATEH JARVIS in Android Accessibility settings if you want to use the supported app-control commands.
6. For offline voice input, make sure an Arabic on-device speech recognition language pack is installed. Android settings and available language packs vary by device.
7. Install an offline Arabic TTS voice in Android text-to-speech settings for spoken replies without a network connection.
8. Turn on Airplane mode and test a text conversation.

## Current command-control scope

The local command router currently supports opening selected installed apps, Home, Back, and typing into a focused field when Accessibility is enabled. It does not yet provide unrestricted control of every app or protected Android setting. Sensitive actions must not be performed without explicit user confirmation.

## Build

GitHub Actions downloads llama.cpp at build time, configures the Android NDK for arm64-v8a, and builds the APK. The large GGUF model is downloaded separately by the app and is not bundled inside the APK.

## Privacy

The language model runs on the phone. The INTERNET permission is used for the one-time model download; the inference engine does not send prompts to an online service. The model is stored in app-specific external files.
