#!/usr/bin/env bash
# Build the API reference into build/api: one Dokka output per module that enables the dokka plugin, plus an index page.
#
#   scripts/docs/build-api.sh
#
# `./kotlin 'do' dokka` writes build/dokka/<module> for each module with `plugins: dokka: enabled: true` in its
# module.yaml and has no aggregate output. Needs plugins/dokka vendored from meshtastic/kmp-toolchain and registered in
# project.yaml. When no module enables it, it warns and exits 0 without writing build/api, so callers publish /api/
# only when build/api/index.html exists and the published reference keeps its last content.
set -euo pipefail

root=$(cd "$(dirname "$0")/../.." && pwd)
cd "$root"
rm -rf build/dokka build/api
if ! git grep -qE '^[[:space:]]+dokka:' -- '*module.yaml'; then
  echo "::warning title=API reference skipped::no module enables the dokka plugin, so /api/ is not rebuilt"
  exit 0
fi
./kotlin 'do' dokka
mkdir -p build/api
cp -R build/dokka/. build/api/
{
  echo '<!DOCTYPE html><html lang="en"><head><meta charset="utf-8"><title>Meshtastic API reference</title></head><body>'
  echo '<h1>Meshtastic API reference</h1><ul>'
  for d in build/api/*/; do
    m=$(basename "$d")
    echo "<li><a href=\"$m/index.html\">$m</a></li>"
  done
  echo '</ul></body></html>'
} > build/api/index.html
