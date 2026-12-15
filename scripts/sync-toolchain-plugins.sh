#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
#
# Vendors plugins from meshtastic/kmp-toolchain into a Kotlin Toolchain project, or checks the vendored copies.
# Run it from the directory that holds project.yaml.
#
#   scripts/sync-toolchain-plugins.sh <tag|commit> <plugin>...
#       Replaces plugins/<plugin> with the copy at that tag or full commit SHA, copies this script to scripts/,
#       and writes plugins/toolchain-plugins.lock. Name every plugin you vendor; to drop one, delete its
#       directory first. Register each plugin in project.yaml yourself.
#   scripts/sync-toolchain-plugins.sh --check
#       Fails when a vendored file differs from the lock, is a symlink, or is not listed in it. Needs no network.
#   scripts/sync-toolchain-plugins.sh --verify
#       --check, and also fails unless the lock itself matches the recorded commit upstream. Needs the network.
set -euo pipefail

repo=meshtastic/kmp-toolchain
lock=plugins/toolchain-plugins.lock
self=scripts/sync-toolchain-plugins.sh
work=

die() {
  echo "sync-toolchain-plugins: $*" >&2
  exit 1
}

cleanup() {
  if [ -n "$work" ]; then rm -rf "$work"; fi
}
trap cleanup EXIT

# Hashes ignore carriage returns, so a CRLF checkout matches the lock.
hash_file() {
  local sum
  if command -v sha256sum >/dev/null; then
    sum=$(tr -d '\r' <"$1" | sha256sum)
  else
    sum=$(tr -d '\r' <"$1" | shasum -a 256)
  fi
  echo "${sum%% *}"
}

lock_lines() {
  tr -d '\r' <"$lock" | grep -E "$1" || true
}

locked_plugins() {
  lock_lines '^plugin ' | cut -d' ' -f2
}

# The files a set of plugins vendors, symlinks included, relative to the current directory.
vendored_files() {
  { for p in "$@"; do [ ! -d "plugins/$p" ] || find "plugins/$p" ! -type d; done; echo "$self"; } | LC_ALL=C sort
}

# The lock for these plugins, read from the current directory.
lock_text() {
  local ref=$1 commit=$2 f
  shift 2
  echo "# Vendored from $repo by $self; check with \`$self --check\`."
  echo "ref $ref"
  echo "commit $commit"
  for p in "$@"; do echo "plugin $p"; done
  vendored_files "$@" | while read -r f; do echo "$(hash_file "$f")  $f"; done
}

check() {
  [ -f "$lock" ] || die "no $lock: vendor plugins first"
  local bad=0 sum file listed actual extra links
  while read -r sum file; do
    if [ ! -f "$file" ]; then
      echo "missing: $file" >&2
      bad=1
    elif [ "$(hash_file "$file")" != "$sum" ]; then
      echo "changed: $file" >&2
      bad=1
    fi
  done < <(lock_lines '^[0-9a-f]{64}  ')
  # shellcheck disable=SC2046 # plugin names have no spaces
  links=$({ for p in $(locked_plugins); do [ ! -d "plugins/$p" ] || find "plugins/$p" -type l; done; [ ! -L "$self" ] || echo "$self"; })
  if [ -n "$links" ]; then
    echo "symlinks: $links" >&2
    bad=1
  fi
  listed=$(lock_lines '^[0-9a-f]{64}  ' | cut -c67- | LC_ALL=C sort)
  # shellcheck disable=SC2046
  actual=$(vendored_files $(locked_plugins))
  extra=$(LC_ALL=C comm -13 <(echo "$listed") <(echo "$actual"))
  if [ -n "$extra" ]; then
    echo "not in the lock: $extra" >&2
    bad=1
  fi
  [ "$bad" -eq 0 ] || die "vendored plugins differ from $lock: re-run the sync, or move local changes upstream"
  echo "ok   vendored plugins match $lock ($(lock_lines '^ref ' | cut -d' ' -f2))"
}

