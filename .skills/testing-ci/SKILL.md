---
name: testing-ci
description: Decide what to run locally before pushing Meshtastic-Android, and read the CI pipeline. Use this whenever you finish a change and need the right verification for its change type, when a CI job fails or is skipped, or when you need to know why the merge queue behaved the way it did.
---

# Skill: Testing and CI Verification

## Description
Guidelines and commands for verifying code changes locally and understanding the Meshtastic-Android CI pipeline. Use this to determine which testing matrix is needed based on the change type.

## 1) Baseline local verification order

The build is the Kotlin Toolchain (`./kotlin`); there is no Gradle. Run in this order for routine changes:

```bash
./kotlin do lintFormat                # ktfmt, then ktlint, and the license header
./kotlin check detekt lint            # the lint gate CI runs
./kotlin build -p jvm -p android      # compile every module for jvm and android
./kotlin test -p jvm -p android       # unit tests
```

`./kotlin check` with no names also runs the tests, so name the checks you want. `-m <module>` takes a module's directory name (`data`, `messaging`, `android-foss`, `desktopApp`) and `-p` a platform (`jvm`, `android`, `wasmJs`, `iosSimulatorArm64`). A filter that matches no module fails (KTC-5893) instead of exiting 0.

detekt here has no type resolution (the `detekt` plugin has none), so rules that need a classpath (`UnsafeCallOnNullableType`, `SuspendFunSwallowedCancellation`, `UnsafeCast`) are not run; review for them by hand. A baseline is `detekt-baseline.xml` beside a module's `module.yaml`, written by `./kotlin do updateDetektBaseline -m <module>`; both apps read `androidApp/detekt-baseline.xml`.

Source trees: `src` and `test` are common, `src@<platform>` and `test@<platform>` per platform (`src@android`, `src@jvm`, `src@wasmJs`), `src@nonWeb` and the like for aliases declared in the module's `aliases:`. A common-source break shows on the iOS or wasm compile, so for a change in a common tree also run `./kotlin build -p iosSimulatorArm64` (the iOS test compile catches backtick test names Kotlin/Native rejects).

The web target is a separate pass. For a change to `webApp` or a module that targets `wasmJs`, also run:

```bash
./kotlin test -p wasmJs
./kotlin build -m webApp
```

Never build a production web distribution as a check: its `wasm-opt` step takes 40+ minutes. Building, running and hosting the app: `webApp/README.md`.

> **Why no `./kotlin clean`?** Incremental builds are safe and significantly faster. Only use it when debugging stale output.

### SharedFlow + backgroundScope in `runTest`

When testing long-lived coroutines (e.g., `Flow.collect` loops launched in `backgroundScope`), **use `runTest(UnconfinedTestDispatcher())`** instead of plain `runTest`:

```kotlin
// ❌ BAD — SharedFlow emissions silently never reach collectors
@Test fun `inbound packet is forwarded`() = runTest {
    backgroundScope.launch { sut.start(backgroundScope) }
    sharedFlow.emit(packet)
    // assertion fails — collector never receives the emission
}

// ✅ GOOD — UnconfinedTestDispatcher eagerly dispatches subscriber resumptions
@Test fun `inbound packet is forwarded`() = runTest(UnconfinedTestDispatcher()) {
    backgroundScope.launch { sut.start(backgroundScope) }
    sharedFlow.emit(packet)
    // assertion passes — collector receives emission immediately
}
```

**Why:** `backgroundScope` uses `StandardTestDispatcher` by default, which does **not** eagerly dispatch `SharedFlow` subscriber resumptions. Even `advanceUntilIdle()` won't trigger delivery. `UnconfinedTestDispatcher()` fixes this by dispatching eagerly. This affects any test where a coroutine in `backgroundScope` collects from a `SharedFlow` or `MutableSharedFlow`.

## 2) Change-type verification matrix

