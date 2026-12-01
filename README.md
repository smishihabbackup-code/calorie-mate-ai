# CalorieMate AI (Android source)

Native Android starter project using Kotlin, Jetpack Compose, Room and a configurable OpenAI-compatible chat-completions API.

## Features in this starter
- Bangla/English food entry and AI nutrition estimate
- Review estimated calories, protein, carbs, fat and advice before saving
- Local Room database; saved entries remain on device and can be deleted
- Daily calorie dashboard and macro totals
- Configurable API endpoint, API key and model
- API key stored using AndroidX EncryptedSharedPreferences

## Build
1. Install Android Studio (Ladybug or newer) and JDK 17.
2. Open this folder in Android Studio and allow Gradle sync.
3. Run on an Android 8.0+ device/emulator.

The project uses Android Gradle Plugin 8.7.3, Kotlin 2.0.21, compileSdk 35. If Android Studio asks for SDK 35, install it from SDK Manager.

## API compatibility
Settings expects an HTTPS OpenAI-compatible endpoint that accepts:
- `Authorization: Bearer YOUR_KEY`
- `POST` JSON body with `model`, `messages`, `temperature`
- Response at `choices[0].message.content`, containing JSON with keys:
  `food_name`, `quantity`, `calories`, `protein_g`, `carbs_g`, `fat_g`, `advice`

The prompt requests approximate values for typical Bangladeshi foods. AI nutrition values are estimates; portion size, cooking oil, recipe and preparation can materially change results. Review before saving.

## Important security note
This starter keeps the key encrypted on the device, but a client-side app cannot fully protect a provider secret from a determined attacker or a compromised device. For a public production release, put the provider key behind your own backend/proxy, add authentication and rate limits, and have the app call your backend. Never commit a real API key to source control.

## Current scope / next build items
This is the first runnable source-code foundation, not a finished Play Store release. Weight history, weekly/monthly charts, editing entries, custom targets persistence, export/backup, photo input, and backend-proxy support are planned follow-ups.
