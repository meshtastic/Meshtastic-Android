# `:core:ble`

## Overview

The `:core:ble` module contains the foundation for Bluetooth Low Energy (BLE) communication in the Meshtastic Android app. It uses the **Kable** multiplatform BLE library to provide one Coroutine-based implementation for Android, Desktop and the web (wasmJs, over Web Bluetooth). The iOS target compiles against no-op stubs; `createPeripheral` throws there.

This module abstracts platform-specific BLE operations behind common Kotlin interfaces (`BleDevice`, `BleScanner`, `BleConnection`, `BleConnectionFactory`, `BluetoothRepository`), so business logic in common code stays platform-agnostic and testable.

## Key Components

### 1. `BleConnection`
The connection contract, implemented over Kable's `Peripheral` by `KableBleConnection` and created through `KableBleConnectionFactory`. Firmware updates (ESP32 OTA, Nordic DFU) and Wi-Fi provisioning use it; the radio link itself runs on the SDK's BLE transport.

- **Features:**
    - **Connection & Await:** `connect` and `connectAndAwait` connect and wait for a terminal `BleConnectionState`.
    - **Unified Profile Helper:** `profile` runs service discovery and characteristic setup for one service in a single block, with a timeout (30 s by default).
    - **Observability:** Exposes `connectionState` as a `StateFlow` for reactive UI and service updates.
    - **Platform Setup:** The `expect`/`actual` functions in `KablePlatformSetup.kt` (`platformConfig`, `negotiatedMaxWriteLength`, connection priority, GATT cache refresh) carry the platform differences: on Android, `autoConnect` for bonded devices without a fresh advertisement and a 512-byte MTU request; on Desktop, direct connections; on the web, the peripheral the page was granted, kept open across reconnects because only the picker can make another.

### 2. `BluetoothRepository`
A singleton repository for the global state of Bluetooth on the device, implemented by `AndroidBluetoothRepository`, `KableBluetoothRepository` on Desktop and `WebBluetoothRepository` on the web, where there are no bonds.

- **Features:**
    - **State Management:** Exposes a `StateFlow<BluetoothState>` reflecting whether Bluetooth is enabled, permissions are granted, and which devices are bonded. `isSupported` is false on hardware with no Bluetooth LE.
    - **Permission Handling:** On Android 12 and later, checks `BLUETOOTH_SCAN` and `BLUETOOTH_CONNECT`. Earlier versions grant the Bluetooth permissions at install, so the check passes.
    - **Bonding:** `bond` creates a bond with a peripheral and waits for the result, with a 30 s timeout on Android.

### 3. `BleScanner`
`scan(timeout, serviceUuid, address)` returns a `Flow<BleDevice>`, implemented over Kable's `Scanner` by `KableBleScanner`. A scan that cannot start fails with `BleScanStartException`, whose `BleScanStartFailureReason` names the cause. On the web, `WebBleScanner` uses Kable's `requestPeripheral` device chooser instead, since Kable's web `Scanner` needs Chrome's flagged `requestLEScan`: a scan without an address must start from a user gesture and yields the one device picked, and a scan for an address returns a device the page already holds a grant for.

### 4. `classifyBleFailure`
`classifyBleFailure` (`BleExceptionClassifier.kt`) turns a failed BLE connection attempt into the `TransportFailure` the connection card shows. It walks the cause chain, maps Kable exceptions and GATT status codes (and, on the web, Chrome's Web Bluetooth messages) to a `TransportFailureKind`, and keeps the most specific kind found.

`MeshtasticBleConstants` holds the Meshtastic service UUID the scanner filters on, the ESP32 OTA service UUIDs and the device name pattern.

## Integration

The SDK's BLE transport runs the link; `:core:ble` supplies discovery, bonding and host permission state, and `BaseRadioLinks` in [`:core:data`](../data/README.md) selects it for an `x` address.

## Usage

Kable comes from the version catalog as `libs.kable.core`; `gradle/libs.versions.toml` pins its version.

## Architecture

The module follows a clean multiplatform architecture approach:

- **Repository Pattern:** `BluetoothRepository` mediates data access.
- **Coroutines & Flow:** All asynchronous operations use Kotlin Coroutines and Flows.
- **Dependency Injection:** Metro `AppScope` contributions: common bindings (including `BleLoggingConfig`) and Android bindings are contributed from their source sets and aggregated by each host's graph.

## Testing

Platform-neutral tests live in `test` (and `test@nonWeb`) and run on the JVM and Android host targets; bonding and scan-limiter tests live in `test@android`.

```shell
./kotlin test -m ble -p jvm -p android
```

## Dependency Graph

<!--region graph-->
```mermaid
graph TB
  :core:ble[ble]:::kmp-library
  :core:ble --> :core:common
  :core:ble -.-> :core:di
  :core:ble -.-> :core:model
  :core:ble -.-> :core:testing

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
