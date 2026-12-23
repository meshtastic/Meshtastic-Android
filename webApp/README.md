# `:webApp` - Meshtastic Web

The Compose Multiplatform browser host, built with Kotlin/Wasm (`wasmJs`). It runs the same `core:*` modules and feature screens as the Android and desktop apps: connections, messaging, nodes, settings, onboarding, Help & Documentation, Local Mesh Discovery, mPWRD-OS Wi-Fi provisioning over Web Bluetooth, and firmware updates for nRF52 and RP2040 radios over USB (the `.uf2` is saved with the browser's save picker). Firmware over Bluetooth and ESP32 updates are not offered; ESP32 radios update through flasher.meshtastic.org. The map renders through MapLibre's engine compiled to WebAssembly, over WebGL2, with the Site Planner (over online terrain) and imported `.kml` and GeoJSON layers, which last for the tab's session; offline maps and terrain, `.kmz` layers, the camera HUD and radar smoothing are not offered.

## Building

`webApp` is a `wasm-js/app` product of the Kotlin Toolchain. `scripts/build-web.sh` is the one way every path builds it: the Toolchain build, a retry past the npm `.bin` failure (`scripts/kotlin-wasm.sh`), MapLibre's WebAssembly engine (`scripts/unpack-web-map-engine.sh`), the merge of `webApp/import-map.json` into the site's import map (`scripts/merge-web-import-map.py`), the `skiko.mjs` patch without which Safari 27.2 draws a blank page (`scripts/patch-skiko-safari.py`), and for a release build Binaryen's `wasm-opt`.

```shell
# Release site (Linux x64: the Binaryen download), in build/tasks/_webApp_buildWasmJsAppWasmJsRelease
scripts/build-web.sh

# Debug site, in build/tasks/_webApp_buildWasmJsAppWasmJsDebug
scripts/build-web.sh --debug

# Serve the built site in headless Chrome and check it starts (scripts/web-smoke.sh)
scripts/web-smoke.sh

# The wasmJs unit tests, in headless Chromium
scripts/kotlin-wasm.sh test -p wasmJs
```

`./kotlin build -m webApp -p wasmJs` alone builds the site too, but a fresh tree fails once on `Module .bin not found` (the Toolchain's `generateImportMap` reads npm's `node_modules/.bin` as a module) and leaves out MapLibre's engine and its import map entry, so the page doesn't load, and the Safari patch. The two wrapper scripts cover both.

`WebBuildConfig.IS_DEBUG` is true for a local build and for the `dev` channel only: CI sets `MESHTASTIC_BUILD_LABEL`, `MESHTASTIC_BUILD_CODE` and `MESHTASTIC_BUILD_CHANNEL` (`snapshot` or `release`) together, and a partial set fails the build.

### Scripts the Toolchain does not bring

The Toolchain copies the npm packages a klib declares into `vendors/` and writes their import map, but it does not unpack npm packages a klib embeds. The sqlite-wasm module and its worker, and `jsQR`, are vendored under `resources/lib` by `scripts/vendor-web-assets.sh` (pinned and checksummed; `--check` in CI). MapLibre's engine, about 9 MB of wasm inside a `maplibre-native-ffi` klib, is not committed: `scripts/unpack-web-map-engine.sh` puts it in the site as `lib/maplibre-native`, at the version the catalog's `maplibre-compose` names. `webApp/import-map.json` names its bare specifier, and the build merges it into the Toolchain's map, so `index.html` carries one import map and browsers before Chrome 133, Safari 18.4 and Firefox 135 resolve it too. `core/database/testResources/lib/sqlite-wasm` is the same worker for that module's wasmJs tests.

## Hosting

The distribution directory is a static site: serve it from any web server that sends `.wasm` as `application/wasm`. Each release attaches it as `meshtastic-web-<version>.zip`, and again as `meshtastic-web-<version>.tar` for the meshtasticd packages: every file gzipped on its own, the layout of meshtastic/web's `build.tar`. Unpack it with `tar -xf` then `gzip -dr`.

The project hosts two copies on Vercel, deployed by `.github/actions/vercel-deploy` as prebuilt static output, so no Vercel build runs:

| Site | Source | Workflow |
| --- | --- | --- |
| app.meshtastic.org | the newest production release's zip | `web-stable.yml`, dispatched by a production promotion or by hand with a tag |
| app-snapshot.meshtastic.org | `main`, versioned `<version>-SNAPSHOT` | `web-snapshot.yml`, on every push to `main` |

Each job reads its Vercel token and project ids from its GitHub environment (`web-stable`, `web-snapshot`), and both environments admit only `main`. The two sites are separate origins, so each keeps its own database, settings and paired radios.

For any other host:

- Serve `.wasm` files as `application/wasm`. Browsers refuse to stream-compile a module sent with any other type.
- Compress the wasm: the app's module is about 22 MB raw and 5.4 MB gzipped. The distribution carries no precompressed copies and no content-hashed names, so revalidate every file.
- Serve it from a secure context, https or `localhost`. The database lives in the Origin Private File System, which browsers offer only to secure contexts; Web Bluetooth and Web Serial need one too.
- One tab at a time holds the database. A second tab waits, and offers to take the database over.
- The database keeps a write-ahead log, `-wal`, in the pool beside it. A page that closes or reloads leaves the log for the next one, so code that copies or replaces the database file goes through `worker.js`, which writes the log back or deletes it first.
- Some private windows offer no usable OPFS, and the database cannot open there.
- Serve `sw.js` from the same directory as `index.html`; its scope is that directory, so the app works at a site root, under a path, or from node-headless's client directory. It caches the app shell for offline reloads: network first for the app's own page, the scripts and the wasm modules, which keep their names across deploys, so a deploy runs on the next reload, and stale-while-revalidate for the other shell files. Only a navigation to the app's page, the scope root or `index.html`, is answered; any other page on the origin, such as node-headless's `/signin`, passes by uncached, as do `api/`, `json/` and every other request.

## Installed app

The page is an installable PWA: `manifest.webmanifest` takes its icons from the Android launcher art (`copyPwaIcons`), and `sw.js` shows the notifications, which Android Chrome only shows from a service worker. A notification click focuses the app, or opens it at `?open=<path>`, and goes to the screen Android's notification opens (`NotificationDeepLinks`). The installed icon carries the unread message count through the Badging API. The page asks for persistent storage once the database opens, and again on the next tap if the browser says no, so the OPFS database is not evicted. Emoji draw with Noto Color Emoji's COLRv1 build (`NotoColorEmoji.ttf`, SIL Open Font License in `NotoColorEmoji-OFL.txt`), preloaded as a fallback after the first frame, since Compose on web never sees the browser's fonts. The compass reads `deviceorientationabsolute` on Chrome and `webkitCompassHeading` on Safari, which asks for motion access on the next tap; headings are magnetic, since a browser has no declination model.

## Browser support

Radios connect over Web Bluetooth and Web Serial, which only Chromium-based browsers implement: Chrome, Edge and Opera. Bluetooth works there on Windows, macOS, ChromeOS and Android, and on Linux with Chrome's experimental web platform features flag on; Web Serial works on desktop. Firefox and Safari implement neither. Discovery goes through the browser's device picker rather than a background scan, because Chrome ships the Web Bluetooth scanning API only behind a flag.

Every browser reaches a network radio over firmware's WebSocket phone API (`/api/v1/ws`), which released firmware does not serve yet, the only network transport on web: a browser cannot open raw sockets, so a `tcp` address is refused. A bare host typed in the Network pane connects with `wss` on 443 or 9443, firmware's TLS ports, `ws` on 80, and elsewhere with the page's own scheme; the Network pane refuses port 4403 and a scheme that doesn't fit those ports. A browser fails every WebSocket connect with close code 1006 and keeps the cause from the page, so a failed connect's message is chosen from the URL: for `wss`, accepting the radio's certificate at its `https://host:port` page; for `ws` from an `https` page, allowing Chrome's local network access prompt or switching to `wss`. MQTT through the app, the client proxy, Test connection and Find topics near you, also needs a WebSocket broker: a bare broker address, the default `mqtt.meshtastic.org` included, stops with a message asking for its `wss://` URL.

## Tests

`./kotlin test -p wasmJs` builds a test app per module and runs it in headless Chromium through Playwright; the Toolchain installs Chromium on the first run. Node.js cannot run them: nearly every module links Compose through `core:model`, and skiko's wasm loader works only in a browser. The runner serves a module's own `resources` and `testResources`, the compose resources of its dependencies and the npm packages its klibs declare, and nothing else, and it stops a module's whole run at 30 seconds.

- A module whose tests open the database carries `testResources/lib/sqlite-wasm` (`core/database`, `core/data`), the worker `scripts/vendor-web-assets.sh` keeps equal to `webApp`'s.
- A test that cannot pass in a browser lives in a `test@nonWeb` fragment (`jvm`, `android`, `iosSimulatorArm64`) or, where it needs a type android has no counterpart for, `test@jvmIos`. The reasons: a string resource is read asynchronously and the test page serves no compose resources (`core/ui`, `feature/messaging`, `feature/docs`, `MeshServiceOrchestratorLocalNetworkTest`, `ScannerViewModelStartupFailureTest`); the BLE update paths are not offered in a browser (`FirmwareUpdateViewModelBleTest`); kotlinx-datetime has no IANA zones there (`DatabaseBackupTimeZoneTest`); Wasm prints `1.0` as `1` (`DistanceExtensionsRenderingTest`); and `feature/settings` tests, which Gradle only compiled for wasm.
- `feature/map-maplibre`'s tests are `nonWeb` too: the Toolchain's test page has no hook for the import map entry MapLibre's engine needs, so the page fails to load.
- `feature/node` tests run in the browser; this module, and the `wasmJsMain` interop with Web Bluetooth, Web Serial, OPFS, the Permissions API, notifications, the service worker and orientation events, have no automated tests of their own beyond `scripts/web-smoke.sh`.
