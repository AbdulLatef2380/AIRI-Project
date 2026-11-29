#!/usr/bin/env bash
# Generates public/.well-known/assetlinks.json for Android App Links (OAuth redirect).
# Usage: scripts/generate-assetlinks.sh <applicationId> <SHA-256 fingerprint, AA:BB:...>
# Use the fingerprint of the Play App Signing key (Play Console > App integrity), not the upload key.
set -euo pipefail
APP_ID="${1:?applicationId required}"
FP="${2:?SHA-256 fingerprint required}"
if ! [[ "$FP" =~ ^([0-9A-Fa-f]{2}:){31}[0-9A-Fa-f]{2}$ ]]; then
  echo "fingerprint must be 32 colon-separated hex bytes" >&2; exit 1
fi
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
sed -e "s|__APPLICATION_ID__|$APP_ID|" -e "s|__SHA256_FINGERPRINT__|$(echo "$FP" | tr a-f A-F)|" \
  "$ROOT/public/.well-known/assetlinks.json.template" > "$ROOT/public/.well-known/assetlinks.json"
echo "wrote public/.well-known/assetlinks.json (deploy: firebase deploy --only hosting)"
