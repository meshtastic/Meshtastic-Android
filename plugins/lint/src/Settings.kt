// SPDX-License-Identifier: GPL-3.0-or-later
package org.meshtastic.toolchain.lint

import org.jetbrains.amper.plugins.Configurable
import java.nio.file.Path

@Configurable
interface Settings {
    /** The header every Kotlin file opens with; `$YEAR` matches any year and is stamped with this one. */
    val licenseHeader: Path?

    /** File names left out of lint, such as generated sources their generator already formats. */
    val excludes: List<String> get() = emptyList()

    /** `kotlinlang`, `google` or `meta`: format with ktfmt in that style before ktlint, as Spotless chains them. */
    val ktfmt: String?

    /** Run ktlint and ktfmt through ktrs, their native port, instead of on the JVM. */
    val ktrs: Boolean get() = false
}
