#!/usr/bin/env bash
set -euo pipefail

if [[ $# -ne 1 ]]; then
  echo 'Usage: bash scripts/postgresql/build-legacy-import.sh <new-build-directory>' >&2
  exit 2
fi

revision=3bfd43723c1b0cf2f950caeb1ee507bc68a6e718
repo=$(git -C "$(dirname "${BASH_SOURCE[0]}")" rev-parse --show-toplevel)
compatibility_patch=$repo/scripts/postgresql/legacy-import-auto-increment.patch
if ! git -C "$repo" cat-file -e "$revision^{commit}"; then
  echo 'The historical import revision is missing. Fetch the repository history and retry.' >&2
  exit 1
fi

mkdir -- "$1"
build_dir=$(cd -- "$1" && pwd)
git -C "$repo" archive "$revision" pams-backend | tar -x -C "$build_dir"
git -C "$build_dir" apply "$compatibility_patch"
mvn -B -f "$build_dir/pams-backend/pom.xml" -Dmaven.test.skip=true package
printf '%s\n' "$revision" > "$build_dir/source-revision.txt"
sha256sum < "$compatibility_patch" > "$build_dir/compatibility-patch.sha256"
printf 'Legacy maintenance JAR: %s\n' "$build_dir/pams-backend/target/pams-backend-1.0.0.jar"
