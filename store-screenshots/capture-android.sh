#!/usr/bin/env bash
#
# Copyright (c) 2026 Meshtastic LLC
#
# This program is free software: you can redistribute it and/or modify
# it under the terms of the GNU General Public License as published by
# the Free Software Foundation, either version 3 of the License, or
# (at your option) any later version.
#
# This program is distributed in the hope that it will be useful,
# but WITHOUT ANY WARRANTY; without even the implied warranty of
# MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
# GNU General Public License for more details.
#
# You should have received a copy of the GNU General Public License
# along with this program.  If not, see <https://www.gnu.org/licenses/>.
#
# Captures one flavor's store screenshots from the real debug app on its own emulator, driven from the host with
# Google's Android CLI (`android`) and adb. The app is connected to Demo Mode's hidden showcase mesh and every screen is
# reached by a deep link, so the flow does not depend on the display language.
#
#   capture-android.sh <google|foss> <output dir> [phone|tv|xr|foldable|desktop]
#
# Build the APK first: `./kotlin build -m android-<foss|google> -p android -v debug`. The PNGs land in
# <output dir>/<flavor>/<type>Screenshots, or <output dir>/<flavor>-tv/tvScreenshots for the tv set, which needs an
# Android TV image. The xr, foldable and desktop sets are the phone emulator at the sizes Play asks for: a 16:9 panel, an
# unfolded 1:1, an unfolded 4:3 and a folded 10:16 screen, and a 16:9 window. The emulator's logcat lands in <output dir>/test-results/<name>.
#
# Environment:
#   ANDROID_CLI   the Android CLI binary (default: android)
#   STORE_APK     the debug APK (default: the Toolchain's build output for the flavor)
#   STORE_AVD     the AVD to use and, if missing, create (default: store-phone or store-tv)
#   STORE_IMAGE   the system image for a created AVD (default: Android 36, Google Play or Google TV)
set -euo pipefail
ARGS=("$@")

USAGE="usage: capture-android.sh <google|foss> <output dir> [phone|tv|xr|foldable|desktop]"
FLAVOR=${1:?$USAGE}
OUT=${2:?$USAGE}
GROUP=${3:-phone}
case "$FLAVOR" in
  google) MODULE=android-google ;;
  foss) MODULE=android-foss ;;
  *) echo "$USAGE" >&2; exit 1 ;;
esac
case "$GROUP" in
  phone)
    NAME=$FLAVOR
    AVD=${STORE_AVD:-store-phone}
    IMAGE=${STORE_IMAGE:-system-images;android-36;google_apis;x86_64}
    PROFILE=pixel_6
    # <fastlane folder> <width> <height> <density>
    FORM_FACTORS=("phoneScreenshots 1080 1920 400" "sevenInchScreenshots 1080 1920 288" "tenInchScreenshots 2560 1440 320")
    ;;
  xr)
    NAME=$FLAVOR-xr
    AVD=${STORE_AVD:-store-phone}
    IMAGE=${STORE_IMAGE:-system-images;android-36;google_apis;x86_64}
    PROFILE=pixel_6
    FORM_FACTORS=("xrScreenshots 1920 1080 240")
    ;;
  desktop)
    NAME=$FLAVOR-desktop
    AVD=${STORE_AVD:-store-phone}
    IMAGE=${STORE_IMAGE:-system-images;android-36;google_apis;x86_64}
    PROFILE=pixel_6
    FORM_FACTORS=("chromebookScreenshots 1920 1080 200")
    ;;
  foldable)
    NAME=$FLAVOR-foldable
    AVD=${STORE_AVD:-store-phone}
    IMAGE=${STORE_IMAGE:-system-images;android-36;google_apis;x86_64}
    PROFILE=pixel_6
    FORM_FACTORS=("foldableScreenshots/unfolded_1x1 1920 1920 360" "foldableScreenshots/unfolded_4x3 2160 1620 360"
      "foldableScreenshots/folded_10x16 1200 1920 420")
    ;;
  tv)
    NAME=$FLAVOR-tv
    AVD=${STORE_AVD:-store-tv}
    IMAGE=${STORE_IMAGE:-system-images;android-36;android-tv;x86_64}
    PROFILE=tv_1080p
    FORM_FACTORS=("tvScreenshots 1920 1080 320")
    ;;
  *) echo "$USAGE" >&2; exit 1 ;;
