#!/usr/bin/env bash
# Writes (or with --check, verifies) the aboutlibraries.json each shipped app carries for its Acknowledgements screen.
# The list is each app's resolved runtime dependencies (`./kotlin show dependencies`), described by the POMs in the
# Toolchain's Maven cache; a dependency whose own POM the cache lacks is fetched from Maven Central, Google or JitPack.
# Run it after a build of the apps
# (a cold `show dependencies` alone left one JitPack POM undownloaded). Run it
# after a dependency change and commit the result; CI runs it with --check.
#   scripts/aboutlibraries.sh [--check] [module...]     modules: android-foss android-google desktopApp (default: all)
set -euo pipefail
root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"

check=()
modules=()
for arg in "$@"; do
  if [ "$arg" = "--check" ]; then check=(--check); else modules+=("$arg"); fi
done
[ ${#modules[@]} -gt 0 ] || modules=(android-foss android-google desktopApp)

if [ -n "${KOTLIN_SHARED_CACHE_DIR:-}" ]; then
  cache_home="$KOTLIN_SHARED_CACHE_DIR"
elif [ "$(uname -s)" = Darwin ]; then
  cache_home="$HOME/Library/Caches/JetBrains/Kotlin"
else
  cache_home="${XDG_CACHE_HOME:-$HOME/.cache}/JetBrains/Kotlin"
fi

tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT

for module in "${modules[@]}"; do
  case "$module" in
    android-foss | android-google) platform=android out="$root/apps/$module/resources/aboutlibraries.json" ;;
    desktopApp) platform=jvm out="$root/desktopApp/src/main/resources/aboutlibraries.json" ;;
    *) echo "unknown module: $module" >&2; exit 2 ;;
  esac
  (cd "$root" && ./kotlin show dependencies -m "$module" -p "$platform" --scope runtime --exclude-tests) > "$tmp/$module.txt"
  (cd "$root" && ./kotlin run -m aboutlibraries -- \
    --tree "$tmp/$module.txt" --cache "$cache_home/.m2.cache" --config "$root/config/aboutlibraries" \
    --out "$out" ${check[@]+"${check[@]}"})
done
