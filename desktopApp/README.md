# `:desktopApp` — Meshtastic Desktop

The Compose Desktop host for the shared KMP module graph. It runs the same `core:*` modules and the same `feature:*` screens and Navigation 3 graphs as the Android app, and adds only what a JVM desktop needs: the window and tray, native notifications, and packaging. Its TCP, serial/USB and BLE radio links come from `core:data` (`DesktopRadioLinks`).

## Quick Start

```shell
# Run the desktop app
./gradlew :desktopApp:run

# Run it with live recomposition on source edits (needs the JetBrains Runtime the toolchain pins)
./gradlew :desktopApp:hotRun

# Run tests
./gradlew :desktopApp:test

# Package native distribution for this OS, debug (no ProGuard)
./gradlew :desktopApp:packageDistributionForCurrentOS

# Package native distribution for this OS, release (ProGuard)
./gradlew :desktopApp:packageReleaseDistributionForCurrentOS -Pdesktop.release=true
```

Packaging builds the formats of the host it runs on: DMG on macOS, MSI and EXE on Windows, DEB, RPM and a jpackage app-image on Linux. CI wraps that app-image into a real `.AppImage` with `scripts/build-appimage.sh`. A release build (`-Pdesktop.release=true`) sets `IS_DEBUG=false`, which turns off debug HTTP logging and turns on the update check.

The packaged app sets no `-Xmx`, so the JVM's default maximum heap applies, a quarter of the machine's RAM; a fixed cap above physical RAM would let the heap outgrow a small board. The `.deb` gets `Recommends: fonts-noto-color-emoji` in `RewriteDebDependencyNames`, because a minimal desktop has no color emoji font and draws emoji as boxes.

## Distribution

