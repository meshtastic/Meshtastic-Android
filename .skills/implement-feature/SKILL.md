---
name: implement-feature
description: The end-to-end workflow for adding a feature to Meshtastic-Android, in the order that keeps KMP source sets and the architecture intact. Use this whenever you start implementing a new feature or a sizeable behavior change, before writing any code.
---

# Skill: Implement a Feature

## Description
A step-by-step workflow for implementing a new feature in the Meshtastic-Android codebase, ensuring KMP compatibility and proper architecture.

## Workflow

### 1. Update Dependencies & Aliases
- Check `gradle/libs.versions.toml` before adding libraries.
- Use `jetbrains-*` aliases for lifecycle/navigation/adaptive dependencies in `src`.
- Use `compose-multiplatform-*` aliases for CMP dependencies.

### 2. Define the State & ViewModels
- Follow MVI/UDF patterns.
- Extend shared ViewModel logic in `feature/<name>/src/org/meshtastic/feature/<name>/<Name>ViewModel.kt`.
- Use `stateInWhileSubscribed` (from `core:ui`) for sharing state flows.
- Keep the ViewModel free of Android framework dependencies.

### 3. Build the UI
- Use Jetpack Compose Multiplatform (CMP).
- Define strings in `core:resources` (see the `compose-ui` skill).
- Support adaptive layouts (Large/XL breakpoints).

### 4. Wire Navigation & DI
- Define typed route objects in `core:navigation`.
- Export the navigation graph as an extension function on `EntryProviderScope<NavKey>` in `src` (e.g., `fun EntryProviderScope<NavKey>.myFeatureGraph()`).
- Add the required DI bindings via Metro annotations (`@Inject`, `@SingleIn(AppScope::class) @ContributesBinding(AppScope::class)`, `@ViewModelKey @ContributesIntoMap(AppScope::class, binding<ViewModel>())`) in `src`.
- **CRITICAL:** Ensure the module is a dependency of `:appShell` (and of `:webApp` for a module with a web target) so each host's `@DependencyGraph` aggregates its contributions, and has its graph called from `sharedNavGraph` in `appShell`'s `MeshtasticMainScreen.kt`.

### 5. Validate Platform Separation
- If you need a platform-specific API (like camera or specific mapping SDK), define an interface in `src`, implement it in the host shell, and inject it via `CompositionLocal` or a contributed Metro binding.

### 6. Verify Locally
- Run the baseline checks (see `testing-ci` skill):
  ```bash
  ./kotlin do lintFormat
  ./kotlin check detekt lint
  ./kotlin build -p jvm -p android
  ./kotlin test -p jvm -p android
  ```
- Add `./kotlin build -p iosSimulatorArm64` when the feature touches a KMP module (most features do) so cross-target compile failures surface before merge.
- If the feature adds a new reflection-heavy dependency, add its keep rules to `config/proguard/shared-rules.pro` (both R8 and desktop ProGuard apply it), or to `androidApp/proguard-rules.pro` / `desktopApp/proguard-rules.pro` when only one platform needs them, then verify release builds:
  ```bash
  scripts/stamp-build.sh 2.8.6 29323487 release && MESHTASTIC_BUILD_LABEL=2.8.6 MESHTASTIC_BUILD_CODE=29323487 MESHTASTIC_BUILD_CHANNEL=release ./kotlin build -p android -v release -m android-foss
  ./kotlin package -m desktopApp -f executable-jar
  ```
