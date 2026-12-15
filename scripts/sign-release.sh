#!/usr/bin/env bash
# Signs an unsigned release APK or AAB after the build, from a keystore.properties and its keystore in <signing-dir>.
#
# The Toolchain's own signing adds AGP's dependency-info block to APKs (signing block id 0x504b4453) and
# BUNDLE-METADATA/com.android.tools.build.libraries/dependencies.pb to bundles, and has no switch to leave them out
# (Gradle's dependenciesInfo { includeInApk = false; includeInBundle = false }). Release builds are therefore built
# without keystore.properties in the module and signed here: apksigner for APKs (v2 and v3), jarsigner for bundles.
#
# usage: scripts/sign-release.sh <signing-dir> <in.apk|in.aab> <out.apk|out.aab>
# env:   ANDROID_HOME (build-tools for zipalign and apksigner)
set -euo pipefail

dir=${1:?signing directory with keystore.properties}
in=${2:?unsigned apk or aab}
out=${3:?signed output}

props="$dir/keystore.properties"
prop() { sed -n "s/^$1[[:space:]]*=[[:space:]]*//p" "$props" | head -n 1 | tr -d '\r'; }
store=$(prop storeFile)
alias_=$(prop keyAlias)
KS_PASS=$(prop storePassword)
KEY_PASS=$(prop keyPassword)
export KS_PASS KEY_PASS
for v in store alias_ KS_PASS KEY_PASS; do
  [ -n "${!v}" ] || { echo "::error::keystore.properties has no value for $v" >&2; exit 1; }
done
case $store in /*) ks=$store ;; *) ks="$dir/$store" ;; esac
[ -f "$ks" ] || { echo "::error::keystore $ks not found" >&2; exit 1; }

tools="$ANDROID_HOME/build-tools/$(find "$ANDROID_HOME/build-tools" -mindepth 1 -maxdepth 1 -printf '%f\n' | sort -V | tail -1)"
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT

case $in in
  *.apk)
    "$tools/zipalign" -p -f 4 "$in" "$work/aligned.apk"
    "$tools/apksigner" sign --ks "$ks" --ks-key-alias "$alias_" --ks-pass env:KS_PASS --key-pass env:KEY_PASS \
      --out "$out" "$work/aligned.apk"
    ;;
  *.aab)
    cp "$in" "$work/bundle.aab"
    zip -q -d "$work/bundle.aab" 'BUNDLE-METADATA/com.android.tools.build.libraries/*' || true
    jarsigner -keystore "$ks" -storepass:env KS_PASS -keypass:env KEY_PASS -sigalg SHA256withRSA -digestalg SHA-256 \
      "$work/bundle.aab" "$alias_" > /dev/null
    cp "$work/bundle.aab" "$out"
    ;;
  *)
    echo "::error::$in is neither an apk nor an aab" >&2
    exit 1
    ;;
esac
