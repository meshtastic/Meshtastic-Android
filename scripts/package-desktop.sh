#!/usr/bin/env bash
# Wrap the desktop executable jar in this OS's native installers, named as the Gradle build named them.
#
#   scripts/package-desktop.sh <version> <platform-id> <executable-jar> <out-dir>
#
# <platform-id> is linux-x64, linux-arm64, macos-arm64 or windows-x64. Output in <out-dir>:
#   linux:   meshtastic-desktop_<v>-1_<arch>.deb, meshtastic-desktop-<v>-1.<arch>.rpm (jpackage's names),
#            Meshtastic_Desktop-<v>-<uname -m>.AppImage and its .zsync (installed AppImages update through the .zsync)
#   macos:   "Meshtastic Desktop-<v>.dmg"
#   windows: "Meshtastic Desktop-<v>.msi" and "Meshtastic Desktop-<v>.exe"
# The installers carry only <platform-id>'s Skiko, Filament and MapLibre libraries. With KEEP_JAR=true the jar inside them
# is also written as Meshtastic_Desktop-<v>-<id>.jar.
# The bundled runtime is a jlinked JetBrains Runtime from the Kotlin Toolchain's cache (run `./kotlin package` first) or
# $DESKTOP_JDK, a JBR SDK with jlink and jpackage. On macOS, SIGN_MACOS=true signs with APPLE_SIGNING_IDENTITY (hardened
# runtime, desktopApp/entitlements.plist) and notarizes with APPLE_ID, APPLE_APP_SPECIFIC_PASSWORD and APPLE_TEAM_ID;
# otherwise the app is signed ad hoc.
set -euo pipefail

root=$(cd "$(dirname "$0")/.." && pwd)

[ $# -eq 4 ] || { sed -n '2,16p' "$0" | sed 's/^# \{0,1\}//' >&2; exit 2; }
label=$1 id=$2 jar=$3 out=$4
[[ $label =~ ^([0-9]+)\.([0-9]+)\.([0-9]+)([0-9A-Za-z.+-]*)$ ]] || { echo "not a version: '$label'" >&2; exit 2; }
version="$((10#${BASH_REMATCH[1]})).$((10#${BASH_REMATCH[2]})).$((10#${BASH_REMATCH[3]}))"
[ -f "$jar" ] || { echo "no jar at $jar" >&2; exit 2; }
res=$root/desktopApp/src/main/resources
name="Meshtastic Desktop"
bundle_id=org.meshtastic.MeshtasticDesktop

case $id in
  linux-x64|linux-arm64|macos-arm64|windows-x64) ;;
  *) echo "not a platform id: '$id'" >&2; exit 2 ;;
esac

find_jdk() {
  if [ -n "${DESKTOP_JDK:-}" ]; then echo "$DESKTOP_JDK"; return; fi
  local roots=() r tool
  if [ -n "${KOTLIN_SHARED_CACHE_DIR:-}" ]; then roots+=("$KOTLIN_SHARED_CACHE_DIR"); fi
  roots+=("$HOME/.cache/JetBrains/Kotlin" "$HOME/Library/Caches/JetBrains/Kotlin")
  if [ -n "${LOCALAPPDATA:-}" ]; then roots+=("$LOCALAPPDATA/JetBrains/Kotlin"); fi
  for r in "${roots[@]}"; do
    [ -d "$r" ] || continue
    tool=$(find "$r" -path '*jbrsdk*' -path '*/bin/jpackage*' 2>/dev/null | sort | tail -1)
    if [ -n "$tool" ]; then dirname "$(dirname "$tool")"; return; fi
  done
  echo "no JBR SDK found: run ./kotlin package first, or set DESKTOP_JDK" >&2
  return 1
}
jdk=$(find_jdk)

work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
mkdir -p "$work/in" "$out"

# BouncyCastle ships signed; its signature files make the JVM reject a jar that merges its classes.
# Skiko, Filament and MapLibre arrive with every platform's native library; keep the one this package runs on, and stop if
# it is missing, because the app starts without the map's renderer.
python3 -I - "$jar" "$work/in/app.jar" "$id" <<'PY'
import io, re, sys, zipfile
src, dst, platform = sys.argv[1:]
sig = re.compile(r"META-INF/[^/]+\.(SF|RSA|DSA|EC)$", re.I)
natives = {
    "Skiko": re.compile(r"(?:^|/)(?:lib)?skiko-((?:linux|macos|windows)-\w+)\.(?:so|dylib|dll)(?:\.sha256)?$"),
    "Filament": re.compile(r"/filament-jni-runtime-(\w+-\w+)-[^/]+\.jar$"),
    "MapLibre": re.compile(r"/maplibre-native-ffi-runtime-[^/]+-natives-(\w+-\w+)\.jar$"),
}
kept = set()

