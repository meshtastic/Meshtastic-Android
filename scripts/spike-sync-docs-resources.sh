#!/usr/bin/env bash
# Links docs/en pages and docs/assets/screenshots into feature/docs/composeResources/files/docs, file by file.
# The Toolchain reads compose resources only from `<module>/composeResources` (a plugin cannot add a directory, and a
# directory link is not followed), so the links are committed and a plain ./kotlin build needs no pre-step.
# English pages, screenshots and the Crowdin translations that are under half English (scripts/docs/english_share.py).
# usage: scripts/spike-sync-docs-resources.sh [--check]   (rerun after a page, translation or screenshot changes)
set -euo pipefail
root=$(cd "$(dirname "$0")/.." && pwd)
res="$root/feature/docs/composeResources"
want=$(mktemp)
trap 'rm -f "$want"' EXIT

emit() { # <source dir> <find args...>: prints "<link path under files/docs>|<source file>"
  local base=$1 dest=$2; shift 2
  (cd "$base" && find "$@" -type f -print | sort) | while read -r f; do
    f=${f#./}
    printf '%s|%s\n' "$res/files/docs/$dest${f}" "$base/$f"
  done
}
translations() { # "<link>|<source>" for each translated user page, as scripts/docs/english_share.py decides
  python3 -I - "$root" "$res" <<'PY'
import os, sys
root, res = sys.argv[1], sys.argv[2]
sys.path.insert(0, os.path.join(root, "scripts", "docs"))
from english_share import is_translated
def read(path):
    return open(path, encoding="utf-8").read() if os.path.isfile(path) else None
docs = os.path.join(root, "docs")
for loc in sorted(os.listdir(docs)):
    user = os.path.join(docs, loc, "user")
    if loc == "en" or loc.startswith(("_", ".")) or loc == "assets" or not os.path.isdir(user):
        continue
    for dp, _, fs in os.walk(user):
        for f in sorted(fs):
            if not f.endswith(".md"):
                continue
            path = os.path.join(dp, f)
            rel = os.path.relpath(path, os.path.join(docs, loc))
            if is_translated(read(path), read(os.path.join(docs, "en", rel))):
                print(f"{res}/files/{loc}/docs/{rel}|{path}")
PY
}
{
  emit "$root/docs/en" "" user developer -name '*.md'
  emit "$root/docs/assets/screenshots" "assets/screenshots/" . -name '*.png'
  translations
} >"$want"

rel() { python3 -c 'import os,sys; print(os.path.relpath(sys.argv[1], os.path.dirname(sys.argv[2])))' "$1" "$2"; }

if [ "${1:-}" = "--check" ]; then
  have=$(mktemp); trap 'rm -f "$want" "$have"' EXIT
  [ -d "$res" ] && find "$res" -type l -print | sort >"$have" || : >"$have"
  cut -d'|' -f1 "$want" | sort | diff -q - "$have" >/dev/null || { echo "feature/docs/composeResources is stale: run scripts/spike-sync-docs-resources.sh" >&2; exit 1; }
  while IFS='|' read -r link src; do
    [ "$(readlink "$link")" = "$(rel "$src" "$link")" ] || { echo "stale link: $link" >&2; exit 1; }
  done <"$want"
  exit 0
fi

rm -rf "$res"
while IFS='|' read -r link src; do
  mkdir -p "$(dirname "$link")"
  ln -s "$(rel "$src" "$link")" "$link"
done <"$want"
