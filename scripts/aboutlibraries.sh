#!/usr/bin/env bash
# Writes (or with --check, verifies) the aboutlibraries.json each shipped app carries for its Acknowledgements screen,
# through the aboutlibraries plugin each app enables (`./kotlin do aboutLibraries`, `./kotlin check aboutlibraries`).
# Run it after a dependency change and commit the result; CI runs it with --check, and renovate-aboutlibraries.yml
# runs it on Renovate branches. The web app's list also names the JS it ships: the libraries vendored under
# webApp/resources/lib, from the VERSION file vendor-web-assets.sh writes beside each, and the npm packages the klibs
# name, from the Toolchain's npm install. This script writes that config to build/aboutlibraries-web, the webApp
# plugin's configDir, so run webApp's list through it.
#   scripts/aboutlibraries.sh [--check] [module...]     modules: android-foss android-google desktopApp webApp (default: all)
set -euo pipefail
root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"

check=false
modules=()
for arg in "$@"; do
  case "$arg" in
    --check) check=true ;;
    android-foss | android-google | desktopApp | webApp) modules+=(-m "$arg") ;;
    *) echo "unknown module: $arg" >&2; exit 2 ;;
  esac
done
[ ${#modules[@]} -gt 0 ] || modules=(-m android-foss -m android-google -m desktopApp -m webApp)

# The shared licenses, config/aboutlibraries-web (every config license and library lands in a list, so web-only ones
# stay out of the shared config) and one library definition per JS library the site ships. A VERSION line reads
# "<package> <version>[ (its <bundle> bundle)], <SPDX id>, <url>"; a bundle line names the library it carries.
web_config() {
  local dir=$root/build/aboutlibraries-web line version packages lic
  rm -rf "$dir"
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
  # The npm packages the klibs name, which the Toolchain installs and copies into the site's vendors/.
  (cd "$root" && ./kotlin task :webApp:npmInstallWasmJs) >&2
  local npm=$root/build/tasks/_webApp_npmInstallWasmJs manifests=()
  packages=$(jq -r '.dependencies | keys[]' "$npm/package.json")
  for package in $packages; do manifests+=("$npm/node_modules/$package/package.json"); done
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
}

case " ${modules[*]} " in *" webApp "*) web_config ;; esac
cd "$root"
if $check; then
  ./kotlin check aboutlibraries "${modules[@]}"
else
  # shellcheck disable=SC1010 # `do` is the Toolchain's command for plugin commands
  ./kotlin do aboutLibraries "${modules[@]}"
fi
