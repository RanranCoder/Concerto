#!/usr/bin/env bash
set -euo pipefail

if [[ $# -lt 3 || $# -gt 4 || ! $1 =~ ^[a-z0-9][a-z0-9_-]*$ || ! $3 =~ ^https?:// ||
      ( $# == 4 && ! $4 =~ ^[0-9a-f]{40}$ ) ]]; then
  echo 'Usage: bash /path/to/deploy.sh <compose-project> <release-directory> <site-url> [approved-commit]' >&2
  exit 2
fi

repo=$(cd "$(dirname "$0")" && pwd)
project=$1
release=$(cd "$2" && pwd)
site_url=${3%/}
ready_url="$site_url/api/ready"
if [[ $# == 4 ]]; then
  approved_commit=$4
  python3 "$repo/scripts/release/bundle.py" verify "$release" --candidate --expected-commit "$approved_commit"
  gh attestation verify "$release/release.json" --bundle "$release/provenance.json" \
    --repo RanranCoder/Concerto --signer-workflow RanranCoder/Concerto/.github/workflows/build-push-images.yml \
    --source-ref refs/heads/main --source-digest "$approved_commit" --deny-self-hosted-runners
else
  python3 "$repo/scripts/release/bundle.py" verify "$release" --candidate
fi

exec 8>"${PAMS_DEPLOY_LOCK_FILE:-/var/lock/concerto-deploy.lock}"
if ! flock -n 8; then
  echo 'Another deployment or migration holds the Concerto deployment lock.' >&2
  exit 1
fi

compose=(docker compose --project-directory "$PWD" --env-file "$PWD/.env" -p "$project"
  -f "$release/docker-compose.postgresql.yml"
  -f "$release/docker-compose.agent-python.yml"
  -f "$release/images.compose.json")
services=(backend web ai-api ai-worker)
enabled_services=$("${compose[@]}" config --services)
if grep -qx ai-index-worker <<< "$enabled_services"; then
  services+=(ai-index-worker)
fi

schema_range=$("${compose[@]}" config --format json |
  python3 "$repo/scripts/release/bundle.py" deployment-check "$release")

"${compose[@]}" pull "${services[@]}"
wait_options=()
if [[ -n $schema_range ]]; then
  read -r schema_min schema_max <<< "$schema_range"
  "${compose[@]}" run --rm --no-deps --pull never -T backend \
    check-postgresql "$schema_min" "$schema_max"
  wait_options=(--wait --wait-timeout 120)
fi
"${compose[@]}" up -d --no-build --no-deps --pull never "${wait_options[@]}" "${services[@]}"
if [[ -n $schema_range ]]; then
  # Refresh the upstream address when Compose keeps Web and replaces the backend.
  "${compose[@]}" exec -T web nginx -s reload
fi

for attempt in {1..60}; do
  if [[ $(curl --fail --silent --connect-timeout 2 --max-time 5 "$ready_url") == ready ]]; then
    content_type=$(curl --fail --silent --show-error --connect-timeout 2 --max-time 5 \
      --output /dev/null --write-out '%{content_type}' "$site_url/")
    if [[ ${content_type,,} != text/html* ]]; then
      echo "Concerto Web smoke check did not return HTML at $site_url/" >&2
      exit 1
    fi
    curl --fail --silent --show-error --connect-timeout 2 --max-time 5 "$site_url/api/ping" |
      python3 -c 'import json, sys; reply = json.load(sys.stdin); sys.exit(0 if reply.get("code") == 200 and reply.get("data") == "pong" else "Concerto API smoke check failed")'
    echo "Concerto Web, API and readiness checks passed at $site_url"
    exit 0
  fi
  sleep 2
done

echo "PostgreSQL application readiness failed at $ready_url" >&2
exit 1
