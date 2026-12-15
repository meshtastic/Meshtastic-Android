#!/usr/bin/env bash
# Refreshes the third-party scripts webApp ships as resources: the Toolchain cannot depend on npm packages directly, so
# the scripts the web app loads are committed under webApp/resources/lib, the way meshtastic-aether ships spatial.js.
#
#   scripts/vendor-web-assets.sh            re-download the packages, verify their npm integrity, copy the files
#   scripts/vendor-web-assets.sh --check    fail unless the committed copies match the pinned packages
#
# @sqlite.org/sqlite-wasm: dist/index.mjs + dist/sqlite3.wasm, loaded by lib/sqlite-wasm/worker.js (the app's own
#   androidx.sqlite worker, SqliteWasmWorker.kt starts it). Apache-2.0; the file keeps its SQLite and Emscripten headers.
# jsqr: dist/jsQR.js (UMD; sets window.jsQR), a <script> in index.html, called from JsQr.kt. Apache-2.0.
# maplibre-compose: the maplibre-gl bundle inside its wasm-js klib (npm package "maplibre-compose"), which the Toolchain
#   does not unpack; webApp/import-map.json maps the specifier webApp.import-object.mjs imports to lib/maplibre-compose. The version
#   is the catalog's maplibre-compose, the klib is verified against Maven Central's SHA-1.
# pbf, @mapbox/point-geometry: what @maplibre/vt-pbf imports. The Toolchain copies each npm package a klib names into the
#   site but not that package's own dependencies, so webApp/import-map.json maps both here. Versions are the ones the Toolchain
#   resolves for vt-pbf (build/tasks/_webApp_npmInstallWasmJs/node_modules/.pnpm/lock.yaml); bump them with maplibre-compose.
# The wasmJs test page of a module serves only that module's own resources and testResources, so the modules whose tests
#   open the database carry a copy of lib/sqlite-wasm under testResources (test_worker_dirs below), and core/ui, whose
#   QR decoder test runs jsQR, a copy of lib/jsqr (test_jsqr_dirs).
set -euo pipefail

# Modules whose wasmJs tests need the sqlite worker beside the test page.
test_worker_dirs=(core/database/testResources/lib/sqlite-wasm core/data/testResources/lib/sqlite-wasm)
test_jsqr_dirs=(core/ui/testResources/lib/jsqr)

pbf_version=5.2.1
pbf_integrity='sha512-5s6y6g3akGMF98eemb+3QZAWTCUHyox40TJOwcY4M1w40RvoXrfbRUVmY02RlRiEPyE6KVaM0xxfF4+4vjSJTQ=='
point_version=1.1.0
point_integrity='sha512-YGcBz1cg4ATXDCM/71L9xveh4dynfGmcLDqufR+nQQy3fKwsAZsWd/x4621/6uJaeB9mwOHE6hPeDgXz9uViUQ=='
sqlite_version=3.54.1-build1
sqlite_integrity='sha512-foW427VBLJ3G87bsnvQTZCc9zYe0Fq1wH0pz1I6BlKLKXcArIAyTkHtq0iT2llmhcMQt9T/p6l5PpQQh+6O8uQ=='
jsqr_version=1.4.0
jsqr_integrity='sha512-dxLob7q65Xg2DvstYkRpkYtmKm2sPJ9oFhrhmudT1dZvNFFTlroai3AWSpLey/w5vMcLBXRgOJsbXpdN9HzU/A=='

root=$(cd "$(dirname "$0")/.." && pwd)
lib=$root/webApp/resources/lib
check=false
[ "${1:-}" = --check ] && check=true

work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT

fetch() { # <package> <version> <integrity> <dir>: npm pack, verify the registry's sha512, unpack to <dir>
  local pkg=$1 version=$2 integrity=$3 dir=$4
  local tgz
  tgz=$work/$(cd "$work" && npm pack "$pkg@$version" --silent | tail -1)
  local actual
  actual="sha512-$(openssl dgst -sha512 -binary "$tgz" | base64 | tr -d '\n')"
  [ "$actual" = "$integrity" ] || { echo "$pkg@$version: integrity $actual, expected $integrity" >&2; exit 1; }
  mkdir -p "$work/$dir"
  tar -xzf "$tgz" -C "$work/$dir"
  rm -f "$tgz"
}