esac

APP_ID=com.geeksville.mesh.$FLAVOR.debug
APK=${STORE_APK:-build/tasks/_${MODULE}_buildAndroidDebug/gradle-project-debug.apk}
ANDROID=${ANDROID_CLI:-android}
# The CLI installs adb into the SDK's platform-tools, which a hosted runner does not put on PATH.
command -v adb >/dev/null || PATH="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Android/Sdk}}/platform-tools:$PATH"
SHOTS="$OUT/$NAME"
RESULTS="$OUT/test-results/$NAME"

# Demo Mode's hidden showcase mesh (MockScenario.SHOWCASE in :core:data) and the nodes the detail shots open.
SHOWCASE_ADDRESS=mshowcase
SHOWCASE_NODE_NAME="Base Camp"
# MockRadioTransport's log line once it has sent the node database.
SHOWCASE_NODES_SENT="Mock transport answering node-info stage"
RIDGE_TOP_NUM=$((0xe1e22a35 - 0x100000000))
SUMMIT_SOLAR_NUM=$((0x13f09802))
LAUNCHER=com.google.android.apps.nexuslauncher
NOT_RESPONDING="t responding"
TRUST_DIALOG_TITLE="Connect to this device?"
ONBOARDING_START="Get started"
SETTLE_S=3
MAP_DRAWN_TIMEOUT_S=45
MAP_BLANK_PERCENT=70
CONNECT_ATTEMPTS=3
MAX_RESTARTS=2
CONNECT_TIMEOUT_S=90
SHOT_ATTEMPTS=3
READ_ATTEMPTS=6
STATUS_BAR_ATTEMPTS=8
STATUS_BAR_TIMEOUT_S=20
SYSTEMUI_SERVICE=com.android.systemui/.SystemUIService
UNREAD_DIVIDER="New messages below"
SCROLL_BUTTON="Scroll to bottom"
NEWEST_MESSAGE="Lunch at the lookout"
MESSAGE_BEFORE="Bringing the truck around"

[ -f "$APK" ] || { echo "::error::$APK not built" >&2; exit 1; }
mkdir -p "$SHOTS" "$RESULTS"

SERIAL=""
LOGCAT_PID=""
SHOWCASE_PID=""
FOCUS=""
STATUS_BAR_PID=""
STATUS_BAR_BYTES=0
STARTED=false
RESTARTS=${STORE_RESTARTS:-0}
IS_TV=false
[ "$GROUP" = tv ] && IS_TV=true
FILL_DETAIL=$IS_TV
[ "$GROUP" = desktop ] && FILL_DETAIL=true

log() { echo "[$(date +%H:%M:%S)] $*" >&2; }
adbd() { adb -s "$SERIAL" "$@"; }
# Shell output without the CRs adb adds.
sh_out() { adbd shell "$@" | tr -d '\r'; }
sh_run() { adbd shell "$@" >/dev/null; }
layout() { timeout 30 "$ANDROID" layout --device "$SERIAL" --no-idle 2>/dev/null || true; }

# The CLI's stop talks to the emulator console and times out on a loaded host, so the console kill backs it up; the wait
# makes sure nothing of ours outlives the script.
stop_emulator() {
  local _ devices
  timeout 40 "$ANDROID" emulator stop "$AVD" >/dev/null 2>&1 || true
  for _ in $(seq 10); do
    devices=$(adb devices)
    grep -q "^$SERIAL" <<<"$devices" || return 0
    adbd emu kill >/dev/null 2>&1 || true
    sleep 3
  done
  echo "::warning::$SERIAL is still running" >&2
}

