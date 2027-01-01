# `:desktopApp` — Meshtastic Desktop

The Compose Desktop host for the shared KMP module graph. It runs the same `core:*` modules and the same `feature:*` screens and Navigation 3 graphs as the Android app, and adds only what a JVM desktop needs: the window and tray, native notifications, and packaging. Its TCP, serial/USB and BLE radio links come from `core:data` (`DesktopRadioLinks`).

## Quick Start

```shell
# Run the desktop app
./kotlin run -m desktopApp

# Run it with live recomposition on source edits (switches the run to the JetBrains Runtime)
./kotlin run -m desktopApp --compose-hot-reload

# Run tests
./kotlin test -m desktopApp

# Package the executable jar (under build/tasks/_desktopApp_executableJarJvm/)
./kotlin package -m desktopApp -f executable-jar

# Wrap that jar in this OS's native installers
scripts/package-desktop.sh <version> <platform-id> <executable-jar> <out-dir>
```

`scripts/package-desktop.sh` builds the formats of the host it runs on, with a jlinked JetBrains Runtime and jpackage: DMG on macOS, MSI and EXE on Windows, DEB, RPM and an `.AppImage` on Linux. Its header lists the platform ids, the output names and the macOS signing variables; `release.yml` runs it after the package step.

`DesktopBuildConfig` comes from the `desktop-build-config` plugin. CI sets `MESHTASTIC_BUILD_LABEL`, `MESHTASTIC_BUILD_CODE` and `MESHTASTIC_BUILD_CHANNEL` (`dev`, `snapshot` or `release`) together; a local build sets none of them and is a debug build, as is the `dev` channel. `IS_DEBUG=false` turns off debug HTTP logging and turns on the update check.

The packaged app sets no `-Xmx`, so the JVM's default maximum heap applies, a quarter of the machine's RAM; a fixed cap above physical RAM would let the heap outgrow a small board.

## Distribution