- `docs-only` changes: Usually no build required, but run `./kotlin check lint` if practical.
- `UI text/resource` changes: `./kotlin check detekt lint`, `./kotlin build -p android`.
- `common logic` changes (`src` of a `core/` or `feature/` module): `./kotlin check detekt lint`, `./kotlin test -p jvm -p android`, `./kotlin build -p jvm -p android -p iosSimulatorArm64`.
- `navigation/DI wiring` changes: the common-logic set plus `./kotlin test -m android-foss -m android-google -p android`.
- `worker/service/background` changes: Broad tests, targeted WorkManager checks.
- `BLE/networking/core repository`: `./kotlin check detekt lint`, `./kotlin test -p jvm -p android`.
- Any Kotlin change: fix every compiler warning your change adds; no build setting fails on one, so nothing else will catch it.
- `*.module-template.yaml`, `module.yaml`, `project.yaml` or `plugins/` changes: `./kotlin build -p jvm -p android` over the whole project, and `python3 scripts/spike-gen-android-apps.py --check` when the Android apps' shared files move.
- `webApp` or `wasmJs` module changes: also the web commands in section 1.

## 3) Flavor checks

The two flavors are the apps `apps/android-foss` (foss) and `apps/android-google` (Play). Run these for map, provider or flavor-specific behavior:

```bash
./kotlin build -m android-foss -m android-google
./kotlin test -m android-foss -m android-google -p android
```

Android Lint is not wired into the Toolchain CLI.

## 3b) Screenshot testing

`./kotlin test -m screenshot-tests` renders the shared previews on the Compose Desktop test host with bundled fonts, a pinned clock and UTC, and compares them with `screenshot-tests/goldens/` on Linux only (other hosts skip the compare unless `SCREENSHOTS_ANY_OS=1`). Record on Linux with `fonts-noto-cjk` and `fonts-noto-color-emoji` installed (CJK and emoji text falls back to them) and `SCREENSHOTS_RECORD=1 SCREENSHOTS_EXPORT_DOCS=1 ./kotlin test -m screenshot-tests`; the export step refreshes `docs/assets/screenshots/`, which `scripts/check-docs-screenshots.sh` compares byte for byte. The `docs-screenshots` and `store-screenshots` modules are not in `project.yaml`.

## 3c) Fresh-install manual/agent testing: skip onboarding

Debug builds accept an intent extra to skip the intro flow, honored only on a launch through the `AutomationLauncher` alias (`androidApp/src/debug/AndroidManifest.xml`), which requires `DUMP` so only the shell can start it. Release builds have no alias. Pair with `pm grant` (native Android, no app code) to pre-accept runtime permissions:

```bash
adb shell pm grant <pkg> android.permission.BLUETOOTH_SCAN
adb shell pm grant <pkg> android.permission.BLUETOOTH_CONNECT
adb shell pm grant <pkg> android.permission.ACCESS_FINE_LOCATION
adb shell pm grant <pkg> android.permission.ACCESS_COARSE_LOCATION
adb shell pm grant <pkg> android.permission.POST_NOTIFICATIONS   # API 33+
adb shell pm grant <pkg> android.permission.CAMERA
adb shell pm grant <pkg> android.permission.ACCESS_LOCAL_NETWORK # API 37+
adb shell am start -n <pkg>/org.meshtastic.app.AutomationLauncher --ez skip_onboarding true
```

Add `--ez skip_connect_confirm true` and a `/connections?address=` deep link to connect without the new-device trust dialog.

`adb install -r -g <apk>` grants every runtime permission at install instead. Each destination's root carries the test tag `screen:<route>` (`screen:NodesRoute.Nodes`), shown to UI Automator as a resource id, so `android layout --full` or `uiautomator dump` names the screen that is up; plain `android layout` leaves out the non-interactive node that carries it.

Use this whenever driving the app from a fresh install/uninstall (screenshot tests, UI automation, agent-driven exploration) instead of clicking through the intro screens.

## 4) CI Pipeline Architecture

CI lives in `.github/workflows/`; `reusable-check.yml` holds the checks every PR, the merge queue and `main` share, and the workflow files are the source of truth for job names, shards and path filters. Every build step is a `./kotlin` command, run through the kmp-toolchain composite actions (`kotlin-toolchain-setup`, `kotlin-toolchain-test`). Read the files rather than this page for the current job list; the groups are:

Check names read `<workflow job> / <job>`: `Build / Lint`, `Build / Tests (jvm)`, `Build / Tests (android)`, `Build / Desktop (<os>)`, `Build / iOS compile`, `Build / Web build`, `Build / Tests (wasmJs core)`.

