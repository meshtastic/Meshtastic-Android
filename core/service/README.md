# `:core:service`

## Overview

**Targets:** Android · JVM (Desktop) · iOS simulator · Kotlin/Wasm

The `:core:service` module runs the mesh service: the shared orchestrator that wires the mesh service graph, the controllers that send commands to the node, and the Android foreground service and its notifications, workers and receivers.

## Key Components

### 1. `MeshServiceOrchestrator` and `MeshService`
`MeshServiceOrchestrator` (common `src`) starts and stops the mesh service graph. Android's foreground `MeshService` hosts it; the Desktop app starts it from `Main.kt` while its window is composed.

### 2. `ServiceRepositoryImpl`
The shared implementation of `:core:repository`'s `ServiceRepository`, exposing reactive `Flow`s for connection status, errors and arriving packets. `AndroidServiceRepository` is its Android `@ContributesBinding`.

### 3. `SharedRadioInterfaceService`
The multiplatform connection orchestrator: builds the selected radio's SDK client through the platform `RadioLinks`, connects and disconnects it, and asks it to retry at once when Bluetooth, the network or the USB device returns. The SDK client owns backoff and reconnecting. It publishes the SDK's `ConnectionState` to `ServiceStateWriter`.

### 4. `RadioControllerImpl`
The in-process `RadioController` composition root (Desktop, iOS, and single-process Android). It assembles four focused sub-controllers — `AdminControllerImpl`, `MessagingControllerImpl`, `NodeControllerImpl`, `QueryControllerImpl` — via Kotlin interface delegation, and owns the cross-cutting concerns (connection state, packet-id, location, device-address switching). Commands run on the active session's SDK client: admin commands on its `AdminApi`, queries on `TelemetryApi`, `RoutingApi` and the request helpers, each returning a `NodeRequest` that reports a routing NAK, and data packets through `PacketHandler`'s paced send. Config writes use the `editSettings { }` transaction.

### 5. Platform pieces
`src@android` holds the notifications (`MeshNotificationManagerImpl`, `NotificationChannels`, and `NotificationChannelSpec`, which defines every channel with its group and importance; once a channel exists the app cannot raise its importance or change its sound, and the user can change both, so an importance there never drops below what an earlier release created), WorkManager workers (`SendMessageWorker`, `MeshLogCleanupWorker`), the `WorkManagerMessageQueue` and `AndroidMeshWorkerManager` that schedule them, `BootCompleteReceiver`, conversation shortcuts, `BootCompleteHandler`, and the encrypted stores for security-key backups and the lockdown passphrase. The rest of the logic the receivers, `ConversationActionService` and the workers delegate to (`LiveUpdateStopHandler`, `ConversationActionHandler`, `SendQueuedMessage`, `MeshLogCleanup.runAsWork`) is in the common `src`. `src@jvm` holds the Desktop equivalents of the file, location and key stores.

### 6. File exports

On desktop, `JvmFileService.write` writes to a temporary file in the destination directory
and closes the stream before atomically replacing the destination. If writing fails, the
original stays intact. The browser host supplies its own `WebFileService` in `webApp`.

## Dependency Graph

<!--region graph-->
```mermaid
graph TB
  :core:service[service]:::kmp-library
  :core:service -.-> :core:prefs
  :core:service --> :core:repository
  :core:service -.-> :core:common
  :core:service -.-> :core:database
  :core:service -.-> :core:datastore
  :core:service -.-> :core:di
  :core:service -.-> :core:model
  :core:service -.-> :core:navigation
  :core:service -.-> :core:network
  :core:service -.-> :core:ble
  :core:service -.-> :core:resources
  :core:service -.-> :core:testing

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
