#!/usr/bin/env bash
# Writes (or with --check, verifies) the aboutlibraries.json each shipped app carries for its Acknowledgements screen.
# The list is each app's resolved runtime dependencies (`./kotlin show dependencies`), described by the POMs in the
# Toolchain's Maven cache; a dependency whose own POM the cache lacks is fetched from Maven Central, Google or JitPack.
# Run it after a dependency change and commit the result; CI runs it with --check, and renovate-aboutlibraries.yml
# runs it on Renovate branches. The web app's list also names the JS it ships: the libraries vendored under
# webApp/resources/lib, from the VERSION file vendor-web-assets.sh writes beside each, and the npm packages the klibs
# name, from the Toolchain's npm install.
#   scripts/aboutlibraries.sh [--check] [module...]     modules: android-foss android-google desktopApp webApp (default: all)
set -euo pipefail
root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"

check=()
modules=()
for arg in "$@"; do
  if [ "$arg" = "--check" ]; then check=(--check); else modules+=("$arg"); fi
done
[ ${#modules[@]} -gt 0 ] || modules=(android-foss android-google desktopApp webApp)

if [ -n "${KOTLIN_SHARED_CACHE_DIR:-}" ]; then
  cache_home="$KOTLIN_SHARED_CACHE_DIR"
elif [ "$(uname -s)" = Darwin ]; then
  cache_home="$HOME/Library/Caches/JetBrains/Kotlin"
else
  cache_home="${XDG_CACHE_HOME:-$HOME/.cache}/JetBrains/Kotlin"
fi

tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT

# The shared licenses, config/aboutlibraries-web (every config license and library lands in a list, so web-only ones
# stay out of the shared config) and one library definition per JS library the site ships. A VERSION line reads
# "<package> <version>[ (its <bundle> bundle)], <SPDX id>, <url>"; a bundle line names the library it carries.
# Runs in a command substitution, which drops errexit, so it sets its own.
web_config() {
  set -e
  local dir=$tmp/web-config line version packages lic
  mkdir -p "$dir"
  cp -R "$root/config/aboutlibraries/licenses" "$dir/licenses"
  cp -R "$root/config/aboutlibraries-web/libraries" "$dir/libraries"
  cp "$root"/config/aboutlibraries-web/licenses/*.json "$dir/licenses/"
  for f in "$root"/webApp/resources/lib/*/VERSION; do
    line=$(head -n 1 "$f")
    [[ $line =~ ^([^ ]+)\ ([^ ,]+)(\ \(its\ ([^ ]+)\ bundle\))?,\ ([^,]+),\ (https://[^ ]+)$ ]] \
      || { echo "unreadable ${f#"$root"/}: $line" >&2; exit 1; }
    local package=${BASH_REMATCH[1]} name=${BASH_REMATCH[4]:-${BASH_REMATCH[1]}}
    version=${BASH_REMATCH[2]}
    [ -z "${BASH_REMATCH[4]}" ] || version="$package $version"
    jq -n --arg id "npm:$name" --arg v "$version" --arg n "$name" --arg web "${BASH_REMATCH[6]}" --arg lic "${BASH_REMATCH[5]}" \
      '{uniqueId: $id, artifactVersion: $v, name: $n, website: $web, licenses: [$lic]}' \
      > "$dir/libraries/npm-${name//[@\/]/-}.json"
  done
  # The npm packages the klibs name, which the Toolchain installs and copies into the site's vendors/, and kdbush,
  # which @maplibre/geojson-vt's dist inlines.
  (cd "$root" && ./kotlin task :webApp:npmInstallWasmJs) >&2
  local npm=$root/build/tasks/_webApp_npmInstallWasmJs manifests=()
  packages=$(jq -r '.dependencies | keys[]' "$npm/package.json")
  for package in $packages; do manifests+=("$npm/node_modules/$package/package.json"); done
  manifests+=("$(find "$npm/node_modules/.pnpm" -path '*/node_modules/kdbush/package.json' | head -n 1)")
  for manifest in "${manifests[@]}"; do
    [ -f "$manifest" ] || { echo "no npm package.json at '$manifest'" >&2; exit 1; }
    jq -e '.license | type == "string"' "$manifest" >/dev/null \
      || { echo "$manifest has no SPDX license string" >&2; exit 1; }
    package=$(jq -r .name "$manifest")
    jq '{uniqueId: ("npm:" + .name), artifactVersion: .version, name: .name,
        website: (.homepage // ("https://www.npmjs.com/package/" + .name)), licenses: [.license]}' \
      "$manifest" > "$dir/libraries/npm-${package//[@\/]/-}.json"
  done
  # The generator only warns on a license id it has no text for.
  for lic in $(jq -r '.licenses[]' "$dir"/libraries/*.json | sort -u); do
    jq -e --arg h "$lic" 'select(.hash == $h)' "$dir"/licenses/*.json >/dev/null \
      || { echo "no license text for '$lic' in config/aboutlibraries*/licenses" >&2; exit 1; }
  done
  echo "$dir"
}

for module in "${modules[@]}"; do
  config=$root/config/aboutlibraries
  case "$module" in
    android-foss | android-google) platform=android out="$root/apps/$module/resources/aboutlibraries.json" ;;
    desktopApp) platform=jvm out="$root/desktopApp/src/main/resources/aboutlibraries.json" ;;
    webApp) platform=wasmJs out="$root/webApp/resources/aboutlibraries.json" config=$(web_config) ;;
    *) echo "unknown module: $module" >&2; exit 2 ;;
  esac
  (cd "$root" && ./kotlin show dependencies -m "$module" -p "$platform" --scope runtime --exclude-tests) > "$tmp/$module.txt"
  (cd "$root" && ./kotlin run -m aboutlibraries -- \
    --tree "$tmp/$module.txt" --cache "$cache_home/.m2.cache" --config "$config" \
    --out "$out" ${check[@]+"${check[@]}"})
done
