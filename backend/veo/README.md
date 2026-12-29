# Pixo Veo backend (Cloud Run)

The Android app calls this service for Veo generation. Gemini credentials stay in
Google Secret Manager and are never sent to the app. Every generation, status,
and download request requires a valid Firebase App Check token and a Firebase
Authentication ID token for the requesting user.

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
   collection directly.
5. Record the Firebase app ID, Web API key, project ID, and numeric project number.
   The app ID and API key are public Firebase configuration values, not secrets.

## Deploy the backend

Use a billing-enabled Google Cloud project. Enable Cloud Run, Cloud Build,
Artifact Registry, Secret Manager, and the Generative Language API. Restrict the
Gemini API key to the Generative Language API and configure provider quotas and
billing alerts.

```sh
export GCP_PROJECT_ID="replace-with-your-gcp-project-id"
export GCP_REGION="replace-with-your-region"
export FIREBASE_PROJECT_NUMBER="replace-with-your-firebase-project-number"
export FIREBASE_APP_ID="replace-with-your-firebase-app-id"
export FIREBASE_PROJECT_ID="$GCP_PROJECT_ID"

gcloud config set project "$GCP_PROJECT_ID"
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
  --set-env-vars "FIREBASE_PROJECT_NUMBER=${FIREBASE_PROJECT_NUMBER},FIREBASE_APP_ID=${FIREBASE_APP_ID},FIREBASE_PROJECT_ID=${FIREBASE_PROJECT_ID}" \
  --min 0 \
  --max 3 \
  --timeout 3600
```

Cloud Run must be public at the transport layer because mobile clients cannot use
Google Cloud IAM credentials. The service itself verifies Firebase App Check on
every generation, status, and download request. Keep the Gemini API key restricted,
monitor Cloud Run and Gemini quotas, and configure billing alerts; App Check is
app attestation, not user authentication.

## Production security requirements

App Check attests that a request comes from an allowed app; it does **not**
authenticate an individual user. The backend additionally verifies Firebase
Authentication ID tokens and stores each generated operation's owner UID in
Firestore. Status and download requests check that owner before contacting the
video provider. Operation names are not authorization secrets. These controls
require Anonymous sign-in to be enabled, a Firestore database to exist, and the
Cloud Run runtime service account to have `roles/datastore.user`; a missing
configuration fails closed.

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
npx firebase-tools emulators:exec --only firestore --project demo-pixo-security "npm test"
```

The emulator test exercises concurrent generation quota transactions and
cross-user operation ownership against Firestore itself. The regular CI job
does not start the emulator, so a skipped emulator test is not evidence of a
successful Firestore integration run.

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
