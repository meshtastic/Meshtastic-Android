# Spike: Meshtastic-Android on the Kotlin Toolchain

Branch `spike/kotlin-toolchain`, local only, based on `origin/main` at `b5e5b89ff1`. Kotlin Toolchain 0.15.0, run on
macOS (arm64) only, each run once (n=1). The Gradle build is left in place; the Gradle baseline is main CI's JUnit XML at
the same commit (run 49125007286). Not for merging: it moves source files and carries spike-only workarounds.

## What is on the Toolchain

- 32 KMP modules (18 in `core/`, 13 in `feature/`, plus `appShell`) and `desktopApp`, from `project.yaml`.
- Templates replace the convention plugins: `kmp-library`, `kmp-compose`, `kmp-feature`, `metro`, `room`.
- Metro (`dev.zacsweers.metro.compiler`) and Mokkery (`dev.mokkery`, `stubs.allowConcreteClassInstantiation`) run
  through `settings.kotlin.compilerPlugins`; Room through `settings.kotlin.ksp`.
- Two local plugins: `supported-locales` (core/resources' `SupportedLocales.kt`) and `desktop-build-config`
  (`DesktopBuildConfig`, same versionCode formula: offset + `git rev-list --count HEAD`).
- `scripts/spike-sync-docs-resources.sh` runs before a build: a plugin cannot generate compose resources.
- Module drafts came from a translator over each `build.gradle.kts`; source sets moved with `git mv`.

## Results

| Check | Result |
| --- | --- |
| jvm compile, 32 modules + desktopApp | pass |
| iosSimulatorArm64 compile | 29 main and 28 test compiles passed before the run stopped on the wasm crash below; no iOS test ran (the CI baseline file has none either) |
| wasmJs compile | 29 main and 25 test compiles passed, then the `map-maplibre` wasm test-app task crashed (below); no wasm test ran; Gradle's wasm browser tests have no counterpart here |
| android compile, 32 modules | pass, with two workarounds (below) |
| jvm tests | every module runs exactly Gradle's count (30 of 30 modules, 6545 tests); 18 fail after desktopApp's Mokkery was wired (105/105), each named below |
| android host tests | in the 22 modules Gradle runs them for, exactly Gradle's count (4526); 17 of those modules all green; 274 failures: 232 bundled SQLite natives (database 212, data 20), 31 compose resources missing at runtime (service 25, connections 6), 11 others. The Toolchain also runs 1518 Android host tests in 6 modules Gradle skips (406 fail, 392 of them "not mocked") |
| androidApp | not attempted (below) |

### Hard blockers

- **Android resources in a `kmp/lib`** are never processed: no `R` for `core/resources` (KTC-5852, open, no fix
  version; KTC-5999 closed as its duplicate). `core/service` reads `R.drawable`/`R.raw` from it; the spike stubs those
  two ids (spike-only commit). The `core/resources` AAR holds a manifest, `assets/` and `libs/`, no `res/` or `R.txt`.
These two are read from upstream issues and the build files, not measured.

- **Product flavors.** 72 of androidApp's Kotlin files live in `src/google`, 17 in `src/fdroid`, 16 in `src/main`;
  `core/barcode` is flavored too. The Toolchain's route is one `android/app` per flavor over a shared library.
- **androidApp's Gradle-only plugins and variant API**: Crashlytics, Datadog, secrets, baseline profiles,
  AboutLibraries, `buildConfigField` (7 files read `BuildConfig`), `manifestPlaceholders`, ABI splits, locale filters,
  per-variant applicationId and a per-variant generated `locales_config.xml`.

### Found here, not filed upstream yet

- The Toolchain's compose-resources generator rejects `values-b+sr+Latn` ("unknown qualifier: 'b+sr+Latn'"), which the
  Compose Gradle plugin accepts (CMP-4449). The spike parks that directory (separate commit); `SupportedLocalesTest`
  then fails on `sr-Latn`.
- The wasmJs test-app task of `map-maplibre` crashes in `generateImportMap` with "Module .bin not found": the
  Toolchain's own `npmInstall` leaves `node_modules/.bin`, which it then reads as a module.

### Smaller gaps, each worked around or noted

- Dependency excludes have no equivalent (KTC-923): `feature/node` excludes a desktop artifact from sceneview. Not excluded in the spike.
- No npm dependencies: the web app's scripts that no klib brings (sqlite worker, `jsqr`, maplibre-gl, pbf,
  point-geometry) are vendored under `webApp/resources/lib` by `scripts/vendor-web-assets.sh`; `scripts/web-smoke.sh`
  loads the built site in headless Chrome.
- Guava's `listenablefuture:9999.0-empty` is not swapped for Guava on `feature/map`'s Android compile classpath as
  Gradle does (mechanism not checked; main declares no Guava); the spike adds `guava` there.
- Compose `Res` packages default differently: `core/ui` and `feature/docs` pin Gradle's
  `meshtasticandroid.<module>.generated.resources`.
- `kotlinx-serialization` and `kotlin("test")` need explicit catalog entries; `serialization.format` is deprecated.
- No Compose stability config file setting; no `androidResources.enable`; no per-module opt-out of Android host tests
  (the Toolchain runs them in 6 modules Gradle does not: coverage, docs, messaging, navigation, settings, ui).
- Android unit-test options have no Toolchain setting: Gradle sets `withHostTest { isIncludeAndroidResources = true }`
  (service, connections) and `isReturnDefaultValues`. Inferred cause of the ~30 "Missing resource" failures (the
  error says "Android context is not initialized"; the AAR does carry the compose resources) and of the 392
  "not mocked" failures in the 6 extra modules.
- Android host tests need `junit: junit-4` (Robolectric's `@RunWith`) and Gradle's test JVM flags, set in the template.
- Bundled SQLite in Android host tests: the test classpath lists `sqlite-bundled-android` (entry 25) before
  `sqlite-bundled-jvm` (entry 106), so the Android loader wins and finds no `sqliteJni`. The YAML mirrors Gradle's
  dependencies; main relies on Gradle's classpath order, and no Toolchain setting for it was found (not checked exhaustively).
- `core/ui`'s jvm jar packs no compose resources (`files/emoji-data.json` is in `core/ui/composeResources`;
  `docs-jvm.jar` packs 96, `resources` 392). The tests pass because the ViewModel swallows the missing file.
  Undiagnosed.
- `connections`' `ScannerViewModelTest` ("uncaught exceptions before the test started", jvm) is unexplained.
- Translator TODOs left: `androidDeviceTest` deps (7, no Toolchain device tests) and wasm
  `browserTestExclusions` (9 modules).
- Layout-bound tests fail by design after the move: `core/konsist` (12) and `feature/settings`'
  `SettingsFieldAnchorCoverageTest` (2) scan `src/commonMain/kotlin`.
- `feature/docs`' translation-threshold filter is not ported (1 test).
- `connections`' `StringLookupMainThreadTest` samples the first 64 of `Res.allStringResources`; the Toolchain chunks
  accessors differently, so (inferred) the sample includes `discovery_stat_selected`, which exists only in `values-fr` on main.
  That orphan string is a repo bug either way.
- desktopApp: no jpackage installers (DMG/MSI/deb), ProGuard, signing or notarization; `./kotlin package` makes an
  executable jar. Hot reload, detekt, spotless, Kover, Dokka and AboutLibraries not wired in the spike.
- Not attempted: `schema-strings`, `docs-screenshots`, `screenshot-tests`, `store-screenshots`, `baselineprofile`,
  `webApp`, and the Android-only `core/barcode`, `core/nfc`, `feature/widget`, `feature/xr`.
