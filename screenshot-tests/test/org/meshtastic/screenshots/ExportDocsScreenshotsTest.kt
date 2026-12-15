/*
 * Copyright (c) 2026 Meshtastic LLC
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */

/*
 * Copyright (c) $YEAR Meshtastic LLC
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */

package org.meshtastic.screenshots

import java.io.File
import java.util.Properties
import kotlin.test.Test

/**
 * Copies the curated goldens to `docs/assets/screenshots/` under the names the docs reference, per
 * `docs-screenshot-aliases.properties`. Runs only with `SCREENSHOTS_EXPORT_DOCS=1`, after the goldens are recorded.
 */
class ExportDocsScreenshotsTest {
    @Test
    fun exportsTheAliasedGoldens() {
        if (System.getenv("SCREENSHOTS_EXPORT_DOCS") != "1") return
        val aliases =
            Properties().apply { Golden.moduleDir.resolve("docs-screenshot-aliases.properties").reader().use(::load) }
        val out =
            (
                System.getenv("SCREENSHOTS_DOCS_DIR")?.let(::File)
                    ?: Golden.moduleDir.resolve("../docs/assets/screenshots")
                )
                .normalize()
        out.mkdirs()
        for ((docsName, golden) in aliases) {
            val source = Golden.goldenDir.resolve(golden as String)
            check(source.exists()) { "no golden $golden for $docsName; record the goldens first" }
            source.copyTo(File(out, docsName as String), overwrite = true)
        }
    }
}