- **`lint-check`** (Lint) runs `./kotlin check detekt`, then `./kotlin check lint`, as two steps.
- **`test`** (Tests (jvm)) runs `./kotlin test -p jvm`, screenshot-tests included.
- **`android`** (Tests (android)) stamps the version, builds both Android apps (`android-foss`, `android-google`) once, checks the license list (on a PR only when its `licenses` path filter matches), uploads the APKs, then runs `./kotlin test -p android`.
- **`renovate-aboutlibraries`** regenerates the license lists (`scripts/aboutlibraries.sh`) on a Renovate branch that changes dependencies and pushes them, so a bump never fails the license check. After any other dependency change, run the script yourself and commit the result.
- **`web-check`** (Web build, `run_web_build`) builds and smoke-tests the web app, then runs every wasmJs test outside the core modules, reusing that compile; **`web-tests`** (Tests (wasmJs core), `run_web_tests`) runs the core modules' (`WASM_CORE_MODULES`) on its own runner. Each fails on any `ERROR` line outside a test name. A PR runs both when its `web` path filter matches, `main` runs both, and the merge queue runs only `web-tests`. They restore `web-snapshot.yml`'s cache and save none.
- **`ios-compile`** runs every module's `compileIosSimulatorArm64Debug` and `compileIosSimulatorArm64TestDebug` task (`./kotlin task`, listed from `./kotlin show tasks`); a bare `./kotlin build -p iosSimulatorArm64` also links a test executable per module, which ran past the timeout on CI.
- **`build-desktop`** packages `desktopApp`, on `main` and on a PR whose `desktop` path filter matches, never in the merge queue.
- **`protobufs-bump`**, `verify-flatpak`, `web-snapshot` and the release workflows keep their own files.
- **`toolchain-update`** (reusable, from kmp-toolchain) opens a PR when `./kotlin update` moves the wrapper.

The merge queue squash-merges groups of up to three entries; its required checks are `Check Workflow Status` and `license/cla`. `main-check.yml` runs every job on main pushes: the queue already verified the commit, but main is the only ref that saves the Toolchain caches, and each job saves its own (`key-suffix`).

Path filtering: `check-changes` in `pull-request.yml` must include module dirs plus build/workflow entrypoints (`project.yaml`, `*.module-template.yaml`, `plugins/**`, `kotlin`, `.github/workflows/**`). A new top-level module directory needs its `<root>/**` line in the `android` filter, or a PR touching only it skips the Android checks. A new input to `scripts/aboutlibraries.sh` needs its line in the `licenses` filter.

### Runner Strategy (Four Tiers)
The tiers are named here and the workflows carry the label versions.

- **`ubuntu-slim`** is the cheapest tier, for API and script jobs off the required-check path: the labeler, the PR-close run canceller, changelog, the docs link check, the Play listing upload, release cleanup, and the release and promotion jobs that are only API and script work (tag resolution, the version bump, the flatpak-sources and store-screenshot release assets, the GitHub release update, and the Homebrew and Flathub bumps). Container-backed and starts in seconds, but **single-CPU, unprivileged, x64-only, with a hard 15-minute job cap**, so it fits `gh`/`jq`/`git`/stdlib-`python3`/`github-script` work and nothing needing `sudo`, `apt-get`, Docker, a mounted filesystem, or a long full-history clone. It is a separate, smaller pool, so the required `Check Workflow Status` gates stay off it: a gate queued there holds up a finished build.
- **The pinned Ubuntu LTS arm label** runs the lightweight jobs that break any of those `ubuntu-slim` constraints or sit on the required-check path: PR and merge-queue change detection, `check-metadata`, the status gates, the docs quality gate, the snapshot publish, the Play upload, promotion and rollout, the GitHub release, and the `web-stable.yml` deploy, which needs Node for the Vercel CLI. Shorter queue times than x64.
- **The pinned Ubuntu LTS x64 label** runs the build-heavy jobs. Every single-runner job in `reusable-check.yml` pins it, as do release builds, and the `web-snapshot.yml` build. The `build-desktop` matrix job spans several runners instead, as does `verify-flatpak` in its own workflow. Pin for reproducibility.
- **Desktop runners:** a multi-OS matrix (macOS, Windows, and Ubuntu x64 and arm64) for the `build-desktop` job, `verify-flatpak`, and release packaging. Each matrix lists its own labels, which can trail the pinned LTS labels above. `msstore-publish.yml` and `winget-publish.yml` run on `ubuntu-latest`.

`.github/instructions/ci-workflows.instructions.md` restates the picking rule for anyone editing a workflow file.
