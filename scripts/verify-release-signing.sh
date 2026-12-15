#!/usr/bin/env bash
# Fails unless a signed release APK or AAB verifies and carries no AGP dependency info: an APK needs v2 and v3
# signatures and no 0x504b4453 block in its signing block, an AAB needs a valid jar signature and no dependencies.pb.
# IzzyOnDroid's scanner and F-Droid's binary verification reject the dependency-info block.
#
# usage: scripts/verify-release-signing.sh <signed.apk|signed.aab>
# env:   ANDROID_HOME (build-tools for apksigner)
set -euo pipefail

file=${1:?signed apk or aab}

case $file in
  *.apk)
    tools="$ANDROID_HOME/build-tools/$(find "$ANDROID_HOME/build-tools" -mindepth 1 -maxdepth 1 -printf '%f\n' | sort -V | tail -1)"
    python3 - "$file" <<'PY'
import struct, sys
d = open(sys.argv[1], 'rb').read()
eocd = d.rfind(b'PK\x05\x06')
cd = struct.unpack('<I', d[eocd + 16:eocd + 20])[0]
if d[cd - 16:cd] != b'APK Sig Block 42':
    sys.exit(f'::error::{sys.argv[1]} has no APK signing block')
size = struct.unpack('<Q', d[cd - 24:cd - 16])[0]
pos = cd - size - 8 + 8
ids = []
while pos < cd - 24:
    n = struct.unpack('<Q', d[pos:pos + 8])[0]
    ids.append(struct.unpack('<I', d[pos + 8:pos + 12])[0])
    pos += 8 + n
if 0x504b4453 in ids:
    sys.exit(f'::error::{sys.argv[1]} carries the dependency-info signing block 0x504b4453')
print('signing block ids:', ', '.join(hex(i) for i in ids))
PY
    report=$("$tools/apksigner" verify -v --print-certs "$file")
    for scheme in v2 v3; do
      grep -q "Verified using $scheme scheme.*: true" <<<"$report" || {
        echo "::error::$file is not signed with the $scheme scheme" >&2
        exit 1
      }
    done
    ;;
  *.aab)
    entries=$(unzip -Z1 "$file") || { echo "::error::$file is not a readable bundle" >&2; exit 1; }
    if grep -q '^BUNDLE-METADATA/com.android.tools.build.libraries/' <<<"$entries"; then
      echo "::error::$file carries BUNDLE-METADATA/com.android.tools.build.libraries" >&2
      exit 1
    fi
    verified=$(jarsigner -verify "$file" || true)
    grep -q 'jar verified' <<<"$verified" || {
      echo "::error::$file does not verify as a signed jar" >&2
      exit 1
    }
    ;;
  *)
    echo "::error::$file is neither an apk nor an aab" >&2
    exit 1
    ;;
esac
