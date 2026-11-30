#!/usr/bin/env bash
set -euo pipefail

if [[ $# != 3 || ! $1 =~ ^[a-z0-9][a-z0-9_-]*$ || ! $3 =~ ^https?:// ]]; then
  echo 'Usage: bash /path/to/deploy.sh <compose-project> <release-directory> <site-url>' >&2
  exit 2
fi

repo=$(cd "$(dirname "$0")" && pwd)
project=$1
release=$(cd "$2" && pwd)
site_url=${3%/}
ready_url="$site_url/api/ready"
python3 "$repo/scripts/release/bundle.py" verify "$release" --candidate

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

"${compose[@]}" pull "${services[@]}"
"${compose[@]}" up -d --no-build --no-deps --pull never "${services[@]}"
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