cleanup() {
  local status=$? lost=false
  if [ "$status" -ne 0 ] && [ "$STARTED" = true ] && [ "$(adbd get-state 2>/dev/null)" != device ]; then lost=true; fi
  if [ -n "$LOGCAT_PID" ]; then kill "$LOGCAT_PID" 2>/dev/null || true; fi
  rm -f "$RESULTS/screen.raw" "$RESULTS/shot.png"
  if [ "$status" -ne 0 ]; then
    # An emulator that died takes its logcat with it; the host says whether it was killed.
    { adb devices -l; free -m; sudo -n dmesg 2>/dev/null | grep -iE 'out of memory|killed process|qemu' | tail -20; } \
      > "$RESULTS/host-$RESTARTS.txt" 2>&1 || true
  fi
  if [ -n "$SERIAL" ]; then
    sh_run wm size reset || true
    sh_run wm density reset || true
    if [ "$IS_TV" = false ]; then
      demo exit || true
      sh_run settings delete secure icon_blacklist || true
      sh_run pm enable "$LAUNCHER" || true
    fi
  fi
  if [ "$STARTED" = true ]; then
    stop_emulator
  fi
  if [ "$lost" = true ] && [ "$RESTARTS" -lt "$MAX_RESTARTS" ]; then
    echo "::warning::the emulator died; starting it again for the shots that are missing" >&2
    trap - EXIT
    STORE_RESTARTS=$((RESTARTS + 1)) exec "$0" "${ARGS[@]}"
  fi
  exit "$status"
}
trap cleanup EXIT

# `android emulator create` takes a hardware profile only, so the image and the headless GPU settings are pinned here.
ensure_avd() {
  local sdk=${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Android/Sdk}}
  local avdmanager=$sdk/cmdline-tools/latest/bin/avdmanager
  local avds
  avds=$("$ANDROID" emulator list 2>/dev/null || true)
  if grep -qx "$AVD" <<<"$avds"; then return; fi
  log "creating $AVD from $IMAGE"
  echo no | "$avdmanager" create avd -n "$AVD" -k "$IMAGE" -d "$PROFILE" --force >/dev/null
  local config=$HOME/.android/avd/$AVD.avd/config.ini
  sed -i.bak -e 's/^hw.gpu.mode=.*/hw.gpu.mode=swiftshader_indirect/' -e 's/^hw.gpu.enabled=.*/hw.gpu.enabled=yes/' \
    -e 's/^hw.ramSize=.*/hw.ramSize=3072/' -e 's/^hw.audioOutput=.*/hw.audioOutput=no/' "$config"
  rm -f "$config.bak"
}

start_emulator() {
  log "starting $AVD"
  local started
  started=$("$ANDROID" emulator start --cold --headless "$AVD" 2>&1 | tr '\r' '\n') || { echo "$started" | tail -20 >&2; exit 1; }
  # An emulator the CLI adopted rather than started is left running.
  if grep -q 'started as' <<<"$started"; then STARTED=true; fi
  SERIAL=$(echo "$started" | sed -n "s/.* as '\{0,1\}\(emulator-[0-9]*\)'\{0,1\}.*/\1/p" | tail -1)
  [ -n "$SERIAL" ] || { echo "$started" | tail -20 >&2; echo "::error::no emulator serial" >&2; exit 1; }
  log "emulator is $SERIAL"
  adbd wait-for-device
  until [ "$(sh_out getprop sys.boot_completed)" = 1 ]; do sleep 2; done
  # Streamed rather than dumped at exit, so it survives an emulator that goes offline.
  adb -s "$SERIAL" logcat -v threadtime > "$RESULTS/logcat-$RESTARTS.txt" 2>&1 &
  LOGCAT_PID=$!
  sh_run settings put global hide_error_dialogs 1
}

demo() { sh_run am broadcast -a com.android.systemui.demo -e command "$@"; }

# No launcher: a stalled one over a cold software-rendered emulator, and on a large screen its taskbar along the bottom
# of every shot. A TV has neither the Pixel Launcher nor a SystemUI status bar.
prepare_phone() {
  sh_run pm disable-user --user 0 "$LAUNCHER"
  # Demo mode's network icons come out as two wifi icons on one run and a signal with an exclamation mark on the next.
  sh_run settings put secure icon_blacklist wifi,mobile
  sh_run settings put global sysui_demo_allowed 1
  sleep "$SETTLE_S"
}

systemui_pid() { sh_out pidof com.android.systemui || true; }

# True while the SystemUI that took the last demo burst is still running and still in demo mode.
status_bar_clean() {
  local state
  if [ "$IS_TV" = true ]; then return 0; fi
  [ -n "$STATUS_BAR_PID" ] && [ "$(systemui_pid)" = "$STATUS_BAR_PID" ] || return 1
  state=$(sh_out dumpsys activity service "$SYSTEMUI_SERVICE" DemoModeController)
  grep -qF "isInDemoMode=true" <<<"$state"
}

