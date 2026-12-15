# Spike plan: every app on the Kotlin Toolchain, no Gradle scripts

Goal: `./kotlin build` produces the fdroid and google APKs, the desktop app and the web app with no Gradle build script
in the repo (the Toolchain still drives AGP through its own generated Gradle project for `android/app`). Local spike
branch only; measure, report proven / not proven / deferred. Base `b5e5b89ff1`, Toolchain 0.15.0, Mac arm64 unless
noted.

## Layout

- `desktopApp` (`jvm/app`) and `webApp` (`wasm-js/app`) are ordinary modules.
- `core/nfc`, `feature/xr` are `kmp/lib` with `platforms: [android]` (no Android res).
- `core/barcode` takes its decoder from the app (`BarcodeAnalyzerFactory`); `core/barcode-zxing` and
  `core/barcode-mlkit` each export `org.meshtastic.core.barcode.analyzer.createBarcodeAnalyzer`, and each app depends on
  one. CameraX returns guava's `ListenableFuture`, which Gradle saw transitively: `guava-android` is `compile-only`.
- `apps/android-foss` and `apps/android-google` are `android/app` modules sharing `android-app.module-template.yaml`.
  Each owns its flavor code, res, tests and manifest overlay (`AndroidManifest.flavor.xml`). What both share
  (`androidApp/src/main`, `feature/widget`) is linked in file by file by `scripts/spike-gen-android-apps.py`, because a
  Toolchain library carries no Android res (KTC-5852), plugins cannot generate Android res, and an app has one res dir.
  The Toolchain follows file links but not directory links: a linked source dir compiles to nothing, silently.
- The widget's sources use the app's `R` (`import org.meshtastic.app.R`).
- `plugins/android-build-config` writes `org.meshtastic.app.BuildConfig` (DEBUG, APPLICATION_ID, FLAVOR, VERSION_CODE,
  VERSION_NAME, MIN_FW_VERSION, ABS_MIN_FW_VERSION, datadogClientToken, datadogApplicationId). versionCode and
  versionName are static in module.yaml (the bridge hands AGP `settings.android.versionCode`) and repeated in the
  plugin settings; AGP's own BuildConfig is not generated, so nothing clashes.
- Debug application ids as Gradle's: `com.geeksville.mesh.<flavor>.debug`.

## Gradle-plugin output, generated without Gradle

`scripts/spike-gen-android-apps.py` writes `locales_config.xml` from `core/resources/composeResources/values-*`, and
for google the Crashlytics values; the AGP bridge applies google-services from `apps/android-google/google-services.json`.
`--check` fails when a generated file is stale. `aboutlibraries.json` (classpath only) comes from
`scripts/aboutlibraries.sh`: each app's resolved runtime dependencies described by their POMs in the Toolchain's Maven
cache, plus `config/aboutlibraries`; CI runs it with `--check`.
`${MAPS_API_KEY}` takes the tracked default: the Toolchain has no manifest placeholders, and the merged manifest is
committed.

## No Gradle in the repo

Every `build.gradle.kts`, `settings.gradle.kts`, `gradle.properties`, the wrapper, `build-logic/` and the catalog's
`[plugins]` are gone; `gradle/libs.versions.toml` stays as `$libs`. `schema-strings` is a `jvm/app`
(`./kotlin run -m schema-strings -- .`). CI workflows, `.github/actions/gradle-setup` and the `gradle-runner` agent
still name Gradle and are not ported.

Lint and detekt run through meshtastic/kmp-toolchain's `lint` and `detekt` plugins, vendored from
[kmp-toolchain#27](https://github.com/meshtastic/kmp-toolchain/pull/27) (detekt 2 with the Compose and ktlint-wrapper
rules, ktfmt then ktlint, the license header) via `code-quality.module-template.yaml`; `.editorconfig` moved from
`config/spotless` to the root, and both apps read `androidApp/detekt-baseline.xml`. Spotless ratcheted from
`origin/main`, so the first `lintFormat` over every file changed 45. Type-resolved detekt is not run.

## Gaps recorded

- Build types: one module builds debug and release alike. Debug overlays are not applied: `fdroidDebug`/`googleDebug`
  res (debug app name and launcher background) and LeakCanary; the automation alias from the debug manifest is folded
  into both apps. `DEBUG` is true unless `MESHTASTIC_BUILD_CHANNEL` is `snapshot` or `release` (all three `MESHTASTIC_BUILD_*` variables are set together, none set is a local debug build). `androidx.compose.ui.test.manifest`, Gradle's
  `debugImplementation`, is a main dependency, so its test activity would ship in a release build.
- versionName keeps Gradle's `<label> (<code>) <flavor>` form and versionCode is git count + offset, both written into the modules by `scripts/stamp-build.sh`; the committed values are a debug snapshot.
- ABI splits and `abiFilters` (the APK carries x86 and x86_64 too), locale filters, `keepDebugSymbols`, fdroid
  `useLegacyPackaging`, the three R8 rule files (release unexercised), signing, baseline profiles, R8 mapping upload.
- appfunctions: KSP's CLI cannot parse the `appfunctions:generateV1Xml` option (a `:` in the key), so `tools/appfunctions-v1-ksp`
  generates the `-v1.xml` asset beside the v2 XML and the schema.
- Robolectric: the Toolchain gives app unit tests neither AGP's merged resources (`test_config.properties`) nor the
  libraries' `R` classes. google: 331 discovered (Gradle 222 + 109), 251 pass, 80 fail. foss: 171 discovered
  (Gradle 62 + 109), 99 pass, 72 fail on resources,
  components or Gradle source paths. A hand-written `test_config.properties` pointing at the debug build's merged
  outputs made it 45 pass, 126 fail (`androidx.glance.appwidget.R$layout` missing), so it was dropped.
- webApp: `generateImportMap` reads npm's `node_modules/.bin` as a module (maplibre-gl-style-spec ships CLIs); delete
  `.bin` once after the first npm install. Gradle's `webpack.config.d` (brotli, source maps) is dropped.
- Compose resources: the Toolchain drops `values-b+sr+Latn` (Serbian Latin) strings from core/resources; docs ship English plus the
  translations that are under 90% English (`scripts/spike-sync-docs-resources.sh` links them).
- Not ported: `screenshot-tests`, `docs-screenshots`, `store-screenshots`, `baselineprofile`, Android Lint,
  type-resolved detekt.

## Checks

- Build: both apps, desktopApp, webApp; app unit tests against Gradle's counts (fdroid 62 + widget 109, google 222 +
  widget 109).
- Runtime: desktop on james-pc (Xvfb, Demo Mode); APKs on a throwaway emulator on james-pc, shut down after.
- APK contents against the Gradle-built APK at the same commit: dex classes, res, compose resources, manifest.
- Gate with no Gradle (Mac, n=1): `./kotlin build -p jvm -p android` and `./kotlin check detekt lint` pass on every module.
  `./kotlin test -p jvm`: 6721 run, 1 fails: `SupportedLocalesTest` (no `values-b+sr+Latn`). `DocBundleLoaderTest`,
  `SettingsFieldAnchorCoverageTest` and `ScannerViewModelTest` pass.
  `./kotlin test -p android`: 6646 run, 845 fail, led by Robolectric not engaging
  (297 `getMainLooper` not mocked, 72 `Uri.parse`), the bundled SQLite (229) and compose resources (110).
