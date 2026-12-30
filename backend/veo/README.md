# Pixo Veo backend (Cloud Run)

The Android app calls this service for Veo generation. Gemini credentials stay in
Google Secret Manager and are never sent to the app. Every generation, status,
and download request requires a valid Firebase App Check token and a Firebase
Authentication ID token for the requesting user. Generation and download also
consume one-time App Check tokens to reduce replay risk.

Each diagnostic request uses a limited-use App Check token and the authenticated user's Firebase ID token. Status polling uses a standard App Check token to avoid repeated attestation during polling. The download endpoint returns a fixed 256 KiB payload; the upload endpoint accepts only a non-empty `application/octet-stream` body up to 256 KiB and returns the byte count. Both operations share a Firestore-backed diagnostic quota of four requests per user per minute (one complete download/upload test uses two requests). Payloads are discarded and are not stored. The endpoint is intended only for an explicit user-triggered diagnostic; it is not a general-purpose file-transfer API.

## Configure Firebase

1. Create/register the Android app in a Firebase project using application ID
   `com.pixoapp.android`.
2. Enable App Check for the Android app and select Play Integrity. Register the
   Play signing certificate with Play Integrity before distributing through Play.
3. In Firebase Console → Authentication → Sign-in method, enable **Anonymous**.
   The app creates a Firebase anonymous user when Veo is first used; no sign-in
   screen is shown. Clearing app data or reinstalling can lose that anonymous
   identity and its ability to resume prior operations unless account linking is
   added later.
4. Create a Cloud Firestore database in the same Firebase project (production
   mode is recommended). The backend stores the owner UID and operation name in
   the `veo_operations` collection; the Android client does not access this
   collection directly. The repository's `firestore.rules` denies all direct
   client reads/writes; deploy these rules before enabling the app.
5. Record the Firebase app ID, Web API key, and project ID. The app ID and
   API key are public Firebase configuration values, not secrets.
6. Grant the Cloud Run runtime service account the Firebase App Check Token
   Verifier role (`roles/firebaseappcheck.tokenVerifier`) so the Admin SDK can
   consume limited-use tokens for replay protection.

For local development, debug builds use Firebase App Check's **debug provider**;
release builds use **Play Integrity**. Run the debug build once and find the
debug token in Android Logcat. Register that token under Firebase Console →
App Check → your Android app → Manage debug tokens. Keep the token private:
never commit it, include it in an APK, or send it in chat. A debug token is only
for explicitly allow-listed development devices. Play Integrity still needs the
correct Android app registration and Play signing certificate for production.

## Deploy the backend

Use a billing-enabled Google Cloud project. Enable Cloud Run, Cloud Build,
Artifact Registry, Secret Manager, and the Generative Language API. Restrict the
Gemini API key to the Generative Language API and configure provider quotas and
billing alerts.

```sh
export GCP_PROJECT_ID="replace-with-your-gcp-project-id"
export GCP_REGION="replace-with-your-region"
export FIREBASE_APP_ID="replace-with-your-firebase-app-id"
export FIREBASE_PROJECT_ID="$GCP_PROJECT_ID"

gcloud config set project "$GCP_PROJECT_ID"
# Authenticate the Firebase CLI before deploying the deny-by-default rules.
(cd backend/veo && npx --yes firebase-tools@16.0.1 deploy --only firestore:rules \
  --project "$GCP_PROJECT_ID" --config firebase.json)
gcloud secrets create pixo-gemini-api-key
read -rs -p 'Gemini API key: ' GEMINI_API_KEY
printf '\n'
printf '%s' "$GEMINI_API_KEY" | gcloud secrets versions add pixo-gemini-api-key \
  --data-file=-
unset GEMINI_API_KEY
gcloud iam service-accounts create pixo-veo-runtime
gcloud secrets add-iam-policy-binding pixo-gemini-api-key \
  --member="serviceAccount:pixo-veo-runtime@${GCP_PROJECT_ID}.iam.gserviceaccount.com" \
  --role=roles/secretmanager.secretAccessor
gcloud projects add-iam-policy-binding "$GCP_PROJECT_ID" \
  --member="serviceAccount:pixo-veo-runtime@${GCP_PROJECT_ID}.iam.gserviceaccount.com" \
  --role=roles/datastore.user
gcloud projects add-iam-policy-binding "$GCP_PROJECT_ID" \
  --member="serviceAccount:pixo-veo-runtime@${GCP_PROJECT_ID}.iam.gserviceaccount.com" \
  --role=roles/firebaseappcheck.tokenVerifier
gcloud projects add-iam-policy-binding "$GCP_PROJECT_ID" \
  --member="serviceAccount:pixo-veo-runtime@${GCP_PROJECT_ID}.iam.gserviceaccount.com" \
  --role=roles/firebaseauth.viewer
gcloud firestore fields ttls update expiresAt \
  --collection-group=veo_rate_limits \
  --database="(default)" \
  --enable-ttl
gcloud run deploy pixo-veo \
  --source backend/veo \
  --region "$GCP_REGION" \
  --allow-unauthenticated \
  --service-account="pixo-veo-runtime@${GCP_PROJECT_ID}.iam.gserviceaccount.com" \
  --set-secrets GEMINI_API_KEY=pixo-gemini-api-key:latest \
  --set-env-vars "FIREBASE_APP_ID=${FIREBASE_APP_ID},FIREBASE_PROJECT_ID=${FIREBASE_PROJECT_ID}" \
  --min 0 \
  --max 3 \
  --concurrency 20 \
  --timeout 3600
```

