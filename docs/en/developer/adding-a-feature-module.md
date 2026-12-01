---
title: Adding a Feature Module
parent: Developer Guide
nav_order: 3
last_updated: 2026-11-20
description: Step-by-step guide for creating a new KMP feature module — module directory, build script, DI, routes, navigation entries, and the checklist.
aliases:
  - new-module
  - feature-module
  - module-guide
---

# Adding a Feature Module

Step-by-step guide for creating a new KMP feature module in the Meshtastic project.

## Create the Module Directory

```shell
mkdir -p feature/my-feature/src/{commonMain,commonTest,androidMain,jvmMain,iosMain}/kotlin/org/meshtastic/feature/myfeature
```

## Create `build.gradle.kts`

```kotlin
plugins {
    alias(libs.plugins.meshtastic.kmp.feature)
}

kotlin {
    @Suppress("UnstableApiUsage")
    android {
        namespace = "org.meshtastic.feature.myfeature"
        withHostTest { isIncludeAndroidResources = true }
    }

    sourceSets {
        commonMain.dependencies {
            implementation(projects.core.common)
            implementation(projects.core.navigation)
            implementation(projects.core.resources)
            implementation(projects.core.ui)
            implementation(projects.core.di)
        }

        commonTest.dependencies {
            implementation(libs.compose.multiplatform.ui.test)
        }

        jvmTest.dependencies {
            implementation(compose.desktop.currentOs)
        }
    }
}
```

`meshtastic.kmp.feature` declares the `jvm()` target, and `iosSimulatorArm64()` on hosts that can run
Kotlin/Native. It adds the Compose,
Navigation 3, Lifecycle and `metrox-viewmodel-compose` dependencies, applies `meshtastic.metro`, and puts `core:testing` on `commonTest`. It also derives
the Android namespace from the module path when none is set, which for a hyphenated path such as
`:feature:my-feature` isn't a valid package name, so set `namespace` yourself.

## Register in `settings.gradle.kts`

Add your module to the main `include()` block:

```kotlin
include(
    // ...existing modules...
    ":feature:my-feature",
)
```

## Contribute bindings

There is no DI module class to write. Annotate each class where it lives and Metro's `AppScope` aggregation picks it up:

```kotlin
@ViewModelKey
@ContributesIntoMap(AppScope::class, binding<ViewModel>())
class MyFeatureViewModel(private val nodeRepository: NodeRepository) : ViewModel()

@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class MyFeatureRepositoryImpl(...) : MyFeatureRepository
```

A composable that needs a dependency without a ViewModel reads it through an accessor interface in the same module and source set (`graphAccessor<FeatureMyFeatureCommonAccessors>().nodeRepository`), declared with `@ContributesTo(AppScope::class)`.

## Make the graphs see the module

Each host's `@DependencyGraph` (`AndroidAppGraph`, `DesktopAppGraph`, `WebAppGraph`) aggregates contributions from its classpath, so the module only has to be a dependency of the host:
- `androidApp/build.gradle.kts` and `desktopApp/build.gradle.kts` (through `:appShell`, which every feature module belongs to)
- `webApp/build.gradle.kts`, only for a module that applies `meshtastic.kmp.web`: add it to `wasmJsMain.dependencies`, and add its directory to the `web` filter in `.github/workflows/pull-request.yml`, which `scripts/check-changes-filter.py` enforces

## Add Navigation Routes

In `core/navigation/src/commonMain/kotlin/org/meshtastic/core/navigation/Routes.kt`:

```kotlin
@Serializable
sealed interface MyFeatureRoute : Route {
    @Serializable data object MyFeatureGraph : MyFeatureRoute, Graph
    @Serializable data object MyFeatureHome : MyFeatureRoute
}
```

A new sealed route interface also has to be registered in `MeshtasticNavSavedStateConfig`
(`core/navigation/.../NavigationConfig.kt`) with `subclassesOfSealed<MyFeatureRoute>()`, or saving the
back stack fails to serialize its routes. Add an instance of each new route to `allRouteInstances` in
`NavigationConfigTest`, which round-trips every route through saved state.

