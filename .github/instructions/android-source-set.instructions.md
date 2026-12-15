---
applyTo: "**/src@android/**/*.kt"
---

# Android Source-Set Rules

- This is `src@android` — Android framework imports (`android.*`, `java.*`) are allowed here.
- Do NOT put business logic here. Business logic belongs in the module's common `src`.
- If you find identical pure-Kotlin logic in both `src@android` and `src@jvm`, extract it to `src`, or to a `src@jvmAndroid` tree declared under `aliases:` in the module's `module.yaml` when it needs the JVM.
- Use `expect`/`actual` only for small platform primitives. Prefer interfaces + DI.
- Keep `expect` declarations and their shared helpers in differently named files within a package (e.g. `LogExporter.kt` / `LogFormatter.kt`) to avoid JVM duplicate class errors.
