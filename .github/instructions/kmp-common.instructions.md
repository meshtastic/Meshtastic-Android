---
applyTo: "appShell/src/**/*.kt,core/*/src/**/*.kt,core/*/test/**/*.kt,feature/*/src/**/*.kt,feature/*/test/**/*.kt"
---

# KMP Common Source Rules

These apply to a multiplatform module's common `src` and `test` trees, which compile for every platform in its `module.yaml`. They do not apply to modules whose `platforms:` is `[android]` (`core/barcode`, `core/barcode-mlkit`, `core/barcode-zxing`, `core/nfc`, `feature/xr`) or to `feature/widget`, which keeps the Android `src/main` layout.

- NEVER import `java.*` or `android.*` in a common `src` or `test` tree.
- Use `org.meshtastic.core.common.util.ioDispatcher` instead of `Dispatchers.IO`.
- Use Okio (`BufferedSource`/`BufferedSink`) instead of `java.io.*`.
- Use `kotlinx.coroutines.sync.Mutex` instead of `java.util.concurrent.locks.*`.
- Use `atomicfu` or Mutex-guarded `mutableMapOf()` instead of `ConcurrentHashMap`.
- Use `jetbrains-*` catalog aliases for lifecycle/navigation dependencies. An `androidx-*` alias is allowed only where AndroidX publishes the artifact as KMP itself: `androidx-navigation3-runtime`, DataStore, Room, SQLite bundled and Paging.
- Use `compose-multiplatform-*` catalog aliases for CMP dependencies.
- Never use plain `androidx.compose` dependencies in a module's common `dependencies:`.
- Strings: use `stringResource(Res.string.key)` from `core:resources`. No hardcoded strings.
- CMP `stringResource` only supports `%N$s` and `%N$d` — pre-format floats with `NumberFormatter.format()`.
- Use `MetricFormatter` from `core:common` for display strings (temperature, voltage, percent, signal). Avoid scattered `formatString("%.1f°C", val)` calls.
- Check `gradle/libs.versions.toml` before adding dependencies.
- Use `safeCatching {}` from `core:common` instead of `runCatching {}` in coroutine/suspend contexts. Keep `runCatching` only in cleanup/teardown code.
- Use `kotlinx.coroutines.CancellationException`, not `kotlin.coroutines.cancellation.CancellationException`.
