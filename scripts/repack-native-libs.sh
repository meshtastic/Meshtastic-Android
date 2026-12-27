#!/usr/bin/env bash
# Repacks an unsigned foss APK with deflated native libraries, optionally for one ABI (scripts/RepackNativeLibs.java).
#
# usage: scripts/repack-native-libs.sh <in.apk> <out.apk> [<abi>]
#
# Runs on the Temurin JDK 25 the Toolchain downloaded: its bundled zlib deflates the same bytes on every host, a system
# zlib or zlib-ng does not. A fresh machine gets the newest 25 patch, so no exact version is assumed; the newest one wins.
set -euo pipefail

# KOTLIN_SHARED_CACHE_DIR is where CI's kotlin-toolchain-setup puts the Toolchain's caches; the rest are its defaults.
roots=("${KOTLIN_SHARED_CACHE_DIR:-}" "$HOME/.cache/JetBrains/Kotlin" "$HOME/Library/Caches/JetBrains/Kotlin")
java=
for root in "${roots[@]}"; do
  [ -n "$root" ] && [ -d "$root/extract.cache" ] || continue
  java=$(find "$root/extract.cache" -maxdepth 6 -path '*OpenJDK25U-jdk_*/jdk-25*/bin/java' | awk -F/jdk-25 '{print $NF "\t" $0}' | sort -V | tail -1 | cut -f2)
  [ -z "$java" ] || break
done
[ -n "$java" ] || { echo "::error::no Toolchain JDK 25 under ${roots[*]}; run ./kotlin first" >&2; exit 1; }

exec "$java" "$(dirname "$0")/RepackNativeLibs.java" "$@"
