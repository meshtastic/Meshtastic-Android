---
name: project-overview
description: The Meshtastic-Android codebase map - module directory, namespacing conventions, JDK and SDK requirements, and the mandatory bootstrap steps. Read this first in any session that will build, test or navigate the repo: the bootstrap here has to run before any build, and skipping it is what makes the first build fail.
---

# Skill: Project Overview & Codebase Map

## Description
Module directory, namespacing conventions, environment setup, and troubleshooting for Meshtastic-Android.

- **Build System:** the Kotlin Toolchain (`./kotlin`; `project.yaml` lists the modules, each has a `module.yaml`; shared settings are `*.module-template.yaml`; the catalog is `gradle/libs.versions.toml`, read as `$libs`). The wrapper provisions JDK 25. Target SDK: API 37. Min SDK: API 26.
- **Source trees:** `src` and `test` are common; `src@<platform>` and `test@<platform>` are per platform (`src@android`, `src@jvm`, `src@wasmJs`); aliases such as `src@nonWeb` and `src@jvmAndroid` are declared in a module's `module.yaml`.
- **Flavors:** two Android apps, `apps/android-foss` (foss, OSS only) and `apps/android-google` (Google Maps, Firebase Crashlytics and Datadog RUM). Each owns its flavor code, res and manifest overlay; `androidApp/src/main` and `feature/widget` are linked into both by `scripts/spike-gen-android-apps.py`.
- **Android-only Modules:** `core:barcode` (CameraX), `core:nfc` (NFC hardware), `feature:widget` (Glance home-screen widget), `feature:xr` (Android XR spatial shell, device model and 3D terrain table, plus the same table on a phone through ARCore). Shared contracts are abstracted into `core:ui/src`.

## Codebase Map

| Directory | Description |
| :--- | :--- |
| `appShell/` | `MeshtasticMainScreen` and `sharedNavGraph`: the one main screen the Android, desktop and web hosts show. A feature's graph is registered here. |
| `androidApp/` | Main application module. Contains `MainActivity`, the `AndroidAppGraph` DI root, and app-level logic. Uses package `org.meshtastic.app`. |
| `plugins/` | Local Toolchain plugins: `android-build-config` and `desktop-build-config` (BuildConfig), `supported-locales`, and the vendored kmp-toolchain `detekt` and `lint`. Shared module settings are the `*.module-template.yaml` files at the root. |
| `config/` | Detekt rules (`config/detekt/detekt.yml`), the license header templates (`config/spotless/copyright.*`), shared ProGuard rules and the debug keystore. |
| `docs/` | The user + developer documentation bundle, not agent docs. `docs/en/` is the English source (`user/`, `developer/`); `docs/<locale>/user/` are Crowdin translations; `assets/screenshots/` holds the shared images. Consumed two ways: in-app through the bundle `scripts/spike-sync-docs-resources.sh` commits under `feature/docs/composeResources`, and on meshtastic.org via `scripts/sync-android-docs.js`. |
| `core/model` | Domain models and common data structures. |
| `core:common` | Low-level utilities, I/O abstractions (Okio), and common types. |
| `core:database` | Room KMP database implementation. |
| `core:datastore` | Multiplatform DataStore for preferences. |
| `core:repository` | High-level domain interfaces (e.g., `NodeRepository`, `LocationRepository`). |
| `core:domain` | Pure KMP business logic and UseCases. |
| `core:data` | Core manager implementations and data orchestration. Includes `BaseRadioLinks` and the platform `*RadioLinks`, which open the SDK's BLE, TCP, serial and WebSocket transports, and the demo radios (`MockRadioTransport`, `ReplayRadioTransport`) under `radio/sim`. |
| `core:network` | KMP networking layer: Ktor HTTP clients, MQTT. |
| `core:di` | Common DI qualifiers and dispatchers. |
| `core:navigation` | Shared navigation keys/routes for Navigation 3 using `@Serializable sealed interface` hierarchies. `DeepLinkRouter` for typed backstack synthesis, and `MeshtasticNavSavedStateConfig` with `subclassesOfSealed()` for automatic polymorphic backstack persistence. |
| `core:ui` | Shared Compose UI components (`MeshtasticAppShell`, `MeshtasticNavDisplay`, `MeshtasticNavigationSuite`, `AlertHost`, `SharedDialogs`, `PlaceholderScreen`, `MainAppBar`, dialogs, preferences) and platform abstractions. |
| `core:service` | KMP service layer; Android bindings stay in `src@android`. |
| `core:takserver` | Meshtastic ↔ TAK (ATAK/iTAK) bridge — local CoT server and CoT ⇄ mesh conversion. |
| `core:prefs` | KMP preferences layer built on DataStore abstractions. |
| `core:barcode` | Barcode scanning (Android-only). |
| `core:nfc` | Android-only NFC hardware implementation (an Android library, not KMP). The shared NFC abstractions are the `LocalNfc*Provider` composition locals in `core:ui`. |
| `core/ble/` | Bluetooth Low Energy stack using Kable. |
| `core/resources/` | Centralized string and image resources (Compose Multiplatform). |
| `core/testing/` | Shared test doubles, fakes, and utilities for `test` across all KMP modules. |
| `core/konsist/` | Architecture rules as Konsist tests (`test@jvm` only), such as the `CancellationException` import and the `expect` declarations. |
| `feature/` | Feature modules (e.g., `settings`, `map`, `map-maplibre`, `map-terrain`, `coverage`, `messaging`, `node`, `intro`, `connections`, `firmware`, `wifi-provision`, `discovery`, `docs`, `widget`, `xr`). Most are KMP and use the `meshtastic.kmp.feature` convention plugin; `widget` (Glance) and `xr` are Android-only. |
| `feature/coverage` | Site Planner coverage computed on the device with `kp1812` over Mapterhorn terrain, returned as GeoJSON for the map. |
| `docs/assets/screenshots/` | Recorded UI references and the doc-image copies. The screenshot modules that produced them are not on the Toolchain (see `testing-ci` §3b). |
| `apps/android-foss/`, `apps/android-google/` | The two Android apps (`product: android/app`): flavor sources, res, manifest overlay and tests. Their module files and shared trees are generated by `scripts/spike-gen-android-apps.py`. |
| `schema-strings/` | JVM generator for `values/schema_strings.xml` from the protobufs field metadata (`./kotlin run -m schema-strings -- .`); its `test` fails when the file is stale against the pin it recorded, and skips the check when that pin no longer matches the catalog. |
| `core/barcode/`, `core/barcode-zxing/`, `core/barcode-mlkit/` | Barcode scanning: `barcode` takes its decoder from the app; each app depends on one of the two decoder modules. |
| `feature/wifi-provision` | KMP WiFi provisioning via BLE (Nymea protocol). Uses `core:ble` Kable abstractions. |
| `feature/firmware` | Fully KMP firmware update system: Unified OTA (BLE + WiFi), native Nordic Secure DFU protocol (pure KMP), USB/UF2 updates, and `FirmwareRetriever` with manifest-based resolution. Desktop is a first-class target. |
| `webApp/` | Compose Multiplatform web (Kotlin/Wasm) application, built with `./kotlin build -m webApp`. Web Bluetooth, Web Serial and WebSocket transports, OPFS database, PWA service worker (`webApp/README.md`). |
| `desktopApp/` | Compose Desktop application. Thin host shell relying on feature modules for shared UI. Full Metro DI graph (`DesktopAppGraph`); its TCP, Serial/USB and BLE links come from `core:data`'s `DesktopRadioLinks`. Versioning via `config.properties` + the `desktop-build-config` plugin. A debug build serves a loopback MCP server on the radio layer when `MESHTASTIC_MCP_PORT` is set (`desktop/mcp/DesktopMcpServer.kt`). |