# Read in full first: cutting the stream short can take the device offline.
status_bar_sum() {
  adbd exec-out screencap > "$RESULTS/screen.raw" 2>/dev/null || return 1
  head -c "$STATUS_BAR_BYTES" "$RESULTS/screen.raw" | md5sum
}

# <hhmm> <checksum>: sets the demo clock and prints the checksum of the status bar's pixels once it differs from the one
# given and holds still. A slow emulator redraws seconds after the command. Fails when the bar does not change.
status_bar_at() {
  local time=$1 before=$2 last="" now deadline=$((SECONDS + STATUS_BAR_TIMEOUT_S))
  while [ "$SECONDS" -lt "$deadline" ]; do
    demo clock -e hhmm "$time"
    demo notifications -e visible false
    sleep 1
    now=$(status_bar_sum) || continue
    if [ "$now" != "$before" ] && [ "$now" = "$last" ]; then echo "$now"; return; fi
    last=$now
  done
  return 1
}

# SystemUI demo mode, sent again after every display change, which can rebuild the status bar. A SystemUI that is cold or
# has just restarted can report demo mode and still show the real time, so the clock has to follow the demo commands.
clean_status_bar() {
  local attempt other shown
  for attempt in $(seq "$STATUS_BAR_ATTEMPTS"); do
    sleep "$SETTLE_S"
    STATUS_BAR_PID=$(systemui_pid)
    demo exit
    demo enter
    demo battery -e level 100 -e plugged false
    # Both icons are hidden, but without service SystemUI shows a satellite icon, which cannot be.
    demo network -e wifi show -e level 4 -e fully true -e mobile show -e datatype none -e level 4 -e sims 1 -e nosim hide
    # 11:11 comes round to the same pixels, so it was the clock that changed them.
    if other=$(status_bar_at 1111 "") && shown=$(status_bar_at 0941 "$other") &&
      [ "$(status_bar_at 1111 "$shown")" = "$other" ] && [ "$(status_bar_at 0941 "$other")" = "$shown" ] &&
      status_bar_clean; then
      return
    fi
    log "SystemUI did not take the clean status bar on attempt $attempt"
  done
  adbd exec-out screencap -p > "$RESULTS/status-bar.png" 2>/dev/null || true
  echo "::error::the status bar never followed demo mode in $STATUS_BAR_ATTEMPTS attempts; see test-results/$NAME" >&2
  exit 1
}

# Launches through the debug build's shell-only alias, the one launch the app honours the switches on.
open_link() {
  local path=$1 flags=${2:-}
  sh_run "am start -W $flags -a android.intent.action.VIEW -d 'https://meshtastic.org/$path' \
    -n $APP_ID/org.meshtastic.app.AutomationLauncher --ez skip_onboarding true --ez skip_connect_confirm true"
}

# Relaunches the app into the showcase mesh and waits for our node's name. If the trust dialog or onboarding still
# shows, the first is confirmed and the second relaunches.
connect_to_showcase() {
  local attempt deadline tree
  for attempt in $(seq "$CONNECT_ATTEMPTS"); do
    sh_run am force-stop "$APP_ID"
    adbd logcat -c
    open_link "connections?address=$SHOWCASE_ADDRESS" --activity-clear-task
    deadline=$((SECONDS + CONNECT_TIMEOUT_S))
    while [ "$SECONDS" -lt "$deadline" ]; do
      if [ "$(adbd get-state 2>/dev/null)" != device ]; then
        echo "::error::$SERIAL went offline on launch $attempt; see test-results/$NAME" >&2
        exit 1
      fi
      # A layout dump of the TV app never returns on a hosted runner's emulator, so the TV waits for the mock radio
      # to hand over the showcase's nodes; capture_stable then waits for the screen to settle.
      if [ "$IS_TV" = true ]; then
        if grep -qF "$SHOWCASE_NODES_SENT" < <(sh_out logcat -d); then return; fi
        sleep 1
        continue
      fi
      tree=$(layout)
      if grep -qF -- "$SHOWCASE_NODE_NAME" <<<"$tree"; then return; fi
      # One that opened while the emulator booted, before hide_error_dialogs, stays over the app.
      if grep -qF -- "$NOT_RESPONDING" <<<"$tree"; then
        log "a not responding dialog is over the app on attempt $attempt; waiting it out"
        "$ANDROID" input tap --device "$SERIAL" --match first "text=Wait" >/dev/null 2>&1 || true
      fi
      if grep -qF -- "$TRUST_DIALOG_TITLE" <<<"$tree"; then
        log "trust dialog survived skip_connect_confirm on attempt $attempt; confirming"
        "$ANDROID" input tap --device "$SERIAL" --match first "text=Connect" >/dev/null 2>&1 || true
      fi
      if grep -qF -- "$ONBOARDING_START" <<<"$tree"; then
        log "onboarding survived skip_onboarding on attempt $attempt; relaunching"
        break
      fi
    done
  done
  echo "::error::the app never showed $SHOWCASE_NODE_NAME after $CONNECT_ATTEMPTS launches" >&2
  exit 1
}

