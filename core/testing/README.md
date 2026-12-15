<!--
 * Copyright (c) 2026 Meshtastic LLC
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
-->

# `:core:testing`

## Overview
The `:core:testing` module is a dedicated **Kotlin Multiplatform (KMP)** library that provides shared test fakes, doubles, rules, and utilities. It is designed to be consumed by the `commonTest` source sets of all other KMP modules to ensure consistent and unified testing behavior across the codebase.

By centralizing fakes and mocking utilities here, we prevent duplication of test setups and enforce a standard approach to testing ViewModels, Repositories, and pure domain logic.

## Android framework code in tests

Host tests run against the plain `android.jar` stubs, which throw for any framework method, and the project has no Robolectric. Code that needs the framework (`Context`, `NotificationManager`, `PackageManager`, receivers) reaches it through an interface with a real Android implementation and a fake here, so the logic is tested on the JVM. A test that only proves the framework call itself works is not written. Room tests run on `BundledSQLiteDriver`.

## Key Components

- **Test Doubles / Fakes**: Provides in-memory implementations of core contracts (e.g., `FakeNodeRepository`, `FakeMeshLogRepository`, `FakeRadioController`, `FakeServiceRepository`, `FakeRadioInterfaceService`) and a fake BLE stack (`FakeBleConnection`, `FakeBleScanner`, `FakeBluetoothRepository`) to isolate components under test. Many extend `BaseFake`.
- **Packages**: fakes sit under `org.meshtastic.core.testing.<domain>`: `admin`, `ble`, `database`, `device`, `location`, `message`, `mqtt`, `network`, `node`, `packet`, `platform`, `prefs`, `radio`, and `support` (`BaseFake`, `TestDataFactory`, `TestScopes`, `CapturingLogWriter`). A fake of a `core:*` interface that a second module needs belongs in the domain package of its siblings; a fake of a feature-internal type, or of a type from `core:ui` (which would pull Compose into every module's tests), stays in its own module's test source set.
- **Test data and logs**: `TestDataFactory` builds nodes and packets; `CapturingLogWriter` records Kermit output for assertions.
- **Coroutines Testing**: `runWithRenderScope` runs a test with a child scope on the test scheduler, and `runUntilSettled` drains the scheduler until a condition holds, for state that Compose resources load off the scheduler. The module also `api`-exports kotlinx-coroutines-test and Turbine.

## Usage
Add this module to your `commonTest` source set dependencies in your KMP module's `build.gradle.kts`:

```kotlin
kotlin {
    sourceSets {
        commonTest.dependencies {
            implementation(projects.core.testing)
        }
    }
}
```

## Dependency Graph

<!--region graph-->
```mermaid
graph TB
  :core:testing[testing]:::kmp-library
  :core:testing --> :core:model
  :core:testing --> :core:repository
  :core:testing -.-> :core:common
  :core:testing -.-> :core:database
  :core:testing -.-> :core:domain
  :core:testing -.-> :core:ble
  :core:testing -.-> :core:datastore
  :core:testing -.-> :core:network
  :core:testing -.-> :core:resources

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