Cloud Run must be public at the transport layer because mobile clients cannot use
Google Cloud IAM credentials. The service itself verifies Firebase App Check on
every generation, status, and download request. Generation and download requests
use limited-use App Check tokens; the backend consumes these tokens and rejects
replays. Firebase documents this replay-protection capability as a beta feature,
so validate availability and latency in the target Firebase project before rollout. Status polling uses standard App Check tokens to avoid minting a fresh
attestation for every poll. The runtime service account therefore needs the
`roles/firebaseappcheck.tokenVerifier` role. The configured Cloud Run concurrency
and instance maximum bound service-level parallelism but do not replace per-user
concurrency limits or managed DDoS protection. Keep the Gemini API key restricted,
monitor Cloud Run and Gemini quotas, and configure billing alerts; App Check is
app attestation, not user authentication.

## Production security requirements

App Check attests that a request comes from an allowed app; it does **not**
authenticate an individual user. The backend additionally verifies Firebase
Authentication ID tokens and stores each generated operation's owner UID in
Firestore. Status and download requests check that owner before contacting the
video provider. Operation names are not authorization secrets. These controls
require Anonymous sign-in to be enabled, a Firestore database to exist, and the
Cloud Run runtime service account to have `roles/datastore.user`,
`roles/firebaseappcheck.tokenVerifier`, and `roles/firebaseauth.viewer` (the latter
supports revoked-token checks); a missing
configuration fails closed.

Firestore Security Rules deny all direct client access to Veo backend records;
the trusted Cloud Run Admin SDK accesses them using its service identity. Deploy
`firestore.rules` with the command above before enabling the Android feature.
Authenticated requests also use Firestore transactions for distributed
per-user quotas: 90 requests and 4 generation starts per one-minute bucket. The
`veo_rate_limits` collection uses an `expiresAt` field; enable Firestore TTL for
that field with the command above. The in-process source-address limiter remains
an additional best-effort safeguard only. It is not a distributed DDoS defense;
before broad public production, add managed gateway protection, concurrency
controls, provider spending limits, and billing alerts.

## Run backend security tests

The normal `npm test` command runs the deterministic unit tests. A Firestore
Emulator integration test is also included and is skipped unless
`FIRESTORE_EMULATOR_HOST` is set. To run the suite against a local emulator
(after installing the Firebase CLI):

```sh
npx --yes firebase-tools@16.0.1 emulators:exec --only firestore --project demo-pixo-security --config firebase.json "npm test"
```

The Android CI starts the Firestore Emulator using JDK 25 and runs the full
backend test suite inside `emulators:exec`. The emulator test exercises concurrent
generation quota transactions and cross-user operation ownership against
Firestore itself. Emulator behavior is not identical to production Firestore;
validate indexes, TTL, IAM and contention behavior in a staging Firebase project
before production rollout. App Check replay protection also requires the runtime
service-account role above and supported Play Integrity limited-use tokens.

## Configure Android builds

Set these Gradle properties in an untracked `~/.gradle/gradle.properties` file,
or pass them as `-P` arguments in a controlled release build:

```properties
pixoVeoBackendUrl=https://your-service.run.app
pixoFirebaseAppId=1:project-number:android:app-hash
pixoFirebaseApiKey=your-firebase-web-api-key
pixoFirebaseProjectId=your-firebase-project-id
```

Do not put the Gemini API key in Gradle properties, the APK, or GitHub Actions
build variables. Store it only in Secret Manager. Missing Firebase/backend
configuration disables Veo with an explicit error rather than falling back to a
direct Gemini API call.

## Signed Play release

For the manual `Build signed Pixo Play bundle` workflow, add these GitHub
repository secrets: `ANDROID_KEYSTORE_BASE64`, `ANDROID_KEYSTORE_PASSWORD`,
`ANDROID_KEY_ALIAS`, and `ANDROID_KEY_PASSWORD`. Add the four non-secret Firebase
and backend values above as repository variables named
`PIXO_VEO_BACKEND_URL`, `PIXO_FIREBASE_APP_ID`,
`PIXO_FIREBASE_API_KEY`, and `PIXO_FIREBASE_PROJECT_ID`. Keep the keystore
and its passwords out of the repository and chat. The workflow produces a signed
Android App Bundle; Google Play App Signing and store listing/review still need
to be completed in Play Console.

## Background processing

Veo generation and video export use persistent long-running WorkManager jobs with
foreground notifications. Veo uses the data-sync service type; video export uses
the media-processing type on Android 15+ and falls back to data-sync on older
versions. Work resumes after ordinary process/network interruption; Android can
still stop work if the user force-stops the app or revokes required permissions.
