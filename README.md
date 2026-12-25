# FATEH JARVIS

Android personal assistant for POCO X7 Pro / Android 12+.

## Current foundation (0.1.0)
- Dark futuristic interface.
- Gemini API connection (enter your key inside the app).
- Android system speech recognition entry point.
- Android Text-to-Speech response.
- Accessibility service registration and permission hand-off.
- GitHub Actions debug APK build.

## Build
GitHub Actions builds a debug APK on every push to `main` and on manual dispatch. Download it from the workflow run's Artifacts section.

## Setup
1. Install the APK.
2. Open the app and enter your Gemini API key.
3. Save the key.
4. Enable FATEH JARVIS in Android Accessibility settings only if you want to test accessibility features.

## Security notes
The API key is stored in app-private preferences on the device, but a key embedded in or used by a client app can still be extracted by a determined attacker. Restrict the key in Google AI Studio and do not commit it to this repository. A private proxy backend is recommended before public distribution.

## Roadmap
- Verified command planner and step-by-step UI automation.
- Explicit confirmation gate for sensitive actions.
- Arabic / Algerian dialect assistant persona.
- Foreground wake-word service ("Jarvis") with clear microphone indicator and Android background restrictions respected.
- Optional premium neural voice provider.
- Gmail integration through a separate OAuth flow.
