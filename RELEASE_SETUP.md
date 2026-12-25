# Google Play Production Release Setup

This project is configured for one production Android package:
`com.pixoapp.android`.
The app's minimum Android version is Android 6.0 (API 23). Health Connect
requires Android 8.0 (API 26) or later; its panel is only loaded on supported
devices. Project editing and video tools remain available on Android 6 and 7.

## AI features

- Gemini: enter a personal Gemini API key in the app's AI settings.
- OpenAI: enter a personal OpenAI API key in the app's AI settings.
- Custom provider: provide an HTTPS endpoint and optional bearer key.
- Local project editing, video trimming, overlays, export, and library features work without a network connection.

## Production Play signing

Create one 2048-bit RSA signing key and keep it private:

```bash
keytool -genkeypair -v -keystore pixo-release.jks -alias pixo-release -keyalg RSA -keysize 2048 -validity 10000
```

Configure these GitHub Actions secrets only in the repository's protected production environment:

- `ANDROID_KEYSTORE_BASE64`
- `ANDROID_KEYSTORE_PASSWORD`
- `ANDROID_KEY_ALIAS`
- `ANDROID_KEY_PASSWORD`

Optional Firebase/Veo repository variables:

- `PIXO_VEO_BACKEND_URL`
- `PIXO_FIREBASE_APP_ID`
- `PIXO_FIREBASE_API_KEY`
- `PIXO_FIREBASE_PROJECT_ID`

The upload key must not be committed to Git or shared in chat. Google Play App Signing manages the app signing key; the upload key is used only to sign bundles uploaded to Play.

## Health Connect

Pixo requests read-only access to steps and heart-rate records. It does not write health records and does not send Health Connect data to AI or video providers. Google Play requires a Health Apps declaration, a publicly accessible privacy policy, and an account with Health Connect declarations before publishing.

## Build commands

```bash
./gradlew clean testDebugUnitTest lint assembleRelease
./gradlew clean bundleRelease
```