Releases ship the installers on [GitHub Releases](https://github.com/meshtastic/Meshtastic-Android/releases). The [Flathub](https://flathub.org/apps/org.meshtastic.MeshtasticDesktop) listing is updated by a PR that each production release opens when `FLATHUB_TOKEN` is set (`RELEASE_PROCESS.md` → Flatpak). `RELEASE_PROCESS.md` covers signing and the store workflows.

A Homebrew cask is rendered from `.github/homebrew/meshtastic-desktop.rb` by the `update-homebrew-cask` job in `promote.yml`, which opens a PR against [meshtastic/homebrew-tap](https://github.com/meshtastic/homebrew-tap) on each production release when `HOMEBREW_TAP_TOKEN` is set. `brew install --cask meshtastic/tap/meshtastic-desktop` works once one of those PRs has merged. The cask is Apple silicon only.

## ProGuard / Minification

The desktop app is not minified: `./kotlin package` makes an unshrunk executable jar, and nothing in the Toolchain build or `scripts/package-desktop.sh` runs ProGuard. `proguard-rules.pro` (desktop-only keep rules for JNA, dbus-java, the MapLibre and Filament FFI bindings, LWJGL, jSerialComm and Vico) and `config/proguard/shared-rules.pro` are not applied to it.

## Architecture

The module depends on the JVM variants of the KMP modules: every `core:*` module except `core:nfc`, `core:barcode`, `core:konsist` and `core:testing`, and every `feature:*` module except `feature:widget` and `feature:xr` (`feature:map-terrain` arrives through `feature:map-maplibre`). The map is `feature:map-maplibre`, shared with the `foss` Android flavor, with exactly one MapLibre native runtime chosen for the build host's architecture.

**Navigation:** Uses the JetBrains multiplatform forks of Navigation 3 (`org.jetbrains.androidx.navigation3:navigation3-ui`) and Lifecycle. `DesktopMainScreen` shows the shared `MeshtasticMainScreen` from `:appShell` with room for the window's bottom edge; `:appShell` assembles the app shell, navigation suite and `MeshtasticNavDisplay`, and its `sharedNavGraph` registers the graphs each feature module exports.

**Coroutines:** Requires `kotlinx-coroutines-swing` for `Dispatchers.Main` on JVM/Desktop. Without it, any code using `lifecycle.coroutineScope` or `Dispatchers.Main` crashes at runtime.

**DI:** `Main.kt` creates `DesktopAppGraph` and stores it in `AppGraphHolder`. The graph aggregates every `AppScope` contribution on the desktop classpath; a desktop binding that replaces a common-source default declares `replaces` on its `@ContributesBinding`.

**UI:** JetBrains Compose for Desktop with Material 3 theming. Desktop is a thin host shell that delegates almost entirely to the shared KMP UI modules. The tray uses Compose's `Tray` on macOS and Windows, and a StatusNotifierItem over D-Bus on Linux (`tray/SniTray.kt`), since AWT's XEmbed tray loses clicks on GNOME and Plasma.

**Notifications:** `DesktopNotificationManager` implements the common `NotificationManager` interface and forwards to a native sender: `UNUserNotificationCenter` on macOS, libnotify on Linux, WinRT toasts on Windows. When native delivery fails it uses Compose `TrayState` notifications. Windows shows a toast only for a registered app ID, which the MSI and EXE installers add (`packaging/windows/os-condition.wxf`, replacing jpackage's file of that name), so a run that is not installed uses the tray. A toast call that takes more than 5 seconds turns toasts off until the app restarts. A clicked toast hands its `Notification.deepLink` to `NotificationClicks`, which `Main.kt` collects to show the window and route the link; the macOS and Linux senders report no clicks. `core:service`'s `DispatchingMeshNotificationManager`, shared with web, turns mesh events into the `Notification`s it receives. macOS requires a consistent bundle ID (`org.meshtastic.MeshtasticDesktop`, set by `scripts/package-desktop.sh`) for proper app attribution.

**Agent MCP server:** A debug build starts a loopback-only MCP server (`mcp/DesktopMcpServer.kt`, streamable HTTP at `http://127.0.0.1:<port>/mcp`) when the `meshtastic.mcp.port` system property names a port: `./kotlin run -m desktopApp --jvm-args=-Dmeshtastic.mcp.port=<port>`. The app itself never reads the environment. It is wired to the radio layer, not the UI, and offers `connection_state`, `connect`, `nodes` and `send_text`, plus `request` (traceroute, telemetry, neighbor info, position, node info or local stats through `RadioController`, reporting the traceroute, MeshLog reply, node DB entry or NAK the app records), `set_config` (`section.field` values sent one whole section at a time through `AdminController`, reporting each `AdminResult` and the config the app then holds; with `dest` set to another node's `!aabbccdd` id it reads each section from that node over remote admin, writes it back and reads it again) and `messages` (message history and delivery status from `PacketRepository`). A build is a debug build unless `MESHTASTIC_BUILD_CHANNEL` is `snapshot` or `release`, so a jar packaged locally still honors the property; the release workflow sets `release`.

**Data directory:** The database, DataStore files, key backups, TAK certificates and lockdown passphrases live in `~/.meshtastic`, or in `MESHTASTIC_DATA_DIR` when set. The default directory is restricted to the current user (`rwx------`) on every start. For an explicit `MESHTASTIC_DATA_DIR` only the app's own subdirectories and the database file are restricted, not the directory you chose. Where the file system has no POSIX permissions the app falls back to `java.io.File` flags and logs one warning if that fails.

**Startup log:** Each launch rewrites `startup.log` in the data directory with the version, the OS, the startup steps reached and the renderer, plus the stack trace of any uncaught exception. When one ends the app, an error dialog names the file. A native crash, such as a graphics driver's, leaves the log ending at the last step reached and a JVM `hs_err_pid*.log` in the working directory, or in `%TEMP%` on Windows when the install directory is not writable. The Windows launcher writes `JPACKAGE_DEBUG=true` output to the console window it was started from, so redirecting it to a file captures nothing. `SKIKO_RENDER_API=SOFTWARE` in the environment starts the app without the GPU.

**Localization:** Desktop exposes a language picker that persists the selected BCP-47 tag in `UiPrefs.locale`. `Main.kt` resolves it against the system locale (`resolveLocale`) and applies it as the JVM default `Locale`.

**Updates:** Release builds outside Flatpak check GitHub's `releases/latest` at startup (`UpdateChecker`) and post a notification when a newer production release exists. Flatpak installs update through Flathub.

## Key Files

| File | Purpose |
|---|---|
| `Main.kt` | App entry point: graph creation, Compose Desktop window and tray, theme and locale application, update check |
| `ui/DesktopMainScreen.kt` | The shared `MeshtasticMainScreen`, padded for the window's bottom edge |
| `notification/NativeNotificationSender.kt` | Native-sender contract, implemented by `MacOSNotificationSender` / `LinuxNotificationSender` / `WindowsToastNotificationSender` |
| `notification/WinRtToastBridge.kt` | The Windows calls behind the toast sender, through `java.lang.foreign` |
| `notification/NotificationClicks.kt` | Clicked native notifications, as the deep links the shell opens |
| `DesktopNotificationManager.kt` | Bridge between repository notifications, the native senders and the Compose `TrayState` fallback |
| `UpdateChecker.kt` | Compares the running version with GitHub's latest production release |
| `tray/` | Linux StatusNotifierItem tray and its D-Bus menu |
| `map/DesktopMapViewProvider.kt` | MapLibre map surfaces, imported map layers and the Site Planner slot |
| `mcp/DesktopMcpServer.kt` | Debug-only loopback MCP server for agents, started from `Main.kt` by `DesktopMcpLifecycle` |
| `di/DesktopAppGraph.kt` | The `@DependencyGraph(AppScope::class)` for the desktop host |
| `di/DesktopAppAccessors.kt` | Graph entry points for `Main.kt`, its composables and the debug MCP server |
| `di/DesktopRuntimeBindings.kt` | Binding container for the native notification senders and the HTTP client the JVM host owns; the service state, message queue and notification dispatch come from `core:service`'s `jvmWasm` source set |
| `di/DesktopStubsBindings.kt` | Binding container for the location and sensor stubs; the analytics, widget, geocoder and network-access stubs come from `core:service`'s `jvmWasm` source set |
| `di/DesktopPlatformBindings.kt`, `di/DesktopAiBindings.kt` | Build config and process lifecycle, and the keyword-only AI and no-op translator bindings; the DataStore instances come from `core:prefs` and `core:datastore` |
| `stub/NoopStubs.kt`, `stub/CompassStubs.kt` | The no-op implementations those bindings use |

## Tests

`src/test/` covers the desktop host itself: DI graph resolution (`DesktopAppGraphTest`), top-level destination parity with Android (`DesktopTopLevelDestinationParityTest`), the native notification senders and the notification managers, the message queue, the Linux tray, locale resolution, the update checker, the HTTP cache and logging. `./kotlin test -m desktopApp` runs them; the shared modules' own tests run under `./kotlin test -p jvm`.