fetch() {
  work=$(mktemp -d)
  curl -fsSL "https://codeload.github.com/$repo/tar.gz/$1" | tar -xz -C "$work" --strip-components=1
}

verify() {
  check
  local ref commit expected p plugins
  ref=$(lock_lines '^ref ' | cut -d' ' -f2)
  commit=$(lock_lines '^commit ' | cut -d' ' -f2)
  plugins=$(locked_plugins)
  [[ $commit =~ ^[0-9a-f]{40}$ ]] || die "$lock records no commit"
  fetch "$commit"
  # shellcheck disable=SC2086 # plugin names have no spaces
  expected=$(cd "$work" && lock_text "$ref" "$commit" $plugins)
  if [ "$expected" != "$(tr -d '\r' <"$lock")" ]; then
    diff <(echo "$expected") <(tr -d '\r' <"$lock") >&2 || true
    die "$lock does not match $repo at $commit (expected < > committed)"
  fi
  # A plugin directory upstream has but the lock leaves out was vendored and dropped from the lock by hand.
  for p in "$work"/plugins/*/; do
    p=$(basename "$p")
    if [ -d "plugins/$p" ] && ! grep -qx "$p" <<<"$(locked_plugins)"; then
      die "plugins/$p matches an upstream plugin but is not in $lock"
    fi
  done
  echo "ok   $lock matches $repo at $commit"
}

sync() {
  local ref=$1 commit
  shift
  [ $# -gt 0 ] || die "name at least one plugin"
  if [[ $ref =~ ^[0-9a-f]{40}$ ]]; then
    commit=$ref
  else
    # An annotated tag lists its commit on the ^{} line; a lightweight tag only has the plain line.
    commit=$(git ls-remote "https://github.com/$repo" "refs/tags/$ref" "refs/tags/$ref^{}" | sort -k2 | tail -1 | cut -f1)
    [ -n "$commit" ] || die "no tag $ref in $repo; pass a tag or a full commit SHA"
  fi
  fetch "$commit"
  [ -f "$work/$self" ] || die "$repo has no $self at $ref"
  # The fetched script installs, so the lock format and the copy step are the new version's, and this file is
  # never rewritten while bash is still reading it.
  local dir=$work
  work=
  exec bash "$dir/$self" --install "$dir" "$ref" "$commit" "$@"
}

install() {
  local dir=$1 ref=$2 commit=$3 p
  shift 3
  work=$dir
  for p in "$@"; do
    [ -f "$work/plugins/$p/plugin.yaml" ] || die "$repo has no plugin $p at $ref"
    [ -z "$(find "$work/plugins/$p" -type l)" ] || die "$repo's plugin $p contains a symlink"
  done
  if [ -f "$lock" ]; then
    for p in $(locked_plugins); do
      if [[ " $* " != *" $p "* ]] && [ -d "plugins/$p" ]; then
        die "plugins/$p is vendored too: name it, or delete plugins/$p to drop it"
      fi
    done
  fi
  mkdir -p plugins scripts
  for p in "$@"; do
    rm -rf "plugins/$p"
    cp -R "$work/plugins/$p" "plugins/$p"
  done
  cp "$work/$self" "$self.tmp"
  chmod +x "$self.tmp"
  mv "$self.tmp" "$self"
  lock_text "$ref" "$commit" "$@" >"$lock"
  echo "vendored $* from $repo at $ref ($commit)"
  for p in "$@"; do
    grep -q "\./plugins/$p\$" project.yaml || echo "  register it: add plugins/$p under modules and ./plugins/$p under plugins in project.yaml"
  done
}

case "${1:-}" in
  "" | -h | --help) sed -n '4,15p' "$0" | sed 's/^# \{0,1\}//'; exit 0 ;;
esac
[ -f project.yaml ] || die "run this from the directory that holds project.yaml"
case "$1" in
  --check) check ;;
  --verify) verify ;;
  --install) shift; install "$@" ;;
  -*) die "unknown option $1" ;;
  *) sync "$@" ;;
esac
