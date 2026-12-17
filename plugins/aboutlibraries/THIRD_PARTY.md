# Third-party code

`src/SpdxLicense.kt` is adapted from AboutLibraries 15.3.0
(`plugin-build/plugin/src/main/kotlin/com/mikepenz/aboutlibraries/plugin/mapping/SpdxLicense.kt`, Copyright Mike Penz),
and `src/License.kt`, `src/Config.kt` and `src/Generator.kt` adapt that release's `mapping/License.kt`,
`util/LibraryUtil.kt` and `util/LibraryPostProcessor.kt` to the Toolchain, so the output matches what its Gradle plugin
wrote. They're under the Apache License 2.0 in `LICENSE-APACHE-2.0`, and each says so in its header.

The rest of this plugin is GPL-3.0-or-later.
