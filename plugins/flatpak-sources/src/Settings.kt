// SPDX-License-Identifier: GPL-3.0-or-later
package org.meshtastic.toolchain.flatpak

import org.jetbrains.amper.plugins.Configurable

@Configurable
interface Settings {
    /** Maven repositories in the order the project resolves from; an artifact maps to the first that serves it. */
    val repositories: List<String>
        get() = listOf(
            "https://repo1.maven.org/maven2",
            "https://dl.google.com/dl/android/maven2",
            "https://packages.jetbrains.team/maven/p/cmp/dev",
            "https://packages.jetbrains.team/maven/p/amper/amper",
        )

    /** Output file, relative to the project root. The snippet is written next to it as `<name>.env.sh`. */
    val outputFile: String get() = "build/flatpak-sources.json"

    /** Directory that holds the two caches, relative to the flatpak-builder module's source directory. */
    val destPrefix: String get() = "toolchain-cache"

    /** Artifact file-name suffixes left out; none by default, since the Toolchain reads kotlin-stdlib's `-sources.jar`. */
    val excludeSuffixes: List<String> get() = emptyList()

    /** The JDK the sandbox build runs with, exported as `JAVA_HOME`; the default is the Flatpak SDK extension for JDK 25. */
    val javaHome: String get() = "/usr/lib/sdk/openjdk25/jvm/openjdk-25"

    /** When false every artifact maps to the first repository without asking it; use only for a dry look. */
    val probe: Boolean get() = true

    /** Concurrent repository probes. */
    val concurrency: Int get() = 16

    /** `<file name>=<url>` for a `download.cache` entry no built-in rule maps. */
    val downloadUrls: List<String> get() = emptyList()

    /** File-name prefixes of `download.cache` entries the offline build does not need (node, xcbeautify, ...). */
    val skipDownloads: List<String> get() = emptyList()
}
