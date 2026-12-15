#!/usr/bin/env bash
# Every docs screenshot named in screenshot-tests/docs-screenshot-aliases.properties is a copy of a recorded golden.
# ExportDocsScreenshotsTest makes the copy, and nothing else keeps it current, so a re-recorded golden leaves the docs
# showing the old UI. This fails when a copy and its golden differ, when an alias names a golden that does not exist,
# and when two aliases name the same golden.
#
# Usage: check-docs-screenshots.sh [repo-root]
set -u

# Empty for the repository root, so annotations carry repository-relative paths.
P="${1:-}"
P="${P:+${P%/}/}"
ALIASES="${P}screenshot-tests/docs-screenshot-aliases.properties"
DOCS="${P}docs/assets/screenshots"
GOLDENS="${P}screenshot-tests/goldens"
FIX="SCREENSHOTS_EXPORT_DOCS=1 ./kotlin test -m screenshot-tests --include-classes='*ExportDocsScreenshotsTest'"

[ -f "$ALIASES" ] || { echo "::error::$ALIASES not found"; exit 2; }

status=0
checked=0
declare -A seen

while IFS='=' read -r doc ref || [ -n "$doc$ref" ]; do
  doc="${doc//[[:space:]]/}"
  ref="${ref//[[:space:]]/}"
  case "$doc" in ''|\#*) continue ;; esac
  checked=$((checked + 1))

  if [ -n "${seen[$ref]:-}" ]; then
    echo "::error file=$ALIASES::$doc and ${seen[$ref]} both name $ref. Only one alias per golden is copied."
    status=1
    continue
  fi
  seen[$ref]=$doc

  if [ ! -f "$GOLDENS/$ref" ]; then
    echo "::error file=$ALIASES::$doc names $ref, which is not under $GOLDENS."
    status=1
  elif [ ! -f "$DOCS/$doc" ]; then
    echo "::error file=$ALIASES::$DOCS/$doc is missing. Run: $FIX"
    status=1
  elif ! cmp -s "$GOLDENS/$ref" "$DOCS/$doc"; then
    echo "::error file=$DOCS/$doc::differs from its golden $ref. Run: $FIX"
    status=1
  fi
done < "$ALIASES"

if [ "$status" -ne 0 ]; then
  echo "FAILED: docs screenshots are out of step with their goldens."
  exit 1
fi
echo "PASSED: $checked docs screenshots match their goldens."
