---
applyTo: "plugins/**,**/module.yaml,*.module-template.yaml,project.yaml"
---

# Kotlin Toolchain Build Rules

- The build is the Kotlin Toolchain (`./kotlin`); there is no Gradle build script. `project.yaml` lists the modules and the local plugins; each module has a `module.yaml`.
- Settings two or more modules share go in a root `*.module-template.yaml`, applied under `apply:`, not copied into each `module.yaml`.
- Check `gradle/libs.versions.toml` for version catalog aliases before adding new ones; a module file reads them as `$libs.<alias>`.
- Local plugins live in `plugins/<id>/`: a `jvm/amper-plugin` module (`pluginInfo.id`, `settingsClass`), a `plugin.yaml` that declares its tasks and generated sources, and the task actions under `src/`. A new plugin is listed under `plugins:` in `project.yaml` and enabled per module under `plugins:` in `module.yaml`.
- Source trees are `src`, `test`, `src@<platform>` and `test@<platform>`; a shared tree such as `src@jvmAndroid` or `src@nonWeb` needs its alias declared under `aliases:` in the module's `module.yaml`.
