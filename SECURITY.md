# Pixo Security

**Official program name:** Pixo Security — protection for Pixo from the inside out.

Pixo Security is the project’s security program covering the Android app, backend services and APIs, local files and secrets, and connections to AI providers. Its principles are layered safeguards, privacy by default, identity and data protection, abuse resistance, responsible monitoring, and continuous security testing before releases.

This is the program charter and current baseline, not a certification, independent audit, or claim that all planned controls are implemented. The controls and gaps below describe the current repository state; planned protections must not be represented as shipped until implemented and verified.
## Controls currently present

The following are implemented safeguards, not a guarantee against compromise:

- Android release builds enable R8 code shrinking and resource shrinking.
- Android backup is disabled in the application manifest.
- User-supplied AI and Meshy API keys are stored with AndroidX EncryptedSharedPreferences.
- Veo requests require both a Firebase App Check token and a Firebase Authentication ID token verified server-side; generation and download consume limited-use App Check tokens to reject replay.
- Veo generation operation ownership is stored in Firestore; status and download requests are denied unless the verified UID owns the operation. Firestore Security Rules deny all direct client access to backend-owned records.
- Authenticated Veo requests use Firestore transactional per-user quotas of 90 requests and 4 generation starts per minute; the source-address limiter remains a best-effort supplemental control.
- Veo request bodies are size-limited and prompts, aspect ratios, resolutions, and operation names are validated.
- Veo download URLs are restricted to HTTPS on generativelanguage.googleapis.com; redirects are rejected.
- Veo provider JSON responses are size-limited; video downloads require MP4 content and are capped at 200 MiB while streaming.
- Veo backend HTTP request/header timeouts and per-source in-memory throttling are configured.
- CI checks Android unit tests, Android lint, a debug build, Veo backend tests, a high-severity npm audit of backend production dependencies, and a Firestore Emulator integration test. The emulator test runs through the Firebase CLI with JDK 25.
- CodeQL scans Kotlin/Java and JavaScript/TypeScript source.

## Security gaps and planned work

The following items remain open; do not describe Pixo Security as complete until the applicable controls are implemented and verified.

1. **Veo deployment prerequisites:** Enable Firebase Anonymous Authentication, create the Firestore database, deploy the deny-by-default `backend/veo/firestore.rules`, and grant the Cloud Run runtime service account the least-privilege Firestore, App Check, and Firebase Auth viewer roles documented in `backend/veo/README.md`. Anonymous identities can be lost after app data is cleared or the app is reinstalled; account linking is not yet implemented.
2. **Abuse and spend protection:** Firestore-backed per-user request/generation quotas are implemented, but the source-address limiter is best-effort only. Add managed gateway DDoS protection, per-user concurrency limits, provider hard quotas, and billing alerts before broad public production.
3. **Replay-protection deployment:** The backend consumes limited-use App Check tokens for generation and download. Grant the Cloud Run runtime service account `roles/firebaseappcheck.tokenVerifier`; confirm Play Integrity is configured and test token consumption on real supported devices before enabling production traffic.
4. **Secrets and public repository hygiene:** Keep Gemini server credentials and Android signing material in a managed secret store/protected CI environment. Rotate any credential ever committed or exposed. Never place provider private keys in BuildConfig, APKs, logs, crash reports, or client source.
5. **Custom AI endpoints:** User-configured endpoints intentionally allow HTTPS destinations. Keep redirects disabled, validate response sizes and content types, and clearly warn users that prompts and API keys are sent to the endpoint they choose.
6. **Supply-chain review:** GitHub Actions workflows pin external actions to immutable commit SHAs. Extend automated dependency vulnerability/SBOM checks to Android/Gradle dependencies and update stale or vulnerable Android, Firebase, and Node dependencies.
7. **Operational security:** Put the backend behind managed HTTPS ingress, use least-privilege service identities, restrict secret access, centralize redacted audit logs, monitor abuse and spend, and define incident/credential-rotation procedures.

## Release gates

- No known critical/high dependency or CodeQL findings remain unexplained.
- Android unit tests, lint, and release build complete successfully.
- Backend tests cover Firebase bearer-token verification, App Check token consumption/replay handling, operation ownership, cross-user denial, and per-user request/generation quota boundaries. CI runs Firestore Emulator integration tests for concurrent transactions and ownership. Real Play Integrity attestation, replay-token consumption against Firebase, and provider/download edge cases still require staging/device tests.
- Firestore per-user quotas are implemented; concurrency controls, provider hard quotas, billing alerts, and managed gateway protection are required before broad public Veo access.
- A signed release is reviewed and tested on supported Android versions and representative devices.
- Privacy disclosures accurately describe data sent to AI providers and custom endpoints.

## Reporting

Do not publish exploit details or credentials in public issues. Report suspected vulnerabilities privately to the repository maintainers.

## Reference documentation

- [Firebase App Check custom backend verification and replay protection](https://firebase.google.com/docs/app-check/custom-resource-backend)
- [Firebase App Check Android custom backend tokens](https://firebase.google.com/docs/app-check/android/custom-resource)
- [Firebase App Check Token Verifier IAM role](https://docs.cloud.google.com/iam/docs/roles-permissions/firebaseappcheck)
- [Firebase Authentication Viewer IAM role](https://docs.cloud.google.com/iam/docs/roles-permissions/firebaseauth)
- [Firestore transaction contention and isolation](https://firebase.google.com/docs/firestore/transaction-data-contention)
