#!/usr/bin/env bash
# Build the web app (webApp), the one way every path builds it: the Toolchain build, its npm .bin retry, MapLibre's
# WebAssembly engine (scripts/unpack-web-map-engine.sh), the merge of webApp/import-map.json into the site's import map,
# and the skiko.mjs patch Safari 27.2 needs. A release build also optimizes the wasm module. The site is left in
# build/tasks/_webApp_buildWasmJsAppWasmJs<Release|Debug>, which this script prints on its last line.
#
#   scripts/build-web.sh [--debug]      release (Binaryen, Linux x64 only) unless --debug
#
# The Toolchain does not run Binaryen, which cuts the wasm module roughly in half; skiko.wasm is the library's own
# build and is shipped as is. The build goes through scripts/kotlin-wasm.sh for its npm .bin retry.
set -euo pipefail

root=$(cd "$(dirname "$0")/.." && pwd)
cd "$root"
case "${1:-}" in
  --debug) variant=debug; Variant=Debug ;;
  "") variant=release; Variant=Release ;;
  *) echo "usage: scripts/build-web.sh [--debug]" >&2; exit 2 ;;
esac
site=build/tasks/_webApp_buildWasmJsAppWasmJs$Variant
binaryen_version=version_133
binaryen_sha256=2dc9c7813f5375db93d96ead4b78222fcc3e2677bbb832297af4797782a37489
tmp=${RUNNER_TEMP:-$(mktemp -d)}

scripts/kotlin-wasm.sh build -m webApp -p wasmJs -v "$variant"
"$root/scripts/unpack-web-map-engine.sh" "$site" >&2
"$root/scripts/merge-web-import-map.py" "$site" >&2
"$root/scripts/patch-skiko-safari.py" "$site" >&2

if [ "$variant" = debug ]; then
  echo "$site"
  exit 0
fi

curl -fsSL --retry 5 --retry-delay 10 "https://github.com/WebAssembly/binaryen/releases/download/$binaryen_version/binaryen-$binaryen_version-x86_64-linux.tar.gz" \
  -o "$tmp/binaryen.tar.gz"
echo "$binaryen_sha256  $tmp/binaryen.tar.gz" | sha256sum -c -
tar -xzf "$tmp/binaryen.tar.gz" -C "$tmp"
before=$(stat -c%s "$site/webApp.wasm")
# -all would enable the proposals this Binaryen knows and Chrome does not yet read (custom descriptors and compact
# imports fail to compile there), so the newer ones stay off.
newer=(--disable-custom-descriptors --disable-compact-imports --disable-custom-page-sizes
  --disable-acquire-release-atomics --disable-relaxed-atomics --disable-shared-everything
  --disable-stack-switching --disable-wide-arithmetic --disable-multimemory --disable-strings
  --disable-call-indirect-overlong)
"$tmp/binaryen-$binaryen_version/bin/wasm-opt" -all "${newer[@]}" --closed-world --traps-never-happen -O3 \
  "$site/webApp.wasm" -o "$tmp/webApp.opt.wasm"
mv "$tmp/webApp.opt.wasm" "$site/webApp.wasm"
echo "webApp.wasm: $before -> $(stat -c%s "$site/webApp.wasm") bytes" >&2
echo "$site"
