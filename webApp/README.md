# `:webApp` - Meshtastic Web

The Compose Multiplatform browser host, built with Kotlin/Wasm (`wasmJs`). It runs the same `core:*` modules and feature screens as the Android and desktop apps: connections, messaging, nodes, settings, onboarding, Help & Documentation, Local Mesh Discovery, mPWRD-OS Wi-Fi provisioning over Web Bluetooth, and firmware updates for nRF52 and RP2040 radios over USB (the `.uf2` is saved with the browser's save picker). Firmware over Bluetooth and ESP32 updates are not offered; ESP32 radios update through flasher.meshtastic.org. The map renders through MapLibre GL JS; offline maps and terrain, the camera HUD, radar smoothing, the Site Planner and imported map layers are not offered.

## The web build is opt-in

The wasmJs target and this module exist only when the build is run with `-Pmeshtastic.web=true`. A web build must also turn Isolated Projects off, because KGP's wasm npm resolver configures the root project from each wasmJs project; the build stops with a message saying so if you forget. Every other build keeps Isolated Projects on and has no wasm tasks.

```shell
WEB="-Pmeshtastic.web=true -Dorg.gradle.isolated-projects=false"

# Dev server with live reload, on http://localhost:8080
./gradlew :webApp:wasmJsBrowserDevelopmentRun $WEB

# Static development build in webApp/build/dist/wasmJs/developmentExecutable/
./gradlew :webApp:wasmJsBrowserDevelopmentExecutableDistribution $WEB

# Static production build in webApp/build/dist/wasmJs/productionExecutable/
./gradlew :webApp:wasmJsBrowserDistribution $WEB

# The wasmJs unit tests, in headless Chrome
./gradlew wasmJsBrowserTest $WEB
```

The production build runs Binaryen's `wasm-opt`, which takes several minutes. To check that the production executable links, which is where Kotlin/Wasm IR failures show up, compile it without optimizing: `./gradlew :webApp:compileProductionExecutableKotlinWasmJs $WEB`.

`WebBuildConfig.IS_DEBUG` is false unless you pass `-Pweb.release=false`; the development and production executables link the same compilation.

## Hosting

The distribution directory is a static site: serve it from any web server that sends `.wasm` as `application/wasm`. Each release attaches it as `meshtastic-web-<version>.zip`, and again as `meshtastic-web-<version>.tar` for the meshtasticd packages: every file gzipped on its own, without the Brotli copies, the layout of meshtastic/web's `build.tar`. Unpack it with `tar -xf` then `gzip -dr`.

The project hosts two copies on Vercel, deployed by `.github/actions/vercel-deploy` as prebuilt static output, so no Vercel build runs:

| Site | Source | Workflow |
| --- | --- | --- |
| app.meshtastic.org | the newest production release's zip | `web-stable.yml`, dispatched by a production promotion or by hand with a tag |
| app-snapshot.meshtastic.org | `main`, versioned `<version>-SNAPSHOT` | `web-snapshot.yml`, on every push to `main` |

Each job reads its Vercel token and project ids from its GitHub environment (`web-stable`, `web-snapshot`), and both environments admit only `main`. The two sites are separate origins, so each keeps its own database, settings and paired radios.

For any other host:

- Serve `.wasm` files as `application/wasm`. Browsers refuse to stream-compile a module sent with any other type.
- Compress the wasm: the app's module is about 22 MB raw, 5.4 MB gzipped and 3.7 MB as Brotli. The production distribution carries a `<name>.br` beside each content-hashed module (the 20-hex-digit names), for a server that serves precompressed files, such as nginx's `brotli_static` or node-headless. Serve those hashed names with `Cache-Control: immutable`; revalidate everything else.
- A distribution's `index.html` preloads the wasm modules `webApp.js` names, so they download beside the script. Only the development distribution carries JavaScript source maps.
- Serve it from a secure context, https or `localhost`. The database lives in the Origin Private File System, which browsers offer only to secure contexts; Web Bluetooth and Web Serial need one too.
- One tab at a time holds the database. A second tab waits, and offers to take the database over.
- Some private windows offer no usable OPFS, and the database cannot open there.
- Serve `sw.js` from the same directory as `index.html`; its scope is that directory, so the app works at a site root, under a path, or from node-headless's client directory. It caches the app shell for offline reloads: network first for the app's own page and for `webApp.js` and the other unhashed scripts, so a deploy runs on the next reload, cache first for the content-hashed modules, and stale-while-revalidate for the other shell files. Only a navigation to the app's page, the scope root or `index.html`, is answered; any other page on the origin, such as node-headless's `/signin`, passes by uncached, as do `api/`, `json/` and every other request.

## Installed app

The page is an installable PWA: `manifest.webmanifest` takes its icons from the Android launcher art (`copyPwaIcons`), and `sw.js` shows the notifications, which Android Chrome only shows from a service worker. A notification click focuses the app, or opens it at `?open=<path>`, and goes to the screen Android's notification opens (`NotificationDeepLinks`). The installed icon carries the unread message count through the Badging API. The page asks for persistent storage once the database opens, and again on the next tap if the browser says no, so the OPFS database is not evicted. Emoji draw with Noto Color Emoji's COLRv1 build (`NotoColorEmoji.ttf`, SIL Open Font License in `NotoColorEmoji-OFL.txt`), preloaded as a fallback after the first frame, since Compose on web never sees the browser's fonts. The compass reads `deviceorientationabsolute` on Chrome and `webkitCompassHeading` on Safari, which asks for motion access on the next tap; headings are magnetic, since a browser has no declination model.

## Browser support

Radios connect over Web Bluetooth and Web Serial, which only Chromium-based browsers implement: Chrome, Edge and Opera. Bluetooth works there on Windows, macOS, ChromeOS and Android, and on Linux with Chrome's experimental web platform features flag on; Web Serial works on desktop. Firefox and Safari implement neither. Discovery goes through the browser's device picker rather than a background scan, because Chrome ships the Web Bluetooth scanning API only behind a flag.

Every browser reaches a network radio over firmware's WebSocket phone API (`/api/v1/ws`), which released firmware does not serve yet, the only network transport on web: a browser cannot open raw sockets, so a `tcp` address is refused. A bare host typed in the Network pane connects with `wss` on 443 or 9443, firmware's TLS ports, `ws` on 80, and elsewhere with the page's own scheme; the Network pane refuses port 4403 and a scheme that doesn't fit those ports. A browser fails every WebSocket connect with close code 1006 and keeps the cause from the page, so a failed connect's message is chosen from the URL: for `wss`, accepting the radio's certificate at its `https://host:port` page; for `ws` from an `https` page, allowing Chrome's local network access prompt or switching to `wss`. MQTT through the app, the client proxy, Test connection and Find topics near you, also needs a WebSocket broker: a bare broker address, the default `mqtt.meshtastic.org` included, stops with a message asking for its `wss://` URL.

## Tests

`meshtastic.kmp.web` runs each web module's wasmJs tests in headless Chromium through the Kotlin browser test DSL (Playwright, KT-87082); the Kotlin plugin installs Chromium on the first run. Node.js cannot run them: nearly every module links Compose through `core:model`, and skiko's wasm loader works only in a browser. A module's whole run has a 5-minute budget, with Gradle's 12-minute task timeout behind it. The test page loads npm packages through an import map, which the build extends with a prefix entry per package so subpath imports resolve, and the sqlite worker is copied beside the test bundle with its import made absolute. The page serves no compose resources, so a test that reads a string resource is excluded. A module whose tests cannot pass there sets `meshtasticWeb { browserTests = false }`, and its wasmJs tests only compile. Tests that need a type with no browser equivalent live in `nonWebTest`. This module, and the `wasmJsMain` interop with Web Bluetooth, Web Serial, OPFS, the Permissions API, notifications, the service worker and orientation events, have no automated tests.
