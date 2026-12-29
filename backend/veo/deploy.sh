#!/usr/bin/env bash
# Provision and deploy the Pixo Veo backend. Run from the repository root.
# Prerequisites: gcloud, Node.js/npm, npx, jq, an authenticated operator,
# an existing billing-enabled GCP project, Firebase project, and Firestore DB.
set -Eeuo pipefail

: "${GCP_PROJECT_ID:?Set GCP_PROJECT_ID to the Firebase/GCP project ID}"
: "${GCP_REGION:?Set GCP_REGION to the intended Cloud Run/Firestore region}"
: "${FIREBASE_APP_ID:?Set FIREBASE_APP_ID to the registered Android Firebase App ID}"
: "${FIREBASE_PROJECT_ID:?Set FIREBASE_PROJECT_ID (normally equal to GCP_PROJECT_ID)}"
[[ "$GCP_PROJECT_ID" == "$FIREBASE_PROJECT_ID" ]] || {
  echo "GCP_PROJECT_ID and FIREBASE_PROJECT_ID must match." >&2; exit 1;
}
[[ "$FIREBASE_APP_ID" =~ ^[0-9]+:[0-9]+:android:[[:alnum:]]+$ ]] || {
  echo "FIREBASE_APP_ID does not look like a Firebase Android App ID." >&2; exit 1;
}

command -v gcloud >/dev/null
command -v npx >/dev/null
command -v jq >/dev/null
command -v npm >/dev/null

gcloud auth list --filter=status:ACTIVE --format='value(account)' | grep -q . || {
  echo "Authenticate first with: gcloud auth login" >&2; exit 1;
}
gcloud config set project "$GCP_PROJECT_ID" >/dev/null

billing="$(gcloud billing projects describe "$GCP_PROJECT_ID" --format='value(billingEnabled)' 2>/dev/null || true)"
[[ "$billing" == "True" || "$billing" == "true" ]] || {
  echo "Billing is not enabled or cannot be verified for $GCP_PROJECT_ID. Enable billing first." >&2
  exit 1
}

gcloud services enable \
  run.googleapis.com cloudbuild.googleapis.com artifactregistry.googleapis.com \
  secretmanager.googleapis.com firestore.googleapis.com firebaseappcheck.googleapis.com \
  identitytoolkit.googleapis.com generativelanguage.googleapis.com

# Firestore database creation and location are deliberately left to the project owner.
gcloud firestore databases describe --database='(default)' --project="$GCP_PROJECT_ID" >/dev/null || {
  echo "Create the Firestore (default) database in the Firebase console, choose its location carefully, then rerun." >&2
  exit 1
}

# Deploy deny-by-default client rules before exposing the backend.
(cd backend/veo && npx --yes firebase-tools@16.0.1 deploy --only firestore:rules \
  --project "$GCP_PROJECT_ID" --config firebase.json)

# Create the secret container if needed; never put the value in command arguments or Git.
if ! gcloud secrets describe pixo-gemini-api-key --project="$GCP_PROJECT_ID" >/dev/null 2>&1; then
  gcloud secrets create pixo-gemini-api-key --replication-policy=automatic --project="$GCP_PROJECT_ID"
fi
if [[ -z "${GEMINI_API_KEY:-}" ]]; then
  read -rsp "Gemini API key (input hidden): " GEMINI_API_KEY
  printf '\n'
fi
[[ -n "$GEMINI_API_KEY" ]] || { echo "Gemini API key cannot be empty." >&2; exit 1; }
printf '%s' "$GEMINI_API_KEY" | gcloud secrets versions add pixo-gemini-api-key \
  --data-file=- --project="$GCP_PROJECT_ID"
unset GEMINI_API_KEY

SA_NAME="pixo-veo-runtime"
SA_EMAIL="$SA_NAME@$GCP_PROJECT_ID.iam.gserviceaccount.com"
if ! gcloud iam service-accounts describe "$SA_EMAIL" --project="$GCP_PROJECT_ID" >/dev/null 2>&1; then
  gcloud iam service-accounts create "$SA_NAME" --display-name="Pixo Veo Cloud Run runtime" --project="$GCP_PROJECT_ID"
fi

gcloud secrets add-iam-policy-binding pixo-gemini-api-key \
  --member="serviceAccount:$SA_EMAIL" --role=roles/secretmanager.secretAccessor \
  --project="$GCP_PROJECT_ID"
for role in roles/datastore.user roles/firebaseappcheck.tokenVerifier roles/firebaseauth.viewer; do
  gcloud projects add-iam-policy-binding "$GCP_PROJECT_ID" \
    --member="serviceAccount:$SA_EMAIL" --role="$role" --quiet >/dev/null
done

gcloud firestore fields ttls update expiresAt --collection-group=veo_rate_limits \
  --database="(default)" --enable-ttl --project="$GCP_PROJECT_ID"

gcloud run deploy pixo-veo --source backend/veo --region "$GCP_REGION" \
  --project="$GCP_PROJECT_ID" --allow-unauthenticated \
  --service-account="$SA_EMAIL" \
  --set-secrets="GEMINI_API_KEY=pixo-gemini-api-key:latest" \
  --set-env-vars="FIREBASE_APP_ID=$FIREBASE_APP_ID,FIREBASE_PROJECT_ID=$FIREBASE_PROJECT_ID" \
  --min 0 --max 3 --concurrency 20 --timeout 3600

echo
echo "Deployment command completed. Verify /healthz and authenticated Firebase Auth + App Check flows before release."
gcloud run services describe pixo-veo --region "$GCP_REGION" --project "$GCP_PROJECT_ID" \
  --format='value(status.url)'
