/*
 * Copyright 2000-2025 JetBrains s.r.o. and contributors. Use of this source code is governed by the Apache 2.0 license,
 * in LICENSE in this directory.
 * Modified for meshtastic/kmp-toolchain: scans every src and test directory, optional formatting rules.
 */
package org.meshtastic.toolchain.detekt

import org.jetbrains.amper.plugins.Configurable
import java.nio.file.Path

@Configurable
interface Settings {
    /** The detekt config, module-relative, layered on detekt's defaults when [buildUponDefaultConfig] is set. */
    val configFile: Path?

    val buildUponDefaultConfig: Boolean get() = false

    /** The baseline, relative to the module directory. */
    val baselineFile: String get() = "detekt/baseline.xml"

    /** Analyze test directories (`test`, `test@*`, and `src/test*` in a maven-like module) as well as the sources. */
    val includeTests: Boolean get() = true

    /** When not empty, only these source directories, such as `[src, src@jvm, test]`; absent ones are skipped. */
    val sourceSets: List<String> get() = emptyList()

    /** Enable detekt's ktlint-based formatting rules, and let `./kotlin do detektFormat` apply their fixes. */
    val formatting: Boolean get() = false

    /** Enable the Compose rules (io.nlopez.compose.rules), configured under `Compose:` in [configFile]. */
    val composeRules: Boolean get() = false
}