# Captures until the screen has not changed for <interval> seconds (or <timeout>), leaving the last frame in <file>.
capture_stable() {
  local file=$1 timeout=$2 interval=$3
  local deadline=$((SECONDS + timeout)) since=$SECONDS last="" sum
  while :; do
    "$ANDROID" screen capture --device "$SERIAL" --output "$file" >/dev/null
    sum=$(md5sum < "$file")
    if [ "$sum" != "$last" ]; then last=$sum; since=$SECONDS; fi
    if [ $((SECONDS - since)) -ge "$interval" ]; then return 0; fi
    if [ "$SECONDS" -ge "$deadline" ]; then log "$file never settled; capturing as is"; return 0; fi
  done
}

# Waits for the map to log that its tiles are drawn: Google Maps' onMapLoaded, MapLibre's first idle.
open_and_await_map() {
  local path=$1 deadline=$((SECONDS + MAP_DRAWN_TIMEOUT_S)) logged
  adbd logcat -c
  open_link "$path"
  while [ "$SECONDS" -lt "$deadline" ]; do
    logged=$(sh_out logcat -d -s MapDrawn)
    if grep -qF "tiles drawn" <<<"$logged"; then return; fi
    sleep 1
  done
  log "$path never logged MapDrawn; capturing after the timeout"
}

# True when the thread shows its last two messages and neither the divider nor the button to the end. The messages are
# looked for because a thread that has not loaded has neither, and two because the conversation list shows the newest.
thread_at_end() {
  local tree
  tree=$(layout)
  grep -qF -- "$NEWEST_MESSAGE" <<<"$tree" && grep -qF -- "$MESSAGE_BEFORE" <<<"$tree" &&
    ! grep -qF -e "$UNREAD_DIVIDER" -e "$SCROLL_BUTTON" <<<"$tree"
}

# A thread with unread messages opens at the first of them, behind a "New messages below" divider, and reopens where it
# was left. Only messages on screen are marked read, so it is scrolled to the end and reopened until the divider
# and the button to the end are gone, and left open there.
# The TV has no layout dump to look in, and two opens read its thread.
read_thread() {
  local path=$1 attempt
  for attempt in $(seq "$READ_ATTEMPTS"); do
    open_link "$path"; sleep "$SETTLE_S"
    if [ "$IS_TV" = true ]; then
      if [ "$attempt" -gt 2 ]; then return; fi
    else
      sh_run input swipe $((width / 2)) $((height * 2 / 3)) $((width / 2)) $((height / 4)) 200
      sleep "$SETTLE_S"
      if thread_at_end; then return; fi
    fi
    open_link nodes; sleep "$SETTLE_S"
  done
  log "$path is still not read to the end after $READ_ATTEMPTS opens"
}

# True when one color fills most of the middle of <file>: a map whose tiles have not come. MapLibre does not always log
# that it drew, so the picture decides.
map_blank() {
  local im=magick share
  command -v magick >/dev/null || im=convert
  share=$("$im" "$1" -gravity center -crop 100%x50%+0+0 +repage -format %c histogram:info:- |
    awk '{ n = $1 + 0; total += n; if (n > most) most = n } END { print int(100 * most / total) }')
  [ "$share" -ge "$MAP_BLANK_PERCENT" ]
}

# <path> <mode>
open_shot() {
  local path=$1 mode=$2
  case "$mode" in
    read) read_thread "$path" ;;
    map) open_and_await_map "$path" ;;
    *) open_link "$path" ;;
  esac
  sleep 2
}

