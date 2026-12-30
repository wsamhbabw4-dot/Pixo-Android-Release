#!/usr/bin/env bash
# Provision and deploy the Pixo Veo backend. Run from the repository root.
# Default mode is read-only. Production changes require --apply and an exact
# project-ID confirmation. Public Cloud Run ingress requires an explicit flag.
set -Eeuo pipefail

usage() {
  cat <<'USAGE'
Usage:
  bash backend/veo/deploy.sh
  bash backend/veo/deploy.sh --apply --allow-public-ingress
  bash backend/veo/deploy.sh --apply --allow-public-ingress --rotate-gemini-key

Options:
  --apply                 Apply the displayed Google Cloud/Firebase changes.
  --allow-public-ingress  Explicitly allow unauthenticated Cloud Run transport.
                          Protected API routes still require Firebase Auth + App Check.
  --rotate-gemini-key     Add a new Secret Manager version (requires --apply).
  --help                  Show this help.

Without --apply, the script performs preflight checks only and makes no changes.
USAGE
}

APPLY=false
ALLOW_PUBLIC_INGRESS=false
ROTATE_GEMINI_KEY=false
while (($#)); do
  case "$1" in
    --apply) APPLY=true ;;
    --allow-public-ingress) ALLOW_PUBLIC_INGRESS=true ;;
    --rotate-gemini-key) ROTATE_GEMINI_KEY=true ;;
    --help|-h) usage; exit 0 ;;
    *) echo "Unknown option: $1" >&2; usage >&2; exit 2 ;;
  esac
  shift
done

if [[ "$ROTATE_GEMINI_KEY" == true && "$APPLY" != true ]]; then
  echo "--rotate-gemini-key requires --apply." >&2
  exit 2
fi
if [[ "$APPLY" == true && "$ALLOW_PUBLIC_INGRESS" != true ]]; then
  echo "Deployment requires explicit --allow-public-ingress because Cloud Run is public at the transport layer." >&2
  exit 2
fi

: "${GCP_PROJECT_ID:?Set GCP_PROJECT_ID to the Firebase/GCP project ID}"
: "${GCP_REGION:?Set GCP_REGION to the intended Cloud Run region}"
: "${FIREBASE_APP_ID:?Set FIREBASE_APP_ID to the registered Android Firebase App ID}"
: "${FIREBASE_PROJECT_ID:?Set FIREBASE_PROJECT_ID (normally equal to GCP_PROJECT_ID)}"

[[ "$GCP_PROJECT_ID" == "$FIREBASE_PROJECT_ID" ]] || {
  echo "GCP_PROJECT_ID and FIREBASE_PROJECT_ID must match." >&2
  exit 1
}
[[ "$FIREBASE_APP_ID" =~ ^[0-9]+:[0-9]+:android:[[:alnum:]]+$ ]] || {
  echo "FIREBASE_APP_ID does not look like a Firebase Android App ID." >&2
  exit 1
}

for command_name in gcloud npx jq npm; do
  command -v "$command_name" >/dev/null || {
    echo "Required command not found: $command_name" >&2
    exit 1
  }
done

gcloud auth list --filter=status:ACTIVE --format='value(account)' | grep -q . || {
  echo "No active Google Cloud account. Authenticate with: gcloud auth login" >&2
  exit 1
}

echo "Checking Firebase CLI access to project $FIREBASE_PROJECT_ID..."
firebase_projects_json="$(npx --yes firebase-tools@16.0.1 projects:list --json)"
jq -e --arg project "$FIREBASE_PROJECT_ID" \
  '.. | objects | select(.projectId? == $project)' \
  <<< "$firebase_projects_json" >/dev/null || {
    echo "The Firebase CLI account cannot see project $FIREBASE_PROJECT_ID. Run 'npx firebase-tools login' with an account that has access." >&2
    exit 1
  }

billing="$(gcloud billing projects describe "$GCP_PROJECT_ID" --format='value(billingEnabled)' 2>/dev/null || true)"
[[ "$billing" == "True" || "$billing" == "true" ]] || {
  echo "Billing is not enabled or cannot be verified for $GCP_PROJECT_ID." >&2
  exit 1
}

required_services=(
  run.googleapis.com
  cloudbuild.googleapis.com
  artifactregistry.googleapis.com
  secretmanager.googleapis.com
  firestore.googleapis.com
  firebaseappcheck.googleapis.com
  identitytoolkit.googleapis.com
  generativelanguage.googleapis.com
)
enabled_services="$(gcloud services list --enabled --project="$GCP_PROJECT_ID" --format='value(config.name)')"
missing_services=()
for service in "${required_services[@]}"; do
  if ! grep -Fxq "$service" <<< "$enabled_services"; then
    missing_services+=("$service")
  fi
done

firestore_api_enabled=false
if grep -Fxq "firestore.googleapis.com" <<< "$enabled_services"; then
  firestore_api_enabled=true
fi

secret_exists=false
if gcloud secrets describe pixo-gemini-api-key --project="$GCP_PROJECT_ID" >/dev/null 2>&1; then
  secret_exists=true
