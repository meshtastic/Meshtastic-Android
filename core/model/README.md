# `:core:model` (Meshtastic Domain Models)

## Overview
The `:core:model` module is a **Kotlin Multiplatform (KMP)** library containing the domain models and data classes used throughout the application and its API. These models are platform-agnostic and shared across Android, JVM (Desktop), web (wasmJs) and the iOS compile target.

## Multiplatform Support
Models are plain Kotlin types in the common `src`: `@Serializable` (kotlinx.serialization) data classes and
`@JvmInline value class`es, with no Android `Parcelable` dependency, so they are shared verbatim
across every target.

## Key Models

- **`DataPacket`**: Represents a mesh packet (text, telemetry, etc.).
- **`Node`**: Contains detailed information about a node (position, SNR, battery, etc.).
- **`NodeAddress` / `ContactKey`**: Type-safe node addressing (`Broadcast`/`Local`/`ByNum`/`ById`) and contact-key parsing, replacing stringly-typed `"^all"`/`"!hex"` handling.
- **`DeviceHardware`**: Represents supported Meshtastic hardware devices and their capabilities.
- **`Channel`**: Represents a mesh channel configuration.
- **`widget/`**: What the Node Tracker and Telemetry widgets render (`nodeTrackerState()`, `telemetryWidgetState()`, `TelemetryReading`, `TelemetrySnapshot`), pure so `feature:widget`'s Glance widgets and `feature:xr`'s wall boards share it.
- **`util/`**: Meshtastic URL handling (`ChannelSet`, `SharedContact`, `dispatchMeshtasticUri`), `UnitConversions`, and proto extension helpers.

The module exports (`exported` in `module.yaml`) the `org.meshtastic:protobufs` artifact, the Meshtastic SDK core (`org.meshtastic:sdk-core`) and the TAKPacket-SDK, so consumers get all three without declaring them. The Toolchain has no dependency excludes (KTC-923), so the TAKPacket-SDK's own transitive `org.meshtastic:protobufs` takes part in version resolution with the catalog pin.

## Usage
This module is a core dependency of most feature modules.

```yaml
# In a module.yaml
dependencies:
  - //core/model
```

## Structure
- **`src`**: Contains the majority of domain models and logic.
- **`src@jvmAndroid`**: `actual` implementations shared by Android and Desktop (date-time, POSIX time zones, random).
- **`src@android`**: `UriBridge.kt`, which adapts `android.net.Uri` to the shared URL dispatch.
- **`src@wasmJs`**: the date-time and random `actual`s for the browser; **`src@ios`**: stubs, and `platformRandomBytes` throws, so `Channel.getRandomKey()` fails on iOS.
- **`test`** / **`test@jvm`** / **`test@nonWeb`**: Unit tests, run by `./kotlin test -m model -p jvm -p android`.


## Dependency Graph

<!--region graph-->
```mermaid
graph TB
  :core:model[model]:::kmp-library
  :core:model --> :core:common
  :core:model --> :core:resources
  :core:model -.-> :core:testing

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