app_pid() { sh_out pidof "$APP_ID" || true; }

# True while the process that connected to the showcase is still the one in front. A relaunched app can be in front too,
# but without the mesh loaded.
showcase_in_front() {
  local windows
  windows=$(sh_out dumpsys window)
  FOCUS=$(grep -m1 mCurrentFocus <<<"$windows" || true)
  grep -qF "$APP_ID" <<<"$FOCUS" && [ "$(app_pid)" = "$SHOWCASE_PID" ]
}

# <file name> <path> <tv path> <stable timeout s> <stable interval s> <mode>
# Play services restarts itself to apply its first configuration on a new emulator, and Android kills the app with it,
# so a shot that loses the app reconnects and is taken again.
capture_shot() {
  local folder=$1 file=$2 path=$3 tv_path=$4 timeout=$5 interval=$6 mode=$7
  local attempt shot=$RESULTS/shot.png
  if [ "$RESTARTS" -gt 0 ] && [ -f "$SHOTS/$folder/$file.png" ]; then return; fi
  [ "$FILL_DETAIL" = true ] && [ -n "$tv_path" ] && path=$tv_path
  mkdir -p "$SHOTS/$folder"
  for attempt in $(seq "$SHOT_ATTEMPTS"); do
    if ! status_bar_clean; then clean_status_bar; fi
    open_shot "$path" "$mode"
    if showcase_in_front; then
      capture_stable "$shot" "$timeout" "$interval"
      # Checked again, since the app or the status bar can go while the screen settles.
      if showcase_in_front && status_bar_clean; then
        # The last attempt is kept: a build without a Maps key never draws.
        if [ "$mode" = map ] && map_blank "$shot"; then
          log "the map is blank on attempt $attempt"
          if [ "$attempt" -lt "$SHOT_ATTEMPTS" ]; then continue; fi
        fi
        if [ "$mode" = read ] && [ "$IS_TV" = false ] && ! thread_at_end; then
          log "the thread is not at its end on attempt $attempt"
          continue
        fi
        mv "$shot" "$SHOTS/$folder/$file.png"
        log "saved $SHOTS/$folder/$file.png"
        return
      fi
    fi
    rm -f "$shot"
    if showcase_in_front; then
      log "lost the status bar on attempt $attempt at $file"
      continue
    fi
    log "lost the app on attempt $attempt at $file (pid $SHOWCASE_PID, now $(app_pid); in front: $FOCUS)"
    if [ "$attempt" -lt "$SHOT_ATTEMPTS" ]; then connect_to_showcase; SHOWCASE_PID=$(app_pid); fi
  done
  echo "::error::$APP_ID, the status bar or the screen did not hold still while capturing $file" >&2
  exit 1
}

ensure_avd
start_emulator
log "installing $APK"
"$ANDROID" install --device "$SERIAL" --apks "$APK" --install-options "-g -t" >/dev/null
if [ "$IS_TV" = false ]; then prepare_phone; fi

for spec in "${FORM_FACTORS[@]}"; do
  read -r folder width height density <<<"$spec"
  if [ "$RESTARTS" -gt 0 ] && [ -f "$SHOTS/$folder/5_channels.png" ]; then continue; fi
  log "form factor $folder ${width}x${height} @${density}"
  sh_run wm size "${width}x${height}"
  sh_run wm density "$density"
  # The top 24 dp of a raw RGBA screencap.
  STATUS_BAR_BYTES=$((width * 4 * 24 * density / 160))
  if [ "$IS_TV" = false ]; then clean_status_bar; fi
  connect_to_showcase
  SHOWCASE_PID=$(app_pid)
  # The TV and desktop list-detail would leave the right pane empty at the bare list; Ridge Top is already shot 4.
  capture_shot "$folder" 1_messages "messages/0^all" "" 30 2 read
  capture_shot "$folder" 2_nodes nodes "nodes/$SUMMIT_SOLAR_NUM" 30 2 plain
  capture_shot "$folder" 3_map map "" 120 8 map
  capture_shot "$folder" 4_node_detail "nodes/$RIDGE_TOP_NUM" "" 30 2 plain
  capture_shot "$folder" 5_channels channels "" 30 2 plain
done
log "done: $(find "$SHOTS" -name '*.png' | wc -l) PNGs in $SHOTS"
