---
title: Testing
parent: Developer Guide
nav_order: 7
last_updated: 2026-11-26
description: Testing strategy for the Meshtastic KMP project — test categories, commands, what is not on the Toolchain yet, and CI integration.
aliases:
  - tests
  - unit-tests
  - screenshot-tests
---

# Testing

Testing strategy and practices for the Meshtastic KMP project.

## Test categories

### KMP unit tests (`test`)

Shared tests written once and run on the JVM and as Android host tests. `test` also compiles for iOS, but iOS test execution is disabled, so no iOS test runs. Modules that target `wasmJs` also run it in headless Chrome:

```shell
./kotlin test -p jvm
./kotlin test -p android
# the web target
./kotlin test -p wasmJs
```

- Business logic tests
- Data model validation
- Search/ranking algorithm tests
- Route serialization tests

### Android host tests

Android-specific tests that run on the JVM, in `test@android` or in the Android apps' `test` directories (`apps/android-foss/test`, `apps/android-google/test`):

```shell
./kotlin test -p android
./kotlin test -m android-foss -p android
```

- ViewModel tests
- Repository tests with Room fakes
- Android-specific integration tests

The Toolchain gives these no AGP-merged resources and no libraries' `R` classes, so a test that needs Android resources fails; see `APPS-PLAN.md`.

### Compose UI tests

Compose Multiplatform UI test framework:

```kotlin
@Test
fun myScreenTest() = runComposeUiTest {
    setContent { MyScreen() }
    onNodeWithText("Expected").assertIsDisplayed()
}
```

Located in `test` or `test@jvm`.

### Screenshot tests, store screenshots and baseline profiles

Compose Preview Screenshot Testing, the instrumented store-screenshot capture and Macrobenchmark baseline-profile generation depend on AGP plugins the Toolchain CLI does not run, so none of them is wired today. `docs/assets/screenshots/` holds the recorded references and the doc-image copies, and `androidApp/src/main/generated/baselineProfiles/` the committed profile; both stay as they are until a Toolchain route exists. `docs/assets/screenshots/README.md` describes the layout.

### SDK session tests

`core:data`'s JVM tests drive the [meshtastic-sdk](https://github.com/meshtastic/meshtastic-sdk) session the app runs on every link. They replay the two-stage PhoneAPI handshake and use a loopback TCP peer to check the session stream, the Room snapshot, the NodeDB refresh and stale-session rejection. `SdkTcpRoomTest` can run its snapshot test against a real radio: set `MESHTASTIC_SDK_TCP_HOST` (and `MESHTASTIC_SDK_TCP_PORT`, 4403 by default) and add `--rerun --no-build-cache` so Gradle does not replay a cached result.

To build against unreleased SDK code, dispatch the SDK's [`snapshot.yml`](https://github.com/meshtastic/meshtastic-sdk/blob/main/.github/workflows/snapshot.yml) on its branch and set `meshtastic-sdk` in `gradle/libs.versions.toml` to the `-SNAPSHOT` version it publishes; Central's snapshot repository must be declared under `repositories:` in `project.yaml`.

## Test organization

```text
feature/my-feature/
├── test/org/meshtastic/feature/myfeature/
│   ├── MyBusinessLogicTest.kt
│   └── MyModelTest.kt
└── test@jvm/org/meshtastic/feature/myfeature/
    └── MyDesktopSpecificTest.kt
```

## Testing guidelines

### DO

- Write tests in `test` when possible (runs on the JVM and as an Android host test)
- Test business logic independently from UI
- Use fakes/stubs instead of mocks where practical
- Test edge cases: empty states, error states, boundary values
- Test deep link routing in `DeepLinkRouterTest`
- Keep tests fast — no network, no disk I/O in unit tests

### DON'T

- Don't test framework behavior (Compose internals, Room queries)
- Don't create tests that depend on other feature modules
- Don't use `Thread.sleep` — use coroutine test dispatchers
- Don't rely on test execution order

## Running tests

```shell
# All tests
./kotlin test -p jvm -p android

# Specific module
./kotlin test -m docs -p jvm

# Code quality
./kotlin check detekt lint

# Full verification
./kotlin do lintFormat
./kotlin check detekt lint
./kotlin build -p jvm -p android -p iosSimulatorArm64
./kotlin test -p jvm -p android
```

## CI integration

Tests run automatically on:
- Pull requests whose changes match the `android` or `desktop` path filter (`pull-request.yml`)
- The merge queue (`merge-queue.yml`)
- Pushes to `main` (`main-check.yml`)

Each of these calls `reusable-check.yml`, whose `test` job runs `./kotlin test` per platform (jvm, android, wasmJs). CI fails on Kotlin compiler warnings, so fix any your change adds.

A pull request whose changes match the `web` path filter also runs `web-check` in `pull-request.yml`. The merge queue never builds the web target; on `main` only `web-snapshot.yml` does, to deploy app-snapshot.meshtastic.org.

Single-runner jobs in `reusable-check.yml` run on the pinned Ubuntu LTS x64 label with JDK 25 and the Toolchain's caches. Two jobs use a matrix: `test` splits by platform, and `build-desktop` runs across macOS, Windows and Linux x64 and arm64, on the labels its own matrix lists. Flatpak verification is its own workflow, not a job here. The pinned Ubuntu LTS arm label and the container-backed `ubuntu-slim` runners carry the lightweight jobs. `.skills/testing-ci/SKILL.md` has the four-tier rule.
