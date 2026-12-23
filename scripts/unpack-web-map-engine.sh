#!/usr/bin/env bash
# Puts MapLibre's WebAssembly engine into a built web site, as lib/maplibre-native. The engine is an npm package inside
# the wasm-js klib of org.maplibre.nativeffi:maplibre-native-ffi-runtime-webgl, and the Toolchain does not unpack npm
# packages a klib embeds; webApp/import-map.json maps the package's name to the files this writes.
#
#   scripts/unpack-web-map-engine.sh <distribution dir>
#
# The engine's version is the one the catalog's maplibre-compose names in its POM. Both files come from Maven Central
# and are verified against its SHA-1; the klib is kept under build/web-map-engine.
set -euo pipefail

root=$(cd "$(dirname "$0")/.." && pwd)
site=${1:?usage: scripts/unpack-web-map-engine.sh <distribution dir>}
[ -f "$site/index.html" ] || { echo "no web distribution at $site" >&2; exit 1; }

# CI's Maven Central mirror when kotlin-toolchain-setup set one: Central itself answers hosted runners with 429.
central=${KOTLIN_DEFAULT_MAVEN_CENTRAL_URL:-https://repo1.maven.org/maven2}
cache=$root/build/web-map-engine
mkdir -p "$cache"

fetch() { # <path under the repository> <file>: download, verify the published SHA-1
  [ -f "$2" ] && return
  curl -fsSL --retry 5 --retry-all-errors --retry-delay 10 "$central/$1" -o "$2.part"
  local expected actual
  expected=$(curl -fsSL --retry 5 --retry-all-errors --retry-delay 10 "$central/$1.sha1" | cut -c1-40)
  actual=$(openssl dgst -sha1 "$2.part" | awk '{print $NF}')
  [ "$actual" = "$expected" ] || { echo "$1 does not match its published SHA-1" >&2; exit 1; }
  mv "$2.part" "$2"
}

compose=$(sed -nE 's/^maplibre-compose = "([^"]+)"$/\1/p' "$root/gradle/libs.versions.toml")
[ -n "$compose" ] || { echo "no maplibre-compose version in gradle/libs.versions.toml" >&2; exit 1; }
fetch "org/maplibre/compose/maplibre-compose/$compose/maplibre-compose-$compose.pom" "$cache/maplibre-compose-$compose.pom"

artifact=maplibre-native-ffi-runtime-webgl
engine=$(tr -d ' \n' <"$cache/maplibre-compose-$compose.pom" \
  | sed -nE "s|.*<artifactId>$artifact</artifactId><version>([^<]+)</version>.*|\1|p")
[ -n "$engine" ] || { echo "maplibre-compose $compose names no $artifact" >&2; exit 1; }
klib=$cache/$artifact-wasm-js-$engine.klib
fetch "org/maplibre/nativeffi/$artifact-wasm-js/$engine/$artifact-wasm-js-$engine.klib" "$klib"

rm -rf "$site/lib/maplibre-native"
mkdir -p "$site/lib/maplibre-native"
unzip -q "$klib" '*.js' '*.mjs' '*.wasm' package.json 'META-INF/LICENSE' 'META-INF/licenses/*' -d "$site/lib/maplibre-native"
[ -f "$site/lib/maplibre-native/index.mjs" ] || { echo "$klib carries no index.mjs" >&2; exit 1; }
echo "map engine: $artifact $engine"
