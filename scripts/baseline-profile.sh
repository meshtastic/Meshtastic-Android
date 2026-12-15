#!/usr/bin/env bash
# Regenerates the app's baseline profile on a booted emulator (API 33+, no root needed), the way androidx's
# BaselineProfileRule did under Gradle: cold-start the app, have profileinstaller flush ART's profile while it runs,
# then dump the classes and methods ART recorded.
#
#   scripts/baseline-profile.sh <apk> <out>
#
# The APK must be a release build R8 neither shrank, optimized nor obfuscated (scheduled-baseline.yml appends
# -dontshrink -dontoptimize -dontobfuscate), so the rules name the source's classes and the release build's R8
# rewrites them as it does the app. The journey is cold start only: CI has no radio to connect to.
# BASELINE_RUNS sets the number of cold starts (default 5).
set -euo pipefail

apk=$1
out=$2
runs=${BASELINE_RUNS:-5}

sdk=${ANDROID_HOME:?ANDROID_HOME is unset}
tools="$sdk/build-tools/$(find "$sdk/build-tools" -mindepth 1 -maxdepth 1 -exec basename {} \; | sort -V | tail -1)"
badging=$("$tools/aapt2" dump badging "$apk")
pkg=$(sed -n "s/^package: name='\([^']*\)'.*/\1/p" <<<"$badging")
activity=$(sed -n "s/^launchable-activity: name='\([^']*\)'.*/\1/p" <<<"$badging")
[ -n "$pkg" ] && [ -n "$activity" ] || { echo "::error::no package or launchable activity in $apk" >&2; exit 1; }

log() { echo "[$(date +%H:%M:%S)] $*" >&2; }
sh_out() { adb shell "$@" | tr -d '\r'; }

[ "$(sh_out getprop ro.build.version.sdk)" -ge 33 ] || { echo "::error::pm dump-profiles without root needs API 33+" >&2; exit 1; }

log "installing $pkg"
adb install -r -g "$apk" >/dev/null
adb shell cmd package compile --reset "$pkg" >/dev/null

for run in $(seq "$runs"); do
  adb shell am force-stop "$pkg"
  start=$(sh_out am start -W -n "$pkg/$activity")
  grep -q '^Status: ok' <<<"$start" || { echo "$start" >&2; echo "::error::cold start $run did not complete" >&2; exit 1; }
  log "cold start $run: $(grep -E '^(TotalTime|WaitTime)' <<<"$start" | tr '\n' ' ')"
  # Lets startup's deferred work run before the profile is flushed.
  sleep 10
  adb shell am broadcast -a androidx.profileinstaller.action.SAVE_PROFILE "$pkg/androidx.profileinstaller.ProfileInstallReceiver" >/dev/null
  sleep 2
done
adb shell am force-stop "$pkg"

# pm dump-profiles reads the reference profile; compiling with speed-profile merges the recorded one into it.
adb shell cmd package compile -f -m speed-profile "$pkg" >/dev/null
adb shell pm dump-profiles --dump-classes-and-methods "$pkg"
raw=$(mktemp)
sh_out cat "/data/misc/profman/$pkg-primary.prof.txt" > "$raw"
rules=$(grep -c . "$raw" || true)
own=$(grep -c '^[HSP]*Lorg/meshtastic/' "$raw" || true)
log "dumped $rules rules, $own of them in org/meshtastic"
# A profile with no rules for the app's own code means ART recorded nothing useful; keep the committed one.
[ "$own" -gt 0 ] || { echo "::error::the dumped profile has no org/meshtastic rules" >&2; exit 1; }
mv "$raw" "$out"
