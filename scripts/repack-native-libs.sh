#!/usr/bin/env bash
# Repacks an unsigned foss APK with deflated native libraries, optionally for one ABI (scripts/RepackNativeLibs.java).
#
# usage: scripts/repack-native-libs.sh <in.apk> <out.apk> [<abi>]
#
# Runs on the Toolchain's own Temurin JDK, whose bundled zlib deflates the same bytes on every host; a system zlib or
# zlib-ng does not, and F-Droid's rebuild must reproduce these bytes. The JDK is pinned here: when the Toolchain moves to
# another one, this fails until JDK below is updated, since the new one may deflate differently.
set -euo pipefail

JDK=25.0.5.1+2

# KOTLIN_SHARED_CACHE_DIR is where CI's kotlin-toolchain-setup puts the Toolchain's caches; the rest are its defaults.
roots=("${KOTLIN_SHARED_CACHE_DIR:-}" "$HOME/.cache/JetBrains/Kotlin" "$HOME/Library/Caches/JetBrains/Kotlin")
java=
for root in "${roots[@]}"; do
  [ -n "$root" ] && [ -d "$root/extract.cache" ] || continue
  for home in "$root"/extract.cache/*OpenJDK25U-jdk_*/"jdk-$JDK" "$root"/extract.cache/*OpenJDK25U-jdk_*/"jdk-$JDK/Contents/Home"; do
    if [ -x "$home/bin/java" ]; then java=$home/bin/java; break 2; fi
  done
done
[ -n "$java" ] || { echo "::error::no Toolchain JDK $JDK under ${roots[*]}; run ./kotlin first or update JDK in $0" >&2; exit 1; }

exec "$java" "$(dirname "$0")/RepackNativeLibs.java" "$@"
