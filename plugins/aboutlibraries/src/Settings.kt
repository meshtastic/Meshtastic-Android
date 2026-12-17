// SPDX-License-Identifier: GPL-3.0-or-later
package org.meshtastic.toolchain.aboutlibraries

import org.jetbrains.amper.plugins.Configurable

@Configurable
interface Settings {
    /** The platform whose runtime dependencies the list names, as `./kotlin show dependencies -p` takes it. */
    val platform: String get() = "jvm"

    /** The generated file, relative to the module. */
    val outputFile: String get() = "resources/aboutlibraries.json"

    /** Library and license definitions (JSON files in `libraries` and `licenses`), relative to the project root. */
    val configDir: String? get() = null

    /** Where a POM missing from the cache is fetched from, in order, after `KOTLIN_DEFAULT_MAVEN_CENTRAL_URL` when set. */
    val repositories: List<String>
        get() = listOf("https://repo.maven.apache.org/maven2", "https://dl.google.com/dl/android/maven2")
}