def wanted(name):
    for library, pattern in natives.items():
        if match := pattern.search(name):
            if match[1] != platform:
                return False
            kept.add(library)
    return not sig.match(name)

def copy(zin, out):
    with zipfile.ZipFile(out, "w", zipfile.ZIP_DEFLATED) as zout:
        for item in zin.infolist():
            if wanted(item.filename):
                data = zin.read(item.filename)
                if "/skiko-awt-runtime-" in item.filename:
                    nested = io.BytesIO()
                    copy(zipfile.ZipFile(io.BytesIO(data)), nested)
                    data = nested.getvalue()
                zout.writestr(item, data)

with zipfile.ZipFile(src) as zin:
    copy(zin, dst)
if missing := natives.keys() - kept:
    sys.exit(f"no {', '.join(sorted(missing))} native library for {platform} in {src}; see desktopApp/module.yaml")
PY
if [ "${KEEP_JAR:-}" = true ]; then cp "$work/in/app.jar" "$out/Meshtastic_Desktop-$label-$id.jar"; fi

# What the app loads that jdeps may miss (reflection, JNI): the list the Gradle build pinned, plus what jdeps finds.
pinned=java.base,java.desktop,java.instrument,java.logging,java.management,java.naming,java.net.http,java.prefs,java.sql,jdk.accessibility,jdk.crypto.ec,jdk.httpserver,jdk.security.auth,jdk.unsupported
found=$("$jdk/bin/jdeps" --print-module-deps --ignore-missing-deps --multi-release 25 "$work/in/app.jar" 2>/dev/null | tail -1 || true)
# Windows-ROOT (the OS root store MQTT TLS trusts) lives in a module only the Windows JDK ships.
mscapi=$("$jdk/bin/java" --list-modules | grep -o '^jdk.crypto.mscapi' || true)
modules=$(printf '%s,%s,%s' "$pinned" "$found" "$mscapi" | tr ',' '\n' | grep -E '^[a-z][a-z0-9.]*$' | sort -u | paste -sd, -)
"$jdk/bin/jlink" --add-modules "$modules" --strip-debug --no-header-files --no-man-pages --output "$work/runtime"

# Skiko and SQLite load from the runtime's bin directory before they unpack a DLL into the user's profile, where a Windows
# application control policy can refuse to load it. The app does not start without either.
if [ "$id" = windows-x64 ]; then
  python3 -I - "$work/in/app.jar" "$work/runtime/bin" <<'PY'
import io, os, sys, zipfile
jar, bin_dir = sys.argv[1:]
wanted = {"skiko-windows-x64.dll", "icudtl.dat", "natives/windows_x64/sqliteJni.dll"}
with zipfile.ZipFile(jar) as app:
    for entry in app.namelist():
        if os.path.basename(entry).startswith(("skiko-awt-runtime-", "sqlite-bundled-jvm-")):
            with zipfile.ZipFile(io.BytesIO(app.read(entry))) as library:
                for name in wanted & set(library.namelist()):
                    with open(os.path.join(bin_dir, os.path.basename(name)), "wb") as out:
                        out.write(library.read(name))
                    wanted.remove(name)
if wanted:
    sys.exit(f"no {', '.join(sorted(wanted))} in {jar}")
PY
fi

# The JVM arguments the Gradle build set; the bundle id keeps the macOS menu and notifications under one identity.
jvm_args=(--enable-native-access=ALL-UNNAMED
  -Dapple.awt.application.appearance=system
  "-Dapple.awt.application.name=$name"
  "-Dcom.apple.mrj.application.apple.menu.about.name=$name"
  "-Dcom.apple.bundle.identifier=$bundle_id")
java_opts=()
# jpackage splits each value on spaces unless it is quoted inside, and the app name has one.
for a in "${jvm_args[@]}"; do java_opts+=(--java-options "'$a'"); done

case $id in
  linux-*) icon=$res/icon.png ;;
  macos-*) icon=$res/icon.icns ;;
  windows-*) icon=$res/icon.ico ;;
esac
common=(--input "$work/in" --main-jar app.jar --runtime-image "$work/runtime" --name "$name" --app-version "$version"
  --vendor "Meshtastic LLC" --copyright "Meshtastic LLC" --description "Meshtastic Desktop" --icon "$icon"
  "${java_opts[@]}" --dest "$work/dist")