## Namespacing
- **Standard:** Use the `org.meshtastic.*` namespace for all code.
- **Legacy:** Maintain the `com.geeksville.mesh` Application ID.

## Environment Setup
1. **JDK 25** is provisioned by the `./kotlin` wrapper; do not add one to the environment.
2. **Secrets (optional):** a clone builds both Android apps with no secrets file. For the google
   app only, the `android-build-config` plugin reads `secrets.properties` (repo root, git-ignored)
   over the Datadog tokens in `secrets.defaults.properties`:
   ```properties
   datadogApplicationId=dummy_id
   datadogClientToken=dummy_token
   ```
   The Toolchain has no manifest placeholders, so the Maps key is the tracked default in the committed
   generated manifest. For real tiles locally, replace `DEFAULT_API_KEY` in
   `apps/android-google/src/AndroidManifest.xml` and don't commit it; CI writes the key with
   `scripts/stamp-build.sh` (`APPS-PLAN.md`).

## Workspace Bootstrap (MUST run before any build)
Agents **MUST** perform these steps automatically at the start of every session before running any build. Do not wait for the user to tell you.

1. **Android SDK:** `ANDROID_HOME` may not be set in agent workspaces. Detect and export it:
   ```bash
   # Check common macOS/Linux locations in order of preference
   if [ -z "$ANDROID_HOME" ]; then
     for dir in "$HOME/Library/Android/sdk" "$HOME/Android/Sdk" "/opt/android-sdk"; do
       if [ -d "$dir" ]; then export ANDROID_HOME="$dir"; break; fi
     done
   fi
   ```
   Android builds (`android-foss`, `android-google`, `-p android`) need `ANDROID_HOME` in the environment. If the SDK cannot be found, ask the user for the path.

2. **Secrets:** nothing to do. `secrets.defaults.properties` is tracked and is the
   plugin's declared fallback, so no bootstrap step is required for any flavor.
   `local.properties` is not read for secrets (only the vendored plugin's unused default
   constant still names it).

## Troubleshooting
- **Build Failures:** Check `gradle/libs.versions.toml` for dependency conflicts. A `-m`/`-p` filter that matches no module fails (KTC-5893): check the module's directory name and platform.
- **Stale Output:** `./kotlin clean` clears a target's output when a platform's incremental state looks wrong.
- **Generated Android files:** `python3 scripts/spike-gen-android-apps.py --check` fails when a generated file is stale; run it without `--check` to regenerate.
- **Metro Injection Failures:** Verify the class carries a `@Contributes*` annotation (or `@Inject`) and is not `internal`, and that its module is a dependency of the host.