fi
active_secret_versions=""
if [[ "$secret_exists" == true ]]; then
  active_secret_versions="$(gcloud secrets versions list pixo-gemini-api-key \
    --project="$GCP_PROJECT_ID" --filter='state=ENABLED' --format='value(name)' 2>/dev/null || true)"
fi
needs_gemini_key=false
if [[ "$secret_exists" != true || -z "$active_secret_versions" || "$ROTATE_GEMINI_KEY" == true ]]; then
  needs_gemini_key=true
fi

echo
echo "Pixo Veo deployment preflight"
echo "  Project: $GCP_PROJECT_ID"
echo "  Region:  $GCP_REGION"
echo "  Firebase Android App ID: $FIREBASE_APP_ID"
echo "  Billing: enabled"
if (("${#missing_services[@]}" > 0)); then
  echo "  APIs to enable:"
  printf '    - %s\n' "${missing_services[@]}"
else
  echo "  APIs: all required APIs are enabled"
fi
if [[ "$firestore_api_enabled" == true ]]; then
  if gcloud firestore databases describe --database='(default)' \
    --project="$GCP_PROJECT_ID" >/dev/null 2>&1; then
    echo "  Firestore (default): found"
  else
    echo "  Firestore (default): NOT FOUND; create it in Firebase Console and choose its location before deployment."
    if [[ "$APPLY" == true ]]; then
      echo "Create the Firestore (default) database first; no deployment was performed." >&2
      exit 1
    fi
  fi
else
  echo "  Firestore (default): cannot verify until firestore.googleapis.com is enabled"
fi
if [[ "$needs_gemini_key" == true ]]; then
  echo "  Gemini secret: a key is required for initial provisioning or explicit rotation"
else
  echo "  Gemini secret: existing enabled version will be preserved"
fi
echo "  Cloud Run ingress: public transport; protected API routes enforce Firebase Auth + App Check"
echo "  IAM: ensure the runtime service account has only the roles listed in the deployment section"

if [[ "$APPLY" != true ]]; then
  echo
  echo "Preflight only. No Google Cloud or Firebase resources were changed."
  echo "After reviewing the project, run with --apply --allow-public-ingress to proceed."
  exit 0
fi

if [[ ! -t 0 ]]; then
  echo "Interactive confirmation is required; refusing to apply in a non-interactive session." >&2
  exit 1
fi
echo
read -r -p "Type the exact project ID '$GCP_PROJECT_ID' to authorize these changes: " confirmation
[[ "$confirmation" == "$GCP_PROJECT_ID" ]] || {
  echo "Project confirmation did not match. No changes were applied." >&2
  exit 1
}

if [[ "$needs_gemini_key" == true ]]; then
  if [[ -z "${GEMINI_API_KEY:-}" ]]; then
    read -rsp "Gemini API key (input hidden): " GEMINI_API_KEY
    printf '\n'
  fi
  [[ -n "${GEMINI_API_KEY:-}" ]] || {
    echo "Gemini API key cannot be empty." >&2
    exit 1
  }
fi

# All mutating Google Cloud commands are explicitly scoped to this project.
if (("${#missing_services[@]}" > 0)); then
  gcloud services enable "${missing_services[@]}" --project="$GCP_PROJECT_ID"
fi

gcloud firestore databases describe --database='(default)' \
  --project="$GCP_PROJECT_ID" >/dev/null || {
    echo "Create the Firestore (default) database in Firebase Console, choose its location, then rerun." >&2
    exit 1
  }

# Deploy deny-by-default client rules only after Firebase CLI access was verified.
(cd backend/veo && npx --yes firebase-tools@16.0.1 deploy --only firestore:rules \
  --project "$FIREBASE_PROJECT_ID" --config firebase.json)

if [[ "$secret_exists" != true ]]; then
  gcloud secrets create pixo-gemini-api-key \
    --replication-policy=automatic --project="$GCP_PROJECT_ID"
fi
if [[ "$needs_gemini_key" == true ]]; then
  printf '%s' "$GEMINI_API_KEY" | gcloud secrets versions add pixo-gemini-api-key \
    --data-file=- --project="$GCP_PROJECT_ID"
  unset GEMINI_API_KEY
fi

SA_NAME="pixo-veo-runtime"
SA_EMAIL="$SA_NAME@$GCP_PROJECT_ID.iam.gserviceaccount.com"
if ! gcloud iam service-accounts describe "$SA_EMAIL" --project="$GCP_PROJECT_ID" >/dev/null 2>&1; then
  gcloud iam service-accounts create "$SA_NAME" \
    --display-name="Pixo Veo Cloud Run runtime" --project="$GCP_PROJECT_ID"
fi

gcloud secrets add-iam-policy-binding pixo-gemini-api-key \
  --member="serviceAccount:$SA_EMAIL" --role=roles/secretmanager.secretAccessor \
  --project="$GCP_PROJECT_ID"
for role in roles/datastore.user roles/firebaseappcheck.tokenVerifier roles/firebaseauth.viewer; do
  gcloud projects add-iam-policy-binding "$GCP_PROJECT_ID" \
    --member="serviceAccount:$SA_EMAIL" --role="$role" --quiet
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
gcloud run services describe pixo-veo --region "$GCP_REGION" --project="$GCP_PROJECT_ID" \
  --format='value(status.url)'
