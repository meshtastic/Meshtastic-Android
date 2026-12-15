---
name: kmp-architecture
description: Kotlin Multiplatform source-set rules for Meshtastic-Android - where a module's common `src` ends, how expect/actual is bridged, and the networking, database and platform-integration boundaries. Use this whenever you add a file to a KMP module, move code between source sets, or hit a compile error that appears on only one target.
---

# Skill: KMP Architecture & Source-Set Bridging

## Description
Guidelines on managing Kotlin Multiplatform (KMP) source-sets, expected abstractions, networking, database, and platform integration rules.

## 1. Source-Set Boundaries
A module's source trees are directories under its `module.yaml`: `src` and `test` are common code, `src@<platform>` and `test@<platform>` hold one platform's, and an alias declared under `aliases:` in `module.yaml` names a group (`src@nonWeb`, `src@jvmAndroid`, `src@nonAndroid`). Tests for a platform live in `test@<platform>`.
- **`src`:** All business logic, DB entities, API network logic, ViewModels, and UI rendering. NO `java.*` or `android.*` imports.
- **`src@android`:** Android framework integration (`Context`, system services, NFC hardware, BLE Android bindings).
- **`src@jvm`:** Desktop-only JVM code.
- **`src@nonWeb` / `test@nonWeb`:** Code and tests for every target but the browser (raw sockets, DataStore, bundled SQLite, `runBlocking`). The alias is declared in the module's `module.yaml` (`aliases: - nonWeb: [jvm, android, iosSimulatorArm64]`), so only modules that declare it have the tree.
- **`src@nonAndroid`:** An `actual` that is the same on every target but Android (jvm, native, and wasmJs), such as a no-op for an Android-only capability. Move one here only when every non-Android actual is identical.
- **`src@jvmAndroid`:** JVM code shared between Android and Desktop, an alias over `jvm` and `android`.
- **`androidApp` (shared sources) / `desktopApp`:** Host shells. `apps/android-foss` and `apps/android-google` are the two Android apps; `androidApp/src/main` and `feature/widget` are linked into both by `scripts/spike-gen-android-apps.py`. Responsible for the `@DependencyGraph` roots (`AndroidAppGraph`, `DesktopAppGraph`, `WebAppGraph`), host-level UI themes, and running the `MeshtasticNavDisplay`.

## 2. Bridging Strategies
- **Interface + DI (Preferred):** Expose an interface in `core:repository` or `core:ui` (e.g. `LocationRepository`, `MapViewProvider`), implement it in `src@android` or the host `androidApp`, and bind it with `@ContributesBinding` or `CompositionLocal`.
- **`expect`/`actual` (Restricted):** Use only when a platform API cannot be abstracted cleanly (e.g. low-level File I/O mappings, `uppercase()` Locale helpers). Avoid deep class hierarchies using `expect`/`actual`.
  - **Naming:** An `expect` declaration and its shared helpers must live in differently named files within the same package, or the JVM target fails with duplicate class errors. Live example: `LogExporter.kt` (expect) alongside `LogFormatter.kt` (shared helpers).
- **Shared Helpers:** Do not duplicate pure Kotlin logic between `src@android` and `src@jvm`. Extract to a `src` helper.

## 3. Core Libraries & Constraints
- **Concurrency:** `kotlinx.coroutines`. Use `org.meshtastic.core.common.util.ioDispatcher` over `Dispatchers.IO` directly. Inject `CoroutineDispatchers` from `core:di` into classes that need dispatchers — never reference `Dispatchers.IO`/`Main`/`Default` directly in business logic.
- **Error Handling:** Use `safeCatching {}` from `core:common` instead of `runCatching {}` in coroutine/suspend contexts. `runCatching` swallows `CancellationException`, breaking structured concurrency. Keep `runCatching` only in cleanup/teardown code (abort, close, eviction loops).
- **Standard Library Replacements:**
  - `ConcurrentHashMap` -> `atomicfu` or Mutex-guarded `mutableMapOf()`.
  - `java.util.concurrent.locks.*` -> `kotlinx.coroutines.sync.Mutex`.
  - `java.io.*` -> `Okio` (`BufferedSource`/`BufferedSink`).
- **Networking:** Pure **Ktor** in shared code. The Android host's `HttpClient` runs on Ktor's OkHttp engine (the platform `HttpURLConnection` engine crashes on canceled gzip reads); desktop uses the Java engine. The one direct OkHttp use is the google flavor's map-tile client (`MapTileHttpClient`); add no others. Ktor `Logging` plugin for debugging.
- **HTTP Configuration:** Every host's API `HttpClient` calls `installApiDefaults` from `core:network`, which installs the shared base URL (`API_BASE_URL`), JSON, timeouts and retry policy. A host passes its `Json`, a `userAgent` (null where the platform sets its own, as a browser does) and `logRequests`, which alone turns on request logging, and supplies its engine (contributed from each host's `di/` package as an `@ContributesTo(AppScope::class) @BindingContainer` provider). Feature API services use relative paths; `DefaultRequest` sets the base URL.
- **BLE:** The link runs in the SDK's BLE transport; discovery, bonding and permissions go through `core:ble` using **Kable**.
- **Room KMP:** Use `factory = { MeshtasticDatabaseConstructor.initialize() }` in `Room.databaseBuilder`.

