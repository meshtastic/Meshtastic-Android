# `:core:prefs`

## Overview
The `:core:prefs` module provides a type-safe preferences layer backed by DataStore (multiplatform). On Android, legacy `SharedPreferences` are automatically migrated to DataStore on first access via `SharedPreferencesMigration`.

## Key Components

### 1. DataStore Providers (`CorePrefsBindings`)
Provides one `PrefsStore` singleton per preference domain (analytics, app, map, mesh, radio, UI, etc.), each under its own type (`AnalyticsDataStore`, `AppDataStore`, … in `PrefsDataStores.kt`) rather than a string qualifier. `PrefsDomains` is the one table of domains: each row holds the domain's on-disk name per platform (`PrefsNames`) and its typed adapter, and each platform binds a `PrefsStoreFactory` that opens a row (`AndroidPrefsStoreFactory` with a `SharedPreferencesMigration` from the legacy file, `JvmPrefsStoreFactory` for desktop, `WasmJsPrefsStoreFactory` over `localStorage`). The names are on-disk identities; changing one orphans saved preferences on that platform.

### 2. Specialized Prefs
Each `*PrefsImpl` here implements an interface from `:core:repository`'s `AppPreferences.kt`:
- **`RadioPrefsImpl`**: The last connected device address and name.
- **`UiPrefsImpl`**: UI preferences (for example theme, units override, locale, node sort and filters).
- **`MapPrefsImpl`**: Mapping preferences (for example map style and layer visibility).
- Others for analytics, notifications, mesh, the Local TAK Server (`TakPrefsImpl`), discovery, custom emoji, and AppFunctions.


## Dependency Graph

<!--region graph-->
```mermaid
graph TB
  :core:prefs[prefs]:::kmp-library
  :core:prefs -.-> :core:repository
  :core:prefs -.-> :core:common
  :core:prefs -.-> :core:di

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