# Pinned by version and SHA-256; bump a version together with both of its hashes.
build_appimage() {
  local tool_sha runtime_sha tools=$work/appimage-tools uname_arch app_dir appdir slug=meshtastic-desktop
  uname_arch=$(uname -m)
  case $uname_arch in
    x86_64) tool_sha=ed4ce84f0d9caff66f50bcca6ff6f35aae54ce8135408b3fa33abfc3cb384eb0
      runtime_sha=2fca8b443c92510f1483a883f60061ad09b46b978b2631c807cd873a47ec260d ;;
    aarch64) tool_sha=f0837e7448a0c1e4e650a93bb3e85802546e60654ef287576f46c71c126a9158
      runtime_sha=00cbdfcf917cc6c0ff6d3347d59e0ca1f7f45a6df1a428a0d6d8a78664d87444 ;;
    *) echo "no AppImage for $uname_arch" >&2; return 1 ;;
  esac
  mkdir -p "$tools"
  curl -fsSL --retry 5 --retry-delay 10 --connect-timeout 10 --max-time 300 -o "$tools/appimagetool" \
    "https://github.com/AppImage/appimagetool/releases/download/1.9.1/appimagetool-$uname_arch.AppImage"
  curl -fsSL --retry 5 --retry-delay 10 --connect-timeout 10 --max-time 300 -o "$tools/runtime" \
    "https://github.com/AppImage/type2-runtime/releases/download/20251108/runtime-$uname_arch"
  printf '%s  %s\n' "$tool_sha" "$tools/appimagetool" "$runtime_sha" "$tools/runtime" | sha256sum -c --quiet -
  chmod +x "$tools/appimagetool"

  "$jdk/bin/jpackage" --type app-image "${common[@]}"
  app_dir="$work/dist/$name"
  appdir=$work/$slug.AppDir
  cp -a "$app_dir" "$appdir"
  cat >"$appdir/AppRun" <<EOF
#!/bin/sh
HERE="\$(dirname "\$(readlink -f "\$0")")"
exec "\$HERE/bin/$name" "\$@"
EOF
  chmod +x "$appdir/AppRun"
  cp "$res/icon.png" "$appdir/$slug.png"
  cat >"$appdir/$slug.desktop" <<EOF
[Desktop Entry]
Type=Application
Name=$name
Exec=AppRun
Icon=$slug
Comment=Meshtastic Desktop Application
Categories=Network;
Terminal=false
EOF
  # `latest` skips prereleases, so internal builds also update to the newest production release. appimagetool writes the
  # .zsync into its working directory, so it packs from inside the output directory.
  local repo=${GITHUB_REPOSITORY:-meshtastic/Meshtastic-Android} output="Meshtastic_Desktop-$label-$uname_arch.AppImage"
  mkdir -p "$work/appimage-out"
  (cd "$work/appimage-out" && ARCH=$uname_arch APPIMAGE_EXTRACT_AND_RUN=1 "$tools/appimagetool" --no-appstream \
    --runtime-file "$tools/runtime" \
    -u "gh-releases-zsync|${repo%%/*}|${repo#*/}|latest|Meshtastic_Desktop-*-$uname_arch.AppImage.zsync" \
    "$appdir" "$output" >&2)
  [ -f "$work/appimage-out/$output.zsync" ] || { echo "appimagetool wrote no .zsync" >&2; return 1; }
  cp "$work/appimage-out/$output" "$work/appimage-out/$output.zsync" "$out/"
  echo "packaged $out/$output"
}