ml_version=$(sed -nE 's/^maplibre-compose = "([^"]+)"$/\1/p' "$root/gradle/libs.versions.toml")
[ -n "$ml_version" ] || { echo "no maplibre-compose version in gradle/libs.versions.toml" >&2; exit 1; }
# CI's Maven Central mirror when kotlin-toolchain-setup set one: Central itself answers hosted runners with 429.
central=${KOTLIN_DEFAULT_MAVEN_CENTRAL_URL:-https://repo1.maven.org/maven2}
ml_url=$central/org/maplibre/compose/maplibre-compose-wasm-js/$ml_version/maplibre-compose-wasm-js-$ml_version.klib
curl -fsSL --retry 5 --retry-all-errors --retry-delay 10 "$ml_url" -o "$work/maplibre.klib"
[ "$(curl -fsSL --retry 5 --retry-all-errors --retry-delay 10 "$ml_url.sha1")" = "$(openssl dgst -sha1 "$work/maplibre.klib" | awk '{print $NF}')" ] \
  || { echo "maplibre-compose klib does not match its published SHA-1" >&2; exit 1; }
mkdir -p "$work/maplibre"
unzip -q "$work/maplibre.klib" 'maplibre-gl/*' -d "$work/maplibre"

fetch @sqlite.org/sqlite-wasm "$sqlite_version" "$sqlite_integrity" sqlite
fetch jsqr "$jsqr_version" "$jsqr_integrity" jsqr
fetch pbf "$pbf_version" "$pbf_integrity" pbf
fetch @mapbox/point-geometry "$point_version" "$point_integrity" point

stage=$work/stage
mkdir -p "$stage/sqlite-wasm" "$stage/jsqr" "$stage/maplibre-compose/maplibre-gl" "$stage/pbf" "$stage/point-geometry"
cp "$work/sqlite/package/dist/index.mjs" "$work/sqlite/package/dist/sqlite3.wasm" "$stage/sqlite-wasm/"
cp "$work/jsqr/package/dist/jsQR.js" "$work/jsqr/package/LICENSE" "$stage/jsqr/"
cp "$work/pbf/package/index.js" "$work/pbf/package/LICENSE" "$stage/pbf/"
cp "$work/point/package/index.js" "$work/point/package/LICENSE" "$stage/point-geometry/"
printf 'pbf %s, BSD-3-Clause, https://github.com/mapbox/pbf\n' "$pbf_version" >"$stage/pbf/VERSION"
printf '@mapbox/point-geometry %s, ISC, https://github.com/mapbox/point-geometry\n' "$point_version" >"$stage/point-geometry/VERSION"
for f in index.mjs maplibre-gl.mjs maplibre-gl-shared.mjs worker.mjs worker-source.mjs LICENSE.txt; do
  cp "$work/maplibre/maplibre-gl/$f" "$stage/maplibre-compose/maplibre-gl/"
done
printf 'maplibre-compose %s (its maplibre-gl bundle), BSD-3-Clause, https://github.com/maplibre/maplibre-compose\n' "$ml_version" >"$stage/maplibre-compose/VERSION"
printf '@sqlite.org/sqlite-wasm %s, Apache-2.0, https://github.com/sqlite/sqlite-wasm\n' "$sqlite_version" >"$stage/sqlite-wasm/VERSION"
printf 'jsqr %s, Apache-2.0, https://github.com/cozmo/jsQR\n' "$jsqr_version" >"$stage/jsqr/VERSION"

if [ "$check" = true ]; then
  status=0
  for f in sqlite-wasm/index.mjs sqlite-wasm/sqlite3.wasm sqlite-wasm/VERSION jsqr/jsQR.js jsqr/LICENSE jsqr/VERSION maplibre-compose/VERSION maplibre-compose/maplibre-gl/index.mjs maplibre-compose/maplibre-gl/maplibre-gl.mjs maplibre-compose/maplibre-gl/maplibre-gl-shared.mjs maplibre-compose/maplibre-gl/worker.mjs maplibre-compose/maplibre-gl/worker-source.mjs maplibre-compose/maplibre-gl/LICENSE.txt pbf/index.js pbf/LICENSE pbf/VERSION point-geometry/index.js point-geometry/LICENSE point-geometry/VERSION; do
    cmp -s "$stage/$f" "$lib/$f" || { echo "webApp/resources/lib/$f differs from the pinned package: run scripts/vendor-web-assets.sh" >&2; status=1; }
  done
  for dir in "${test_worker_dirs[@]}"; do
    for f in index.mjs sqlite3.wasm; do
      cmp -s "$stage/sqlite-wasm/$f" "$root/$dir/$f" || { echo "$dir/$f differs from the pinned package: run scripts/vendor-web-assets.sh" >&2; status=1; }
    done
    cmp -s "$lib/sqlite-wasm/worker.js" "$root/$dir/worker.js" || { echo "$dir/worker.js differs from webApp's: run scripts/vendor-web-assets.sh" >&2; status=1; }
  done
  for dir in "${test_jsqr_dirs[@]}"; do
    for f in jsQR.js LICENSE; do
      cmp -s "$stage/jsqr/$f" "$root/$dir/$f" || { echo "$dir/$f differs from the pinned package: run scripts/vendor-web-assets.sh" >&2; status=1; }
    done
  done
  exit $status
fi

mkdir -p "$lib"
cp -R "$stage/." "$lib/"
for dir in "${test_worker_dirs[@]}"; do
  mkdir -p "$root/$dir"
  cp "$stage/sqlite-wasm/index.mjs" "$stage/sqlite-wasm/sqlite3.wasm" "$lib/sqlite-wasm/worker.js" "$root/$dir/"
done
for dir in "${test_jsqr_dirs[@]}"; do
  mkdir -p "$root/$dir"
  cp "$stage/jsqr/jsQR.js" "$stage/jsqr/LICENSE" "$root/$dir/"
done
echo "vendored @sqlite.org/sqlite-wasm $sqlite_version, jsqr $jsqr_version maplibre-compose $ml_version, pbf and point-geometry into webApp/resources/lib"
