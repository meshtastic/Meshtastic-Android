#!/usr/bin/env bash
# Check that a google release carries the mapping ids it was stamped with, then write the AAB's R8 mapping out.
#
#   scripts/release-mapping.sh <apk> <aab> <mapping-out>
#
# Crashlytics and Datadog match a crash to its mapping by an id built into the app: the mapping_file_id resource and
# assets/datadog.buildId, which release.yml writes into apps/android-google before the build. An id missing from either
# artifact, or still the generator's all-zeros placeholder, leaves every crash of the release unreadable, so this fails.
# The mapping is the AAB's own (BUNDLE-METADATA/.../proguard.map), the one for the dex Play serves; the APK's R8 run
# gives classes and members the same names. MAPPING_ROOT points the script at another checkout (default: this one).
set -euo pipefail

[ $# -eq 3 ] || { sed -n '2,/^set -euo/{/^set/!p}' "$0" | sed 's/^# \{0,1\}//' >&2; exit 2; }
apk=$1 aab=$2 out=$3
root=${MAPPING_ROOT:-$(cd "$(dirname "$0")/.." && pwd)}
resource=$root/apps/android-google/res/values/com_google_firebase_crashlytics_mappingfileid.xml
build_id_file=$root/apps/android-google/assets/datadog.buildId
fail() { echo "::error::$*" >&2; exit 1; }

id=$(sed -nE 's|.*"com\.google\.firebase\.crashlytics\.mapping_file_id"[^>]*>([0-9a-f]{32})</string>.*|\1|p' "$resource")
[ -n "$id" ] || fail "no 32-hex mapping_file_id in $resource"
[ "$id" != 00000000000000000000000000000000 ] || fail "$resource still holds the placeholder mapping_file_id"
[ -f "$build_id_file" ] || fail "no $build_id_file"
build_id=$(tr -d '[:space:]' < "$build_id_file")
[[ $build_id =~ ^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$ ]] || fail "datadog.buildId is not a UUID: '$build_id'"

tools="$ANDROID_HOME/build-tools/$(find "$ANDROID_HOME/build-tools" -mindepth 1 -maxdepth 1 -exec basename {} \; | sort -V | tail -1)"
shipped=$("$tools/aapt2" dump resources "$apk" | grep -A1 'string/com.google.firebase.crashlytics.mapping_file_id$' | sed -nE 's/.*"([0-9a-f]{32})".*/\1/p' || true)
[ "$shipped" = "$id" ] || fail "the APK's mapping_file_id is '$shipped', not the stamped $id"
# resources.pb is protobuf, so the AAB is checked for the id's bytes rather than parsed.
LC_ALL=C grep -aqF "$id" < <(unzip -p "$aab" base/resources.pb) || fail "the AAB does not carry mapping_file_id $id"
[ "$(unzip -p "$apk" assets/datadog.buildId 2>/dev/null | tr -d '[:space:]')" = "$build_id" ] || fail "the APK's assets/datadog.buildId is not $build_id"
[ "$(unzip -p "$aab" base/assets/datadog.buildId 2>/dev/null | tr -d '[:space:]')" = "$build_id" ] || fail "the AAB's assets/datadog.buildId is not $build_id"

unzip -p "$aab" BUNDLE-METADATA/com.android.tools.build.obfuscation/proguard.map > "$out" 2>/dev/null || true
grep -q '^# compiler: R8' < <(head -n 5 "$out") || fail "the AAB carries no R8 mapping"
echo "mapping_file_id $id, datadog build id $build_id, mapping $(wc -c < "$out" | tr -d ' ') bytes"
