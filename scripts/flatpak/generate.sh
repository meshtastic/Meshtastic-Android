#!/usr/bin/env bash
# Writes build/flatpak-sources.json and build/flatpak-sources.env.sh for the Flathub build of desktopApp, on Linux.
#
#   JAVA_HOME=<JDK 25> scripts/flatpak/generate.sh
#
# Packages desktopApp against two empty Toolchain caches, so the caches hold exactly what the build downloads, then
# reads them with the flatpak-sources plugin. JAVA_HOME must be a JDK 25. The Flatpak build drops desktopApp's
# `distributions: [jetbrains]` so the Toolchain takes the SDK extension's JDK; this does the same, with STRIP below, so
# both resolve the same dependencies. The line is restored on exit. MESHTASTIC_BUILD_* default to a placeholder
# release identity when none is set.
set -euo pipefail

STRIP='/^ *distributions: \[jetbrains\]$/d'
module=desktopApp/module.yaml

[ -f project.yaml ] || { echo "generate.sh: run it from the repository root" >&2; exit 1; }
[ -n "${JAVA_HOME:-}" ] || { echo "generate.sh: set JAVA_HOME to a JDK 25" >&2; exit 1; }

if [ -z "${MESHTASTIC_BUILD_LABEL:-}${MESHTASTIC_BUILD_CODE:-}${MESHTASTIC_BUILD_CHANNEL:-}" ]; then
  export MESHTASTIC_BUILD_LABEL=0.0.0-flatpak MESHTASTIC_BUILD_CODE=1 MESHTASTIC_BUILD_CHANNEL=release
fi

work=$(mktemp -d)
cp "$module" "$work/module.yaml"
trap 'cp "$work/module.yaml" "$module"; rm -rf "$work"' EXIT
sed -i "$STRIP" "$module"
if cmp -s "$module" "$work/module.yaml"; then
  echo "generate.sh: $module has no 'distributions: [jetbrains]' line to drop; update STRIP here and in the manifest" >&2
  exit 1
fi

mkdir "$work/bootstrap" "$work/shared"
export KOTLIN_CLI_BOOTSTRAP_CACHE_DIR="$work/bootstrap" KOTLIN_SHARED_CACHE_DIR="$work/shared"
# Maven Central answers hosted runners' shared egress with 429 now and then, for the build's downloads and the plugin's
# probes alike. A retry keeps what the caches already hold, so it only fetches the rest.
retry() {
  local attempt
  for attempt in 1 2 3; do
    "$@" && return 0
    [ "$attempt" -lt 3 ] || return 1
    echo "generate.sh: '$*' failed (attempt $attempt), retrying in 60s" >&2
    sleep 60
  done
}

retry ./kotlin package -m desktopApp -f executable-jar
retry ./kotlin "do" flatpakSources -m desktopApp
echo "generate.sh: $(jq length build/flatpak-sources.json) sources in build/flatpak-sources.json"
