#!/usr/bin/env bash
#
# PreToolUse hook (Bash) for Meshtastic-Android. Three jobs:
#
# 1. COMMIT-TIME FORMAT: before a `git commit`, auto-format the STAGED Kotlin
#    files with `./kotlin do lintFormat` and re-stage them, so committed code always
#    passes the blocking `./kotlin check lint` in CI. Directly addresses the
#    recurring "forgot to format -> CI fail" loss.
#      - Re-stages ONLY the files already staged; pre-existing format fixes in
#        other files are left unstaged (visible in `git status`), never silently
#        committed. (If the command itself does `git add -A`, those get picked up
#        by the command, not by this hook.)
#      - Fails open: a toolchain hiccup warns and ALLOWS the commit.
#
# 2. DESTRUCTIVE-OP CONFIRM: surface a confirmation (permissionDecision "ask")
#    before an irreversible git op — force-push or `reset --hard`. Flag-order
#    robust, unlike a settings.json prefix pattern. Asks, never hard-denies.
#
# 3. PRE-PUSH DETEKT GATE: before `git push`, run `./kotlin check detekt lint` and BLOCK
#    on violation. Both are blocking CI jobs but nothing else runs them locally (the
#    commit hook only formats). Closes the recurring "skipped local check ->
#    CI fail" loss for lint. Test baseline (`./kotlin test`) is NOT gated here —
#    too slow to run on every push; that one stays on the developer.
#
# FAILS OPEN throughout: missing jq / parse errors / non-git commands -> exit 0.

input=$(cat)
command -v jq >/dev/null 2>&1 || exit 0

cmd=$(printf '%s' "$input" | jq -r '.tool_input.command // empty' 2>/dev/null)
[ -z "$cmd" ] && exit 0

ask() {  # $1 = reason; prompt the user to confirm
  jq -n --arg r "$1" \
    '{hookSpecificOutput:{hookEventName:"PreToolUse",permissionDecision:"ask",permissionDecisionReason:$r}}'
  exit 0
}

# Toolchain gates apply ONLY to this project. Without this, pushes/commits in
# OTHER repos got blocked by a failing ./kotlin (bit us: had to evade with
# `git -C <path> push`). $1 = repo root; false -> caller should fail open.
is_this_repo() {
  [ -x "$1/kotlin" ] && grep -q "apps/android-foss" "$1/project.yaml" 2>/dev/null
}

# Same lookup as the bootstrap in .skills/project-overview: macOS, Linux, then /opt.
export_android_home() {
  [ -n "$ANDROID_HOME" ] && return
  for dir in "$HOME/Library/Android/sdk" "$HOME/Android/Sdk" "/opt/android-sdk"; do
    if [ -d "$dir" ]; then export ANDROID_HOME="$dir"; return; fi
  done
}

# Same probe as the toolchain-runner agent: the machine-local queue wrapper when
# installed, so hook builds don't race other sessions' builds.
toolchain() {
  local gq="$HOME/.claude/bin/gradle-queue"
  if [ -x "$gq" ]; then "$gq" -- ./kotlin "$@"; else ./kotlin "$@"; fi
}

# --- 2. Destructive-op confirmation (cheap checks first) --------------------
if printf '%s' "$cmd" | grep -q 'git push' \
   && printf '%s' "$cmd" | grep -Eq -- '(--force([^-]|$)|[[:space:]]-f([[:space:]]|$))'; then
  ask "Force-push detected. This can overwrite remote history irreversibly. Confirm you intend to force-push (consider --force-with-lease instead). Flagged by .claude/hooks/pre-bash-guard.sh"
fi
if printf '%s' "$cmd" | grep -Eq 'git[[:space:]]+reset[[:space:]]+--hard'; then
  ask "'git reset --hard' discards uncommitted work irreversibly. Confirm. Flagged by .claude/hooks/pre-bash-guard.sh"
fi

# --- 3. Pre-push lint gate ------------------------------------------------
# Force-push already returned via ask() above; this only runs for a plain push.
if printf '%s' "$cmd" | grep -q 'git push'; then
  cwd=$(printf '%s' "$input" | jq -r '.cwd // empty' 2>/dev/null)
  [ -z "$cwd" ] && cwd="$PWD"
  repo_root=$(git -C "$cwd" rev-parse --show-toplevel 2>/dev/null) || exit 0
  is_this_repo "$repo_root" || exit 0
  export_android_home
  out=$( (cd "$repo_root" && toolchain check detekt lint) 2>&1 )
  rc=$?
  if [ "$rc" -eq 75 ]; then
    printf '%s\n' "lint never started (queue wait timed out) - allowing the push; run ./kotlin check detekt lint before relying on CI." >&2
    exit 0
  fi
  if [ "$rc" -ne 0 ]; then
    {
      printf '%s\n' "detekt or lint failed — blocking the push (it's a blocking CI gate). Last lines:"
      printf '%s\n' "$out" | tail -n 30
    } >&2
    exit 2
  fi
  exit 0
fi

# --- 1. Commit-time lintFormat on staged Kotlin --------------------------
case "$cmd" in
  *"git commit"*) : ;;
  *) exit 0 ;;
esac

cwd=$(printf '%s' "$input" | jq -r '.cwd // empty' 2>/dev/null)
[ -z "$cwd" ] && cwd="$PWD"
repo_root=$(git -C "$cwd" rev-parse --show-toplevel 2>/dev/null) || exit 0
[ -n "$repo_root" ] || exit 0
is_this_repo "$repo_root" || exit 0

# Staged screenshot PNGs: a test run can regenerate docs/assets/screenshots/*.png on
# this machine (host-render diff), and toolchain-runner's predecessor once auto-committed strays.
# Confirm they are intentional UI-change screenshots before they ride along.
shots=$(git -C "$repo_root" diff --cached --name-only -- 'docs/assets/screenshots/*.png' 2>/dev/null)
if [ -n "$shots" ]; then
  ask "Staged screenshot PNGs detected:
$shots
a test run regenerates these on this machine — if they are NOT intentional UI-change screenshots, unstage and restore them (git restore --staged --worktree -- docs/assets/screenshots) before committing. Flagged by .claude/hooks/pre-bash-guard.sh"
fi

# Staged Kotlin files (added/copied/modified/renamed). Nothing staged -> no-op.
staged=$(git -C "$repo_root" diff --cached --name-only --diff-filter=ACMR -- '*.kt' '*.kts' 2>/dev/null)
[ -z "$staged" ] && exit 0

export_android_home
out=$( (cd "$repo_root" && toolchain do lintFormat) 2>&1 )
if [ $? -ne 0 ]; then
  {
    printf '%s\n' "lint-precommit: lintFormat failed — allowing the commit anyway (fail-open)."
    printf '%s\n' "Run the baseline check before pushing. First lines of output:"
    printf '%s\n' "$out" | head -n 20
  } >&2
  exit 0
fi

# Re-stage only the originally-staged Kotlin files (preserve staging intent).
while IFS= read -r f; do
  [ -n "$f" ] && git -C "$repo_root" add -- "$f" 2>/dev/null
done <<< "$staged"

exit 0
