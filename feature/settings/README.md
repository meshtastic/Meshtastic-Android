# `:feature:settings`

## Overview
The settings graph serves two top-level tabs. **Settings** manages app preferences and the connected
radio. **Config files** edits a single device profile in memory and works offline.

## Key Components

### 1. `SettingsScreen`
The main entry point for application-wide settings on every platform, in the common `src`. `settingsPlatform` decides which rows the shell serves, and `PlatformSettingsActions` supplies what hands off to the operating system (Android's language and notification screens). It carries the settings search field (`search/`, `SettingsSearchViewModel`), which jumps to a matching setting.

### 2. `RadioConfigViewModel`
Handles reading and writing configuration to the Meshtastic device over the connected transport (BLE, USB, TCP or WebSocket). The config and module screens are listed in `navigation/ConfigRoute.kt` and `navigation/ModuleRoute.kt`, with one `*ConfigItemList` or `*ConfigScreen` per section under `radio/component/`.

### 3. `AboutScreen`
Displays what Meshtastic is, a "Need Hardware?" row, version information, and project links.

### 4. `AcknowledgementsScreen`
Displays the open-source libraries the app is built on, with their licenses.

### 5. `ProfileFilesScreen`

`SettingsRoute.ConfigFiles` opens the editor with its own `ProfileFilesViewModel`. A draft starts
from an imported file, an empty profile or a snapshot of `RadioConfigRepository.deviceProfileFlow`.
The editor never sends configuration commands. The separate `DeviceProfileTransfer` flow in
**Settings → Backup & Restore** reads and writes binary `.cfg` backups and can install a profile.

- `ProfileDocument` reads binary `DeviceProfile` data and JSON. It expands channel URLs into editable
  fields and mirrors LoRa edits when both the radio and the channel set carry those settings.
- `ProfileJson` walks the pinned serializer descriptors to include default values in the export.
  It writes individual channel settings under `channels` and uses `null` for absent values.
- `prepareSave()` validates and encodes the draft before opening the file picker. Only `save(uri)`
  writes the JSON. A failed write keeps the draft available for another attempt.

See [Edit a configuration file](../../docs/en/user/settings-module-admin.md#edit-a-configuration-file) for the user workflow.

## Validation Reference
- See [settings-validation.md](settings-validation.md) for detailed radio/module settings validation rules used by this module.

## Features
- **Channel Configuration**: Manage encryption keys, channel names, and per-channel position precision. On a channel whose key is public, precise location is unavailable and the precision is capped at 15 bits (`Channel.usesPublicKey`, `withOnWirePrecision`).
- **Radio setup** (`radio/setup/`): `RadioSetupScreen`, a guided region, preset, name and nearby-meshes flow (intro, `RegionPage` with a searchable list, `PresetPage`, `NamePage`, `BeaconsPage`, summary). It is bound to the connected node's address and writes only while that node stays connected (`radioSetupCanWrite`). The Connections tab offers it for a node with no region, and **Settings** has a row that reads **Set up radio** until the node has a region and **Edit radio settings** after (`radioSetupRowTitle`).
- **MQTT topic finder** (`MqttTopicFinderSheet`): samples the broker for a minute and lists the root topics in use nearby.
- **Node Database Management**: `CleanNodeDatabaseScreen` removes nodes not heard for a chosen number of days, from the app's database and from the connected node's.
- **Database backup and restore**: `DatabaseBackupViewModel` backs up the app database for the connected device and stages a restore that applies on the next launch.
- **App Preferences**: Theme selection, display units (follow the system, metric, or imperial), and notification settings.
- **Lockdown mode** (`lockdown/`): the passphrase-protected lockdown toggle on the security settings screen.
- **Debug panel** (`debugging/`): the mesh log viewer, with filters, search and export.
- **Device Links** (`DeviceLinkDirectoryScreen`): every imported msh.to link, sorted by short code.

## Testing

Run `./kotlin test -m settings -p jvm` for the module or add `--include-classes='*Profile*Test'`
to focus on profiles. The common `test/` suite includes `ProfileFilesViewModelTest` for JSON,
binary input, validation and the save boundary. `test@jvmIos/` includes `ProfileRowTest` for
field dialogs and masking, and `ProfileRoundTripTest` for the binary Settings workflow.
JVM-specific checks live in `test@jvm/`.


## Dependency Graph

<!--region graph-->
```mermaid
graph TB
  :feature:settings[settings]:::kmp-feature
  :feature:settings -.-> :core:common
  :feature:settings -.-> :core:database
  :feature:settings -.-> :core:domain
  :feature:settings -.-> :core:model
  :feature:settings -.-> :core:navigation
  :feature:settings -.-> :core:network
  :feature:settings -.-> :core:repository
  :feature:settings -.-> :core:resources
  :feature:settings -.-> :core:ui
  :feature:settings -.-> :core:di
  :feature:settings -.-> :core:testing
  :feature:settings -.-> :core:takserver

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
