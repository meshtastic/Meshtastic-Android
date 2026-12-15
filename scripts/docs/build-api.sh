#!/usr/bin/env bash
# Build the API reference into build/api: one Dokka output per module that enables the dokka plugin, plus an index page.
#
#   scripts/docs/build-api.sh
#
# `./kotlin 'do' dokka` writes build/dokka/<module> for each module with `plugins: dokka: enabled: true` in its
# module.yaml and has no aggregate output. Needs plugins/dokka vendored from meshtastic/kmp-toolchain and registered in
# project.yaml (.github/workflows/toolchain-plugins-update.yml); fails when no module enables it.
set -euo pipefail

root=$(cd "$(dirname "$0")/../.." && pwd)
cd "$root"
if ! git grep -qE '^[[:space:]]+dokka:' -- '*module.yaml'; then
  echo "no module enables the dokka plugin" >&2
  exit 1
fi
rm -rf build/dokka build/api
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
