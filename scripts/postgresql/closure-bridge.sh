#!/usr/bin/env bash
# V86 candidate only. Never expose this process to business traffic or use a writer role.
set -euo pipefail
: "${PAMS_PG_URL:?set candidate JDBC URL}"
: "${PAMS_PG_PASSWORD:?set candidate password}"
: "${1:?provide the V86 application jar}"
export PAMS_PG_USER=pams_candidate
exec java -jar "$1" --spring.profiles.active=postgresql-candidate \
  --spring.datasource.username=pams_candidate --spring.datasource.hikari.read-only=true \
  --pams.postgresql.min-schema-version=86 --pams.postgresql.max-schema-version=87 \
  --server.address=127.0.0.1 --server.port="${BRIDGE_PORT:-18087}"
