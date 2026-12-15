#!/usr/bin/env bash
# Publish one or more docs channels to the persistent gh-pages branch.
#
# Unlike the artifact-based deploy-pages model (which replaces the whole site
# on every deploy), this overlays ONLY the channels being rebuilt, so
# previously published /vX.Y.Z/ folders survive main-branch snapshot deploys
# and vice versa.
#
# Usage: publish-to-gh-pages.sh <staging-dir> <channel> [<channel>...]
#
#   <staging-dir>  directory containing one subdirectory per channel:
#                    staging/root/   -> site root (latest release docs)
#                    staging/main/   -> /main/ (snapshot of main branch)
#                    staging/api/    -> /api/ (Dokka)
#                    staging/vX.Y.Z/ -> /vX.Y.Z/ (versioned release docs)
#   <channel>      subdirectory names to publish (root|main|api|vX.Y.Z)
#
# Must run from inside the repo checkout (uses a git worktree so the
# credentials persisted by actions/checkout apply to the push).
# Requires: rsync, python3.
#
# Other workflows push gh-pages too (docs-deploy, docs-release and
# post-release-cleanup are not serialized against each other), so a rejected
# push refetches gh-pages and redoes the overlay on top of it, up to
# MAX_ATTEMPTS times. It never rebases: versions.json and the root placeholder
# are derived from the tree, so they are regenerated rather than merged.

set -euo pipefail

STAGING=$(cd "$1" && pwd)
shift
CHANNELS=("$@")
MAX_ATTEMPTS=3
REGENERATE="$(cd "$(dirname "$0")" && pwd)/regenerate-versions.py"

if [ ${#CHANNELS[@]} -eq 0 ]; then
    echo "No channels given" >&2
    exit 1
fi
for channel in "${CHANNELS[@]}"; do
    if [ ! -d "$STAGING/$channel" ]; then
        echo "Missing staging dir for channel '$channel': $STAGING/$channel" >&2
        exit 1
    fi
done

SITE_DIR=$(mktemp -d)
ORPHAN_PREFIX="gh-pages-publish-$$"
cleanup() {
    git worktree remove --force "$SITE_DIR" 2> /dev/null || rm -rf "$SITE_DIR"
    git for-each-ref --format='%(refname:short)' "refs/heads/$ORPHAN_PREFIX-*" | xargs -r git branch -D --quiet
}
trap cleanup EXIT
rmdir "$SITE_DIR"
git worktree add --quiet --no-checkout --detach "$SITE_DIR"

# Resets the worktree to the remote gh-pages tip, or to an empty orphan history
# when the branch does not exist yet.
checkout_gh_pages() {
    local attempt=$1 base status=0
    git ls-remote --exit-code --heads origin gh-pages > /dev/null || status=$?
    if [ "$status" -eq 0 ]; then
        git fetch --quiet origin gh-pages
        base=$(git rev-parse FETCH_HEAD)
        git -C "$SITE_DIR" checkout --quiet --force --detach "$base"
    elif [ "$status" -ne 2 ]; then
        echo "Could not read gh-pages from origin" >&2
        exit 1
    else
        git -C "$SITE_DIR" checkout --quiet --force --orphan "$ORPHAN_PREFIX-$attempt"
        git -C "$SITE_DIR" rm -rf --quiet --cached . > /dev/null 2>&1 || true
    fi
    git -C "$SITE_DIR" clean -ffdxq
}

overlay_channels() {
    local channel src
    for channel in "${CHANNELS[@]}"; do
        src="$STAGING/$channel"
        if [ "$channel" = "root" ]; then
            # Replace root files but preserve the other channels living beside them.
            # --checksum: freshly built files and the just-checked-out worktree can
            # share size + same-second mtime, which defeats rsync's quick check.
            rsync -a --checksum --delete \
                --exclude='.git' \
                --exclude='main/' \
                --exclude='api/' \
                --exclude='v[0-9]*/' \
                --exclude='versions.json' \
                "$src/" "$SITE_DIR/"
        else
            rsync -a --checksum --delete --exclude='.git' "$src/" "$SITE_DIR/$channel/"
        fi
        echo "Staged channel: $channel"
    done

    # Regenerate the version manifest consumed by the site's version switcher, and
    # (re)write the root placeholder when no production release owns the root yet.
    # Shared with post-release-cleanup.yml so the two can never derive it differently.
    python3 "$REGENERATE" "$SITE_DIR"

    # Pages must serve this branch as-is; the site is already built.
    touch "$SITE_DIR/.nojekyll"
}

for attempt in $(seq 1 "$MAX_ATTEMPTS"); do
    checkout_gh_pages "$attempt"
    overlay_channels
    git -C "$SITE_DIR" add -A
    if git -C "$SITE_DIR" diff --cached --quiet; then
        echo "No changes to publish"
        exit 0
    fi
    git -C "$SITE_DIR" \
        -c user.name='github-actions[bot]' \
        -c user.email='41898282+github-actions[bot]@users.noreply.github.com' \
        commit --quiet -m "docs: publish channels: ${CHANNELS[*]}"
    if git -C "$SITE_DIR" push origin HEAD:refs/heads/gh-pages; then
        echo "Published channels: ${CHANNELS[*]}"
        exit 0
    fi
    echo "::warning::gh-pages push rejected (attempt $attempt of $MAX_ATTEMPTS)"
done
echo "::error::gh-pages push still rejected after $MAX_ATTEMPTS attempts" >&2
exit 1