Releases ship the installers on [GitHub Releases](https://github.com/meshtastic/Meshtastic-Android/releases) and a Flatpak on [Flathub](https://flathub.org/apps/org.meshtastic.MeshtasticDesktop). `RELEASE_PROCESS.md` covers signing and the store workflows.

A Homebrew cask is rendered from `.github/homebrew/meshtastic-desktop.rb` by the `update-homebrew-cask` job in `promote.yml`, which opens a PR against [meshtastic/homebrew-tap](https://github.com/meshtastic/homebrew-tap) on each production release when `HOMEBREW_TAP_TOKEN` is set. `brew install --cask meshtastic/tap/meshtastic-desktop` works once one of those PRs has merged. The cask is Apple silicon only.

## ProGuard / Minification

Release builds run ProGuard 7.9.1 to shrink the app. Obfuscation is off (`obfuscate.set(false)`), and `-dontoptimize` in `proguard-rules.pro` turns the optimizer off as well, overriding `optimize.set(true)` in `build.gradle.kts`, because the Compose Multiplatform consumer rules carry `-assumenosideeffects` directives the optimizer would act on.

**Configuration:**
- `config/proguard/shared-rules.pro`: keep rules shared with the Android R8 build, for Compose Multiplatform resources, Metro ViewModel keys, kotlinx coroutines, serialization and datetime, Ktor, DataStore, Wire, the bundled SQLite driver and Room KMP (`androidx.room3`). Compose Desktop's ProGuard task does not read the `META-INF/proguard/*.pro` consumer rules inside dependency jars, so they are inlined here.
- `proguard-rules.pro`: desktop-only rules, for JNA (libnotify and Kable's btleplug bindings), dbus-java for the Linux tray, the MapLibre and Filament FFI bindings, LWJGL, jSerialComm and Vico.

**Troubleshooting ProGuard issues:**
- If the release build crashes at runtime with `ClassNotFoundException` or `NoSuchMethodError`, a library is loading classes via reflection that ProGuard stripped. Add a `-keep` rule to `config/proguard/shared-rules.pro` when the library is on both targets, or to `proguard-rules.pro` when it is desktop-only.
- To debug which classes ProGuard removes, temporarily add `-printusage <file>` to the rules file; `-printseeds <file>` lists what the keep rules matched.
- Run `./gradlew :desktopApp:runRelease` for a quick smoke-test of the minified app before packaging.

## Architecture

The module depends on the JVM variants of the KMP modules: every `core:*` module except `core:nfc`, `core:barcode`, `core:konsist` and `core:testing`, and every `feature:*` module except `feature:widget` (`feature:map-terrain` arrives through `feature:map-maplibre`). The map is `feature:map-maplibre`, shared with the `fdroid` Android flavor, with exactly one MapLibre native runtime chosen for the build host's architecture.

**Navigation:** Uses the JetBrains multiplatform forks of Navigation 3 (`org.jetbrains.androidx.navigation3:navigation3-ui`) and Lifecycle. `DesktopMainScreen` shows the shared `MeshtasticMainScreen` from `:appShell` with room for the window's bottom edge; `:appShell` assembles the app shell, navigation suite and `MeshtasticNavDisplay`, and its `sharedNavGraph` registers the graphs each feature module exports.

**Coroutines:** Requires `kotlinx-coroutines-swing` for `Dispatchers.Main` on JVM/Desktop. Without it, any code using `lifecycle.coroutineScope` or `Dispatchers.Main` crashes at runtime.

**DI:** `Main.kt` creates `DesktopAppGraph` and stores it in `AppGraphHolder`. The graph aggregates every `AppScope` contribution on the desktop classpath; a desktop binding that replaces a `commonMain` default declares `replaces` on its `@ContributesBinding`.

**UI:** JetBrains Compose for Desktop with Material 3 theming. Desktop is a thin host shell that delegates almost entirely to the shared KMP UI modules. The tray uses Compose's `Tray` on macOS and Windows, and a StatusNotifierItem over D-Bus on Linux (`tray/SniTray.kt`), since AWT's XEmbed tray loses clicks on GNOME and Plasma.

**Notifications:** `DesktopNotificationManager` implements the common `NotificationManager` interface and forwards to a native sender: `UNUserNotificationCenter` on macOS, libnotify on Linux, a PowerShell toast on Windows. It falls back to Compose `TrayState` notifications when native delivery fails. `core:service`'s `DispatchingMeshNotificationManager`, shared with web, turns mesh events into the `Notification`s it receives. macOS requires a consistent `bundleID` (configured in `build.gradle.kts`) for proper app attribution.

**Agent MCP server:** A debug build starts a loopback-only MCP server (`mcp/DesktopMcpServer.kt`, streamable HTTP at `http://127.0.0.1:<port>/mcp`) when the `meshtastic.mcp.port` system property names a port. `:desktopApp:run` and `:desktopApp:hotRun` copy `MESHTASTIC_MCP_PORT` from the environment into that property; the app itself never reads the environment. It is wired to the radio layer, not the UI, and offers `connection_state`, `connect`, `nodes` and `send_text`, plus `request` (traceroute, telemetry, neighbor info, position, node info or local stats through `RadioController`, reporting the traceroute, MeshLog reply, node DB entry or NAK the app records), `set_config` (`section.field` values sent one whole section at a time through `AdminController`, reporting each `AdminResult` and the config the app then holds; with `dest` set to another node's `!aabbccdd` id it reads each section from that node over remote admin, writes it back and reads it again) and `messages` (message history and delivery status from `PacketRepository`). A build is a debug build unless `-Pdesktop.release=true` is passed, so a packaged build made without the flag still honors the property; the release workflow passes the flag.

**Data directory:** The database, DataStore files, key backups, TAK certificates and lockdown passphrases live in `~/.meshtastic`, or in `MESHTASTIC_DATA_DIR` when set. The default directory is restricted to the current user (`rwx------`) on every start. For an explicit `MESHTASTIC_DATA_DIR` only the app's own subdirectories and the database file are restricted, not the directory you chose. Where the file system has no POSIX permissions the app falls back to `java.io.File` flags and logs one warning if that fails.

**Localization:** Desktop exposes a language picker that persists the selected BCP-47 tag in `UiPrefs.locale`. `Main.kt` resolves it against the system locale (`resolveLocale`) and applies it as the JVM default `Locale`.

**Updates:** Release builds outside Flatpak check GitHub's `releases/latest` at startup (`UpdateChecker`) and post a notification when a newer production release exists. Flatpak installs update through Flathub.

## Key Files

| File | Purpose |
|---|---|
| `Main.kt` | App entry point: graph creation, Compose Desktop window and tray, theme and locale application, update check |
| `ui/DesktopMainScreen.kt` | The shared `MeshtasticMainScreen`, padded for the window's bottom edge |
| `notification/NativeNotificationSender.kt` | Native-sender contract, implemented by `MacOSNotificationSender` / `WindowsNotificationSender` / `LinuxNotificationSender` |
| `DesktopNotificationManager.kt` | Bridge between repository notifications, the native senders and the Compose `TrayState` fallback |
| `UpdateChecker.kt` | Compares the running version with GitHub's latest production release |
| `tray/` | Linux StatusNotifierItem tray and its D-Bus menu |
| `map/DesktopMapViewProvider.kt` | MapLibre map surfaces, imported map layers and the Site Planner slot |
| `mcp/DesktopMcpServer.kt` | Debug-only loopback MCP server for agents, started from `Main.kt` by `DesktopMcpLifecycle` |
| `di/DesktopAppGraph.kt` | The `@DependencyGraph(AppScope::class)` for the desktop host |
| `di/DesktopAppAccessors.kt` | Graph entry points for `Main.kt`, its composables and the debug MCP server |
| `di/DesktopRuntimeBindings.kt` | Binding container for the radio stack, notifications and networking the JVM host owns |
| `di/DesktopStubsBindings.kt` | Binding container for interfaces whose only real implementation needs Android APIs |
| `di/DesktopPlatformBindings.kt`, `di/DesktopPreferencesDataStoreBindings.kt`, `di/DesktopProtoDataStoreBindings.kt`, `di/DesktopAiBindings.kt` | Build config and process lifecycle, the DataStore instances, and the keyword-only AI and no-op translator bindings |
| `stub/NoopStubs.kt`, `stub/CompassStubs.kt` | The no-op implementations those bindings use |

## Tests

`src/test/` covers the desktop host itself: DI graph resolution (`DesktopAppGraphTest`), top-level destination parity with Android (`DesktopTopLevelDestinationParityTest`), the native notification senders and the notification managers, the message queue, the Linux tray, locale resolution, the update checker, the HTTP cache and logging. The shared modules' own tests run under `allTests`.
