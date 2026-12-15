# `:androidApp`

## Overview
`androidApp` holds the sources both Android apps share: the entry point for the Meshtastic Android application, which orchestrates the various feature modules, manages global state, and provides the main UI shell. It is not a module of its own (it has no `module.yaml`): a Toolchain `android/app` has one source root, one res dir and one manifest, so `scripts/spike-gen-android-apps.py` links `src/main` and `src/test` file by file into `apps/android-foss` and `apps/android-google` and merges each app's manifest. Rerun it after adding or removing a shared file or changing a manifest; `--check` reports a stale tree. The shared settings and dependencies are in `android-app.module-template.yaml`.

## Key Components

### 1. `MainActivity` & `Main.kt`
The single Activity of the application. `Main.kt` runs the app version check and shows the shared `MeshtasticMainScreen` from `:appShell`, which holds the navigation shell (bar, rail and `MeshtasticNavDisplay`).

### 2. `MeshService`
The core background service that manages long-running communication with the mesh radio. While it is declared in the `:androidApp` manifest for system visibility, its implementation resides in the `:core:service` module. It runs as a **Foreground Service** to ensure reliable communication even when the app is in the background.

### 3. Application Graph
`MeshUtilApplication` creates `AndroidAppGraph`, the Metro dependency graph, and stores it in `AppGraphHolder` so services, receivers and composables reach it through `graphAccessor<T>()`.

## Architecture
The module primarily serves as a "glue" layer, connecting:
- `core:*` modules for shared logic.
- `feature:*` modules for specific user-facing screens.

## The two apps
Each flavor is its own `android/app` module, with its own code, res, tests and manifest overlay (`AndroidManifest.flavor.xml`). Release builds of both share the application ID `com.geeksville.mesh`:

| App (flavor) | Map | App-only dependencies |
|---|---|---|
| `apps/android-google` (`google`) | Google Maps, with offline vector regions (`src/.../map/offline/pmtiles/`) and terrain (`.../offline/terrain/`) | Play services location, Firebase Analytics and Crashlytics, Datadog, Firebase AI and ML Kit, AndroidX App Functions, ARCore for the device model viewer, Jetpack XR (`:feature:xr`) for the spatial shell, the ML Kit QR decoder (`:core:barcode-mlkit`) |
| `apps/android-foss` (`fdroid`) | MapLibre, from `:feature:map-maplibre` | `:feature:map-maplibre` and the ZXing QR decoder (`:core:barcode-zxing`) |

The committed application ID is `com.geeksville.mesh.<flavor>.debug`, so a local build installs beside a release build; `scripts/stamp-build.sh` sets the version and, for a release, the `com.geeksville.mesh` ID in CI. Release builds are unsigned, and `scripts/sign-release.sh` signs a release after the build. Each app packages `armeabi-v7a` and `arm64-v8a` (`abiFilters`) in one APK; there are no per-ABI splits.

```shell
./kotlin build -m android-foss            # the F-Droid app
./kotlin build -m android-google          # the Play app
./kotlin test -m android-foss -m android-google -p android
```

## Module dependency graph

<!--region graph-->
```mermaid
graph TB
  :androidApp[androidApp]:::android-application
  :androidApp -.-> :feature:map-maplibre
  :androidApp -.-> :feature:xr
  :androidApp -.-> :feature:map-terrain
  :androidApp -.-> :core:ble
  :androidApp -.-> :core:common
  :androidApp -.-> :core:data
  :androidApp -.-> :core:database
  :androidApp -.-> :core:datastore
  :androidApp -.-> :core:di
  :androidApp -.-> :core:domain
  :androidApp -.-> :core:model
  :androidApp -.-> :core:navigation
  :androidApp -.-> :core:network
  :androidApp -.-> :core:nfc
  :androidApp -.-> :core:prefs
  :androidApp -.-> :core:repository
  :androidApp -.-> :core:service
  :androidApp -.-> :core:resources
  :androidApp -.-> :core:ui
  :androidApp -.-> :core:barcode
  :androidApp -.-> :core:takserver
  :androidApp -.-> :appShell
  :androidApp -.-> :feature:intro
  :androidApp -.-> :feature:messaging
  :androidApp -.-> :feature:connections
  :androidApp -.-> :feature:map
  :androidApp -.-> :feature:coverage
  :androidApp -.-> :feature:node
  :androidApp -.-> :feature:settings
  :androidApp -.-> :feature:discovery
  :androidApp -.-> :feature:docs
  :androidApp -.-> :feature:firmware
  :androidApp -.-> :feature:wifi-provision
  :androidApp -.-> :feature:widget
  :androidApp -.-> :core:testing

classDef android-application fill:#CAFFBF,stroke:#000,stroke-width:2px,color:#000;
classDef android-application-compose fill:#CAFFBF,stroke:#000,stroke-width:2px,color:#000;
classDef compose-desktop-application fill:#CAFFBF,stroke:#000,stroke-width:2px,color:#000;
classDef android-feature fill:#FFD6A5,stroke:#000,stroke-width:2px,color:#000;
classDef android-library fill:#9BF6FF,stroke:#000,stroke-width:2px,color:#000;
classDef android-library-compose fill:#9BF6FF,stroke:#000,stroke-width:2px,color:#000;
classDef android-test fill:#A0C4FF,stroke:#000,stroke-width:2px,color:#000;
classDef jvm-library fill:#BDB2FF,stroke:#000,stroke-width:2px,color:#000;
classDef kmp-feature fill:#FFD6A5,stroke:#000,stroke-width:2px,color:#000;
classDef kmp-library-compose fill:#FFC1CC,stroke:#000,stroke-width:2px,color:#000;
classDef kmp-library fill:#FFC1CC,stroke:#000,stroke-width:2px,color:#000;
classDef unknown fill:#FFADAD,stroke:#000,stroke-width:2px,color:#000;

```
<!--endregion-->