# The Bluetooth and local-network strings, the URL scheme and the minimum macOS are Info.plist keys jpackage cannot
# add, so build the bundle, add them, sign it, and wrap that in the dmg.
build_dmg() {
  local plist="$work/dist/$name.app/Contents/Info.plist" pb=/usr/libexec/PlistBuddy sign=false app="$work/dist/$name.app"
  [ "${SIGN_MACOS:-}" = true ] && sign=true
  "$jdk/bin/jpackage" --type app-image "${common[@]}" --mac-package-name "$name" --mac-package-identifier "$bundle_id" \
    --mac-app-category public.app-category.utilities
  "$pb" -c "Add :NSBluetoothAlwaysUsageDescription string Meshtastic uses Bluetooth to communicate with your Meshtastic radio device." "$plist"
  "$pb" -c "Add :NSLocalNetworkUsageDescription string Meshtastic uses your local network to discover Meshtastic devices connected via WiFi." "$plist"
  "$pb" -c "Add :NSUserNotificationAlertStyle string alert" "$plist"
  "$pb" -c "Add :CFBundleURLTypes array" -c "Add :CFBundleURLTypes:0 dict" \
    -c "Add :CFBundleURLTypes:0:CFBundleURLName string Meshtastic deep link" \
    -c "Add :CFBundleURLTypes:0:CFBundleURLSchemes array" -c "Add :CFBundleURLTypes:0:CFBundleURLSchemes:0 string meshtastic" "$plist"
  "$pb" -c "Set :LSMinimumSystemVersion 12.0" "$plist" 2>/dev/null || "$pb" -c "Add :LSMinimumSystemVersion string 12.0" "$plist"
  if [ "$sign" = true ]; then
    : "${APPLE_SIGNING_IDENTITY:?SIGN_MACOS needs APPLE_SIGNING_IDENTITY}"
    codesign --force --deep --timestamp --options runtime --entitlements "$root/desktopApp/entitlements.plist" \
      --sign "$APPLE_SIGNING_IDENTITY" "$app"
  else
    codesign --force --deep --sign - "$app"
  fi
  "$jdk/bin/jpackage" --type dmg --app-image "$app" --name "$name" --app-version "$version" \
    --mac-package-name "$name" --mac-package-identifier "$bundle_id" --dest "$work/dmg"
  local dmg
  dmg=$(find "$work/dmg" -maxdepth 1 -name '*.dmg')
  if [ "$sign" = true ]; then
    codesign --force --timestamp --sign "$APPLE_SIGNING_IDENTITY" "$dmg"
    xcrun notarytool submit "$dmg" --apple-id "${APPLE_ID:?}" --password "${APPLE_APP_SPECIFIC_PASSWORD:?}" \
      --team-id "${APPLE_TEAM_ID:?}" --wait
    xcrun stapler staple "$dmg"
  fi
  cp "$dmg" "$out/"
  echo "packaged $out/$(basename "$dmg")"
}

# jpackage sees no library packed in the jar and writes no Recommends, so finish its control file here.
finish_deb() {
  local deb=$1 dir=$work/deb control dep needed=(libfontconfig1 libgcc-s1 libgl1 'libstdc++6')
  rm -rf "$dir"
  dpkg-deb -R "$deb" "$dir"
  control=$dir/DEBIAN/control
  # What Skiko and Filament link from inside the jar; only the arm64 Skiko links EGL.
  if grep -q '^Architecture: arm64$' "$control"; then needed+=(libegl1); fi
  for dep in "${needed[@]}"; do
    grep -qxF "$dep" <(sed -n 's/^Depends: //p' "$control" | tr ',|' '\n' | awk '{print $1}') ||
      sed -i "/^Depends:/ s/\$/, $dep/" "$control"
  done
  # Emoji come from the system fonts, and Raspberry Pi OS ships no color emoji font. Notifications load libnotify at
  # run time, and the app runs without it.
  grep -q '^Recommends:' "$control" || sed -i '/^Depends:/a Recommends: fonts-noto-color-emoji, libnotify4' "$control"
  # jpackage's postinst and prerm run xdg-desktop-menu, which fails when these are missing, as on a server.
  install -d -m 755 "$dir/usr/share/applications" "$dir/usr/share/desktop-directories"
  dpkg-deb -b --root-owner-group "$dir" "$deb"
}

case $id in
  linux-*)
    "$jdk/bin/jpackage" --type deb "${common[@]}" --linux-package-name meshtastic-desktop --linux-shortcut \
      --linux-menu-group Network --linux-app-category Network --linux-deb-maintainer developers@meshtastic.org
    "$jdk/bin/jpackage" --type rpm "${common[@]}" --linux-package-name meshtastic-desktop --linux-shortcut \
      --linux-menu-group Network --linux-app-category Network --linux-rpm-license-type GPL-3.0-or-later
    for deb in "$work"/dist/*.deb; do finish_deb "$deb"; done
    cp "$work"/dist/*.deb "$work"/dist/*.rpm "$out/"
    build_appimage
    ;;
  macos-*) build_dmg ;;
  windows-*)
    # The resource directory replaces jpackage's os-condition.wxf with one that also registers the app ID toasts need,
    # and names this icon for them.
    cp "$res/icon.png" "$work/in/toast-icon.png"
    # The upgrade UUID makes an MSI replace the previous install instead of sitting beside it: never change it.
    for t in msi exe; do
      "$jdk/bin/jpackage" --type "$t" "${common[@]}" --win-menu --win-menu-group Meshtastic --win-shortcut --win-dir-chooser \
        --win-upgrade-uuid 4974EA87-98AA-470E-B590-0BD5CF9FAE8E \
        --resource-dir "$root/desktopApp/packaging/windows"
    done
    cp "$work"/dist/*.msi "$work"/dist/*.exe "$out/"
    ;;
esac
ls -l "$out"
