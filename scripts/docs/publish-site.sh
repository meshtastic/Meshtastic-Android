#!/usr/bin/env bash
# Assemble the Jekyll source tree for one Pages channel: docs/ copied into build/_site (the publishDocsSite Gradle task).
#
#   scripts/docs/publish-site.sh main            -> build/_site/main
#   scripts/docs/publish-site.sh root            -> build/_site
#   scripts/docs/publish-site.sh release <X.Y.Z[-open.N|-closed.N]>  -> build/_site/v<version>
set -euo pipefail

root=$(cd "$(dirname "$0")/../.." && pwd)
channel=${1:-}
case $channel in
  main) dest=$root/build/_site/main ;;
  root) dest=$root/build/_site ;;
  release)
    [ -n "${2:-}" ] || { echo "release needs a version" >&2; exit 2; }
    dest=$root/build/_site/v$2
    ;;
  *) sed -n '2,7p' "$0" | sed 's/^# \{0,1\}//' >&2; exit 2 ;;
esac

mkdir -p "$dest"
for entry in "$root"/docs/* "$root"/docs/.[!.]*; do
  [ -e "$entry" ] || continue
  case $(basename "$entry") in _site|.jekyll-cache) continue ;; esac
  cp -R "$entry" "$dest/"
done
echo "Published docs site to $dest (channel=$channel)"
