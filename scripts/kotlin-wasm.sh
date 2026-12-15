#!/usr/bin/env bash
# Runs ./kotlin for a wasmJs build or test, retrying once past the Toolchain's npm .bin failure.
#
#   scripts/kotlin-wasm.sh build -m webApp -p wasmJs -v release
#   scripts/kotlin-wasm.sh test -p wasmJs
#
# generateImportMap reads npm's node_modules/.bin as a module, so the first run after an npm install fails with
# "Module .bin not found": that failure alone deletes every .bin directory under build and the shared cache, and runs
# once more. Any other failure is reported as it is.
set -uo pipefail

root=$(cd "$(dirname "$0")/.." && pwd)
cd "$root" || exit 1
log=$(mktemp)
trap 'rm -f "$log"' EXIT

./kotlin "$@" 2>&1 | tee "$log"
status=${PIPESTATUS[0]}
if [ "$status" -ne 0 ] && grep -q 'Module \.bin not found' "$log"; then
  echo "::warning::the Toolchain could not read node_modules/.bin; clearing those directories and retrying once" >&2
  find build "${KOTLIN_SHARED_CACHE_DIR:-/nonexistent}" -type d -name .bin -path '*node_modules*' -prune -exec rm -rf {} + 2>/dev/null || true
  ./kotlin "$@"
  status=$?
fi
exit "$status"
