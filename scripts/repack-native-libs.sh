#!/usr/bin/env bash
# Repacks an unsigned foss APK with deflated native libraries, optionally for one ABI (scripts/RepackNativeLibs.java).
#
# usage: scripts/repack-native-libs.sh <in.apk> <out.apk> [<abi>]
#
# Runs on a Temurin JDK 25: its bundled zlib deflates the same bytes on every host, a system zlib or zlib-ng does not.
# Like the Toolchain, it takes JAVA_HOME when that fits (GitHub's runners) and otherwise the JDK the Toolchain downloaded,
# the newest patch if there are several.
set -euo pipefail

# KOTLIN_SHARED_CACHE_DIR is where CI's kotlin-toolchain-setup puts the Toolchain's caches; the rest are its defaults.
roots=("${KOTLIN_SHARED_CACHE_DIR:-}" "$HOME/.cache/JetBrains/Kotlin" "$HOME/Library/Caches/JetBrains/Kotlin")
java=
release="${JAVA_HOME:-}/release"
if [ -f "$release" ] && grep -q '^JAVA_VERSION="25' "$release" && grep -q '^IMPLEMENTOR="Eclipse Adoptium"' "$release"; then
  java=$JAVA_HOME/bin/java
fi
for root in "${roots[@]}"; do
  [ -z "$java" ] && [ -n "$root" ] && [ -d "$root/extract.cache" ] || continue
  java=$(find "$root/extract.cache" -maxdepth 6 -path '*OpenJDK25U-jdk_*/jdk-25*/bin/java' | awk -F/jdk-25 '{print $NF "\t" $0}' | sort -V | tail -1 | cut -f2)
done
[ -n "$java" ] || { echo "::error::no Temurin JDK 25 in JAVA_HOME or under ${roots[*]}; run ./kotlin first" >&2; exit 1; }

exec "$java" "$(dirname "$0")/RepackNativeLibs.java" "$@"
