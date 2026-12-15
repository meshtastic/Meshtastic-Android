# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

**[AGENTS.md](AGENTS.md)** is the source of truth for rules, architecture, and workflow; the `.skills/` modules hold the detail. This file does not duplicate them — it adds Claude-specific workflow notes and the few commands a fresh session needs immediately.

@AGENTS.md

## Claude-Specific Instructions

- **Skills:** Load only the `.skills/` module relevant to the current task — don't read them all. Start with `.skills/project-overview/SKILL.md` (codebase map, bootstrap, troubleshooting). Each module is symlinked into `.claude/skills/` so it can also be selected by name, since that is the only directory Claude Code discovers skills from.
- **Plan Mode:** Use it for changes spanning multiple modules; write plans to `.agent_plans/` (git-ignored).
- **Delegate to keep context lean** (this is a 20+ module KMP repo):
  - **Broad searches** ("where is X used", "find all implementers of Y") → dispatch the `Explore` subagent so file dumps stay out of the main context; you get back the conclusion.
  - **Builds/tests/lint** → dispatch the `toolchain-runner` subagent. A full `./kotlin build`/`test` log is thousands of lines; the subagent returns only pass/fail + failing tests. Don't run heavy `./kotlin` tasks inline.
  - **Symbol navigation** ("where is this defined", "who calls this", "find implementers") → `rg` for the symbol, then read only the matching range. There is no Kotlin LSP server: none available today handles KMP reliably, so the `LSP` tool answering "No LSP server available for file type: .kt" is expected.
- **Big files are guarded, not free:** `.claude/settings.json` denies the Crowdin locale `strings.xml` files and prompts before reading the base `strings.xml`, `firmware_releases.json`, `emoji-data.json`, `flatpak-sources*.json` and any `*.keystore`/`*.jks`. For strings, consult `.skills/compose-ui/strings-index.txt` instead of the raw file.
- **Hooks (`.claude/hooks/`):** `git commit` runs `./kotlin do lintFormat` and re-stages the staged Kotlin; `git push` runs `./kotlin check detekt lint` and blocks on a violation; force-push and `reset --hard` ask first. Editing the base `strings.xml` runs `sort-strings.py`, and a `java.*`/`android.*` import in a common `src/` or `test/` tree or a store-metadata violation blocks the edit. When a subagent finishes with a dirty tree or a commit under 15 minutes old, its HEAD and dirty files are reported back.
- **Claude-only skills and subagents:** `.claude/skills/` also holds `baseline`, `pr`, `proto-bump`, `crashlytics-triage` and `run-meshtastic-android`; `.claude/agents/` holds `toolchain-runner`, `crash-investigator` and `datadog-rum-investigator`.

## Quick Reference

The build is the Kotlin Toolchain: `./kotlin` (no Gradle script, no `./gradlew`). JDK 25 is provisioned by the wrapper. **Bootstrap before any build** (don't wait to be told); full details in `.skills/project-overview/SKILL.md`:
```bash
# often unset in agent workspaces; macOS, Linux and /opt defaults in that order
[ -n "$ANDROID_HOME" ] || for d in "$HOME/Library/Android/sdk" "$HOME/Android/Sdk" /opt/android-sdk; do [ -d "$d" ] && export ANDROID_HOME="$d" && break; done
```
No secrets step is needed: both Android apps build with no secrets file. `secrets.properties` overrides the Datadog tokens in `secrets.defaults.properties` for the google app only. The Maps key lives in the committed generated manifest: for real tiles in a local google build, replace `DEFAULT_API_KEY` in `apps/android-google/src/AndroidManifest.xml` and don't commit it. `local.properties` is not read for secrets.

**Baseline verification: run before every push** (CI has failed on skipped local checks):
```bash
./kotlin do lintFormat
./kotlin check detekt lint
./kotlin build -p jvm -p android
./kotlin test -p jvm -p android
```
`./kotlin check` with no names also runs the tests, so name the checks you want. The web target is a separate pass: for a change to `webApp` or a module that targets `wasmJs`, also run `./kotlin test -p wasmJs` and `./kotlin build -m webApp` (`webApp/README.md`). After adding string resources, run `python3 scripts/sort-strings.py`. Change-type matrix and CI architecture: `.skills/testing-ci/SKILL.md`.

**Single module or app:**
```bash
./kotlin test -m messaging -p jvm       # one module on the JVM
./kotlin test -m android-foss -p android   # fdroid app unit tests
./kotlin build -m android-google           # the Play APK
./kotlin run -m desktopApp                      # the desktop app
```
Modules are named by their directory name (unique across `project.yaml`). A source tree is `src` (common), `src@android`, `src@jvm`, `src@wasmJs` and so on; tests are `test`, `test@jvm`, `test@android`.