## 4. Hierarchy & Source-Set Conventions
- **Aliases over wiring:** Group platforms with an `aliases:` entry in `module.yaml` instead of copying code between `src@<platform>` trees. Shared settings live in the `*.module-template.yaml` files at the repo root (`kmp-library`, `kmp-compose`, `kmp-feature`, `metro`, `room`).
- **`expect`/`actual` restraint:** Prefer interfaces + DI for platform capabilities; use `expect`/`actual` for small unavoidable platform primitives. Avoid broad expect/actual class hierarchies when an interface-based boundary is sufficient.
- **Shared helpers over duplicated lambdas:** When `src@android` and `src@jvm` contain identical pure-Kotlin logic (formatting, action dispatch, validation), extract to `src`. Examples: `formatLogsTo()`, `handleNodeAction()`, `findNodeByNameSuffix()`, `MeshtasticAppShell`, `BaseRadioLinks`.

## 5. Dependency Catalog Aliases
- **JetBrains fork aliases:** Version catalog aliases for JetBrains-forked AndroidX artifacts use the `jetbrains-*` prefix (e.g., `jetbrains-lifecycle-runtime-compose`, `jetbrains-navigation3-ui`). Plain `androidx-*` aliases are true Google AndroidX artifacts. Never mix them up in `src`. `src` takes an `androidx-*` alias only where AndroidX publishes the artifact as KMP itself: `androidx-navigation3-runtime`, DataStore, Room, SQLite bundled and Paging.
- **Compose Multiplatform:** Version catalog aliases for Compose Multiplatform artifacts use the `compose-multiplatform-*` prefix (e.g., `compose-multiplatform-material3`, `compose-multiplatform-foundation`). Never use plain `androidx.compose` dependencies in `src`.
- **Dependencies:** Always check `gradle/libs.versions.toml` before assuming a library is available.

## 6. I/O & Serialization
- **Okio standard:** This project standardizes on Okio (`BufferedSource`/`BufferedSink`). JetBrains recommends `kotlinx-io` (built on Okio), but this project has not migrated. Do not introduce `kotlinx-io` without an explicit decision.
- **Room KMP:** Always use `factory = { MeshtasticDatabaseConstructor.initialize() }` in `Room.databaseBuilder` and `inMemoryDatabaseBuilder`. DAOs and Entities reside in `src`.
- **Room Patterns:**
  - Use `@Upsert` for insert-or-update operations instead of manual `INSERT OR IGNORE` + `UPDATE` logic.
  - Use `LIMIT 1` on `@Query` methods that expect a single row.
  - Prevent N+1 queries: batch operations with `@Upsert fun putAll(items: List<T>)` or chunked `WHERE IN` queries (chunk size ≤ 999 to respect SQLite bind parameter limit).

## 7. Module Templates
- A module applies the shared `//<name>.module-template.yaml` files under `apply:` in its `module.yaml` (`kmp-library`, `kmp-compose`, `kmp-feature`, `metro`, `room`, `code-quality`) instead of a Gradle convention plugin. Put a setting shared by many modules in a template, not in each `module.yaml`.
- Dependencies come from the catalog as `$libs.<alias>` (aliases keep the dashes-to-dots form of `gradle/libs.versions.toml`).
- Build-time code (BuildConfig, locale lists) is a local plugin under `plugins/`.

## 8. Onboarding a New Target (Desktop/iOS)
1. Ensure all new logic compiles against the KMP core targets (`jvm()`, `iosSimulatorArm64()`).
2. Do not use platform-specific constructs in `src` or you break the iOS/Desktop builds.
3. Test with `./kotlin build -p jvm -p android -p iosSimulatorArm64` to verify cross-platform compilation.
4. For desktop wiring, copy the pattern in `desktopApp/src/main/kotlin/org/meshtastic/desktop/di/DesktopAppGraph.kt` and use `NoopStubs.kt` to temporarily mock missing platform implementations.

## Reference Anchors
- **Shared Okio I/O:** `core/domain/src/org/meshtastic/core/domain/usecase/settings/ImportProfileUseCase.kt`
- **Desktop DI Stubs:** `desktopApp/src/main/kotlin/org/meshtastic/desktop/stub/NoopStubs.kt`
- **Version Catalog:** `gradle/libs.versions.toml`
- **Module templates:** `kmp-library.module-template.yaml`, `kmp-compose.module-template.yaml`, `kmp-feature.module-template.yaml`, `metro.module-template.yaml`, `room.module-template.yaml`
- **Local plugins:** `plugins/`