## Create Navigation Entries

`src/commonMain/kotlin/org/meshtastic/feature/myfeature/navigation/MyFeatureNavigation.kt`:

```kotlin
package org.meshtastic.feature.myfeature.navigation

import androidx.navigation3.runtime.EntryProviderScope
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import org.meshtastic.core.navigation.MyFeatureRoute

fun EntryProviderScope<NavKey>.myFeatureGraph(backStack: NavBackStack<NavKey>) {
    entry<MyFeatureRoute.MyFeatureGraph> {
        MyFeatureScreen(onNavigateUp = { backStack.removeLastOrNull() })
    }
    entry<MyFeatureRoute.MyFeatureHome> {
        MyFeatureScreen(onNavigateUp = { backStack.removeLastOrNull() })
    }
}
```

Both the graph sentinel (`MyFeatureRoute.MyFeatureGraph`) and the primary screen (`MyFeatureRoute.MyFeatureHome`)
navigate to the same composable, so the feature is reachable via either a top-level push or a deep-link graph
push — the same pattern `feature:wifi-provision` and `feature:firmware` use.

Then wire it up: add the module to `appShell/build.gradle.kts` and call `myFeatureGraph(backStack)` from
`sharedNavGraph` in `appShell`'s `MeshtasticMainScreen.kt`, alongside the other features' entries functions, so
the Android, desktop and web hosts all show it. A module with no web target is called from `appShell`'s
`nonWebMain` behind an `expect`, as `mapGraph` is. See [Navigation Entry Registration](navigation-and-deep-links#navigation-entry-registration).

## Source Set Guidelines

| Source Set | Contains |
|-----------|----------|
| `commonMain` | Models, ViewModels, shared UI, DI module, navigation |
| `androidMain` | Android-specific implementations (e.g. platform APIs) |
| `jvmMain` | Desktop-specific implementations |
| `iosMain` | iOS-specific implementations |
| `commonTest` | Shared unit tests |

## Testing Expectations

Every feature module should have:
- Unit tests in `commonTest` for business logic
- UI tests using `compose-multiplatform-ui-test` where appropriate
- No test dependency on other feature modules

## Checklist

- [ ] Module directory created
- [ ] `build.gradle.kts` with correct plugins and dependencies
- [ ] Added to `settings.gradle.kts`
- [ ] Added to `ALL_MODULES_FULL` in `build-logic/convention/src/main/kotlin/RootConventionPlugin.kt`; `python3 scripts/check-module-list.py` fails when a non-exempt module is missing from it, when an entry is absent from the `settings.gradle.kts` includes, or when an exempt module is re-added, and a non-exempt module missing from it is absent from Dokka and Kover aggregation and `kmpSmokeCompile`
- [ ] Added to a test shard in `.github/workflows/reusable-check.yml` (`shard-feature` for a feature module): its `:feature:my-feature:allTests` task in `tasks` and its `koverXmlReport` in `kover`; `python3 scripts/check-test-shards.py` fails for a module with no test task in any shard, unless the module is listed in the script's `COVERED_ELSEWHERE` or `NO_TESTS_YET` sets
- [ ] If the module is user-facing, a page under `docs/en/user/` and a `MODULE_TO_DOCS` entry for it in `scripts/check-doc-coverage.js`; the check fails when a listed module's page is missing, and a module with no entry needs no page
- [ ] Classes annotated with `@SingleIn(AppScope::class) @ContributesBinding(AppScope::class)` or `@Inject`, and ViewModels with `@ViewModelKey @ContributesIntoMap(AppScope::class, binding<ViewModel>())`; no per-module DI class
- [ ] Module is a dependency of the hosts (`:appShell` for android and desktop, `wasmJsMain` for web)
- [ ] Routes added to `Routes.kt`, the sealed interface registered in `NavigationConfig.kt`, and an instance of each route in `NavigationConfigTest`
- [ ] Navigation entries registered
- [ ] `./gradlew kmpSmokeCompile` passes
- [ ] `./gradlew :feature:my-feature:allTests` passes
