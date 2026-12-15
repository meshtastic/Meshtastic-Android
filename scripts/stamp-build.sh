#!/usr/bin/env bash
# Stamp a CI Android build with its version and identity, before it is built. Never commit the result.
#
#   scripts/stamp-build.sh <label> <code> <channel>
#
# The Toolchain takes the version from module.yaml, which has no variables, and the android-build-config plugin repeats
# it for BuildConfig, so the values are written in three places: android-app.module-template.yaml (versionCode) and, in
# each apps/android-*/module.yaml, settings.android and the plugin's settings. The versionName is Gradle's per flavor
# "<label> (<code>) <flavor>", fdroid for apps/android-foss. <channel> is dev, release or snapshot, the values of
# MESHTASTIC_BUILD_CHANNEL, which a CI build exports with MESHTASTIC_BUILD_LABEL and MESHTASTIC_BUILD_CODE (the android-build-config
# plugin fails a release or snapshot whose module was not stamped with them): release sets the application id both modules
# carry to com.geeksville.mesh; dev and snapshot keep the committed .<flavor>.debug ids.
# With MAPS_API_KEY set, apps/android-google's generated manifest gets that key in place of the tracked default; the
# Toolchain has no manifest placeholders, so the key can only be written into the file itself.
# STAMP_ROOT points the script at a copy of the tree (default: this checkout).
set -euo pipefail

root=${STAMP_ROOT:-$(cd "$(dirname "$0")/.." && pwd)}
release_id=com.geeksville.mesh

usage() {
  sed -n '2,/^set -euo/{/^set/!p}' "$0" | sed 's/^# \{0,1\}//' >&2
  exit 2
}
[ $# -eq 3 ] || usage
name=$1 code=$2 channel=$3 release=false
[[ $channel =~ ^(dev|release|snapshot)$ ]] || { echo "not a channel: '$channel'" >&2; exit 2; }
if [ "$channel" = release ]; then release=true; fi
[[ $name =~ ^[0-9]+\.[0-9]+\.[0-9]+([-+][0-9A-Za-z.+-]+)?$ ]] || { echo "not a version name: '$name'" >&2; exit 2; }
[[ $code =~ ^[1-9][0-9]*$ ]] || { echo "not a version code: '$code'" >&2; exit 2; }

template=$root/android-app.module-template.yaml
modules=("$root/apps/android-foss/module.yaml" "$root/apps/android-google/module.yaml")
flavor_of() { case $1 in */android-foss/*) echo fdroid ;; *) echo google ;; esac; }
for f in "$template" "${modules[@]}"; do
  [ -f "$f" ] || { echo "missing $f" >&2; exit 1; }
done

# Rewrites every `key: value` line of that indentation-insensitive key, and fails unless at least one matched.
set_key() {
  local file=$1 key=$2 value=$3
  grep -Eq "^[[:space:]]+$key: " "$file" || { echo "no '$key:' in $file" >&2; exit 1; }
  sed -i.bak -E "s|^([[:space:]]+)$key: .*|\\1$key: $value|" "$file"
  rm -f "$file.bak"
}

set_key "$template" versionCode "$code"
for m in "${modules[@]}"; do
  set_key "$m" versionCode "$code"
  set_key "$m" versionName "$name ($code) $(flavor_of "$m")"
  if [ "$release" = true ]; then set_key "$m" applicationId "$release_id"; fi
done

if [ -n "${MAPS_API_KEY:-}" ]; then
  [[ $MAPS_API_KEY =~ ^[A-Za-z0-9_-]+$ ]] || { echo "MAPS_API_KEY has characters a manifest value should not" >&2; exit 2; }
  manifest=$root/apps/android-google/src/AndroidManifest.xml
  grep -q 'android:value="DEFAULT_API_KEY"' "$manifest" || { echo "no tracked default key in $manifest" >&2; exit 1; }
  sed -i.bak "s|android:value=\"DEFAULT_API_KEY\"|android:value=\"$MAPS_API_KEY\"|" "$manifest"
  rm -f "$manifest.bak"
  if grep -q DEFAULT_API_KEY "$manifest"; then echo "the default key survived in $manifest" >&2; exit 1; fi
fi

# Every copy must agree, and the ids must be the ones asked for.
for f in "$template" "${modules[@]}"; do
  grep -Eq "^[[:space:]]+versionCode: $code\$" "$f" || { echo "versionCode did not take in $f" >&2; exit 1; }
done
for m in "${modules[@]}"; do
  full="$name ($code) $(flavor_of "$m")"
  [ "$(grep -cFx "    versionName: $full" "$m")" = 2 ] || { echo "versionName did not take in $m" >&2; exit 1; }
done
if [ "$release" = true ]; then
  for m in "${modules[@]}"; do
    if grep -E "^[[:space:]]+applicationId: " "$m" | grep -v "applicationId: ${release_id//./\\.}\$" >/dev/null; then
      echo "applicationId did not take in $m" >&2
      exit 1
    fi
  done
fi
echo "stamped $name (code $code, $channel)"
