#!/usr/bin/env bash
# Regenerates the app's baseline profile on a booted emulator (API 33+, no root needed), the way androidx's
# BaselineProfileRule did under Gradle: cold-start the app, have profileinstaller flush ART's profile while it runs,
# then dump the classes and methods ART recorded.
#
#   scripts/baseline-profile.sh <apk> <out>
#
# The APK must be an unobfuscated release build (scheduled-baseline.yml appends -dontobfuscate), so the rules name the
# source's classes. Its R8 still shrinks and inlines, so the profile names only methods a release build keeps.
# The journey is cold start only: CI has no radio to connect to.
# BASELINE_RUNS sets the number of cold starts (default 5); BASELINE_MIN_OWN_RULES the fewest org/meshtastic
# rules a good run dumps (default 1000; cold starts dump about 3,000).
set -euo pipefail

apk=$1
out=$2
runs=${BASELINE_RUNS:-5}
min_own=${BASELINE_MIN_OWN_RULES:-1000}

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
  # am start reports ok for an app that then crashes, which leaves ART nothing to record.
  [ -n "$(sh_out pidof "$pkg")" ] || { adb logcat -d -b crash >&2; echo "::error::$pkg died after cold start $run" >&2; exit 1; }
  # profileinstaller answers 12 (RESULT_SAVE_PROFILE_SIGNALLED) once it has asked ART to write the profile.
  saved=$(sh_out am broadcast -a androidx.profileinstaller.action.SAVE_PROFILE "$pkg/androidx.profileinstaller.ProfileInstallReceiver")
  grep -q 'result=12' <<<"$saved" || { echo "$saved" >&2; echo "::error::profileinstaller did not save the profile after cold start $run" >&2; exit 1; }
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
# Too few rules for the app's own code means ART recorded a broken start; keep the committed profile.
[ "$own" -ge "$min_own" ] || { echo "::error::the dumped profile has $own org/meshtastic rules, under $min_own" >&2; exit 1; }
mv "$raw" "$out"
