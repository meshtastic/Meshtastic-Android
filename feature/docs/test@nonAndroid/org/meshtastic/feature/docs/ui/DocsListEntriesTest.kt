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
package org.meshtastic.feature.docs.ui

import org.meshtastic.feature.docs.model.DocPage
import org.meshtastic.feature.docs.model.DocSection
import kotlin.test.Test
import kotlin.test.assertEquals

class DocsListEntriesTest {

    @Test
    fun `search results keep the engine ranking as one flat list`() {
        val ranked =
            listOf(
                page("mqtt", DocSection.UserGuide, navOrder = 11),
                page("transport", DocSection.DeveloperGuide, navOrder = 5),
                page("connections", DocSection.UserGuide, navOrder = 2),
            )

        val entries = docsListEntries(ranked, isSearching = true)

        assertEquals(ranked.map { DocsListEntry.Page(it) }, entries)
    }

    private fun page(id: String, section: DocSection, navOrder: Int) = DocPage(
        id = id,
        title = id,
        section = section,
        navOrder = navOrder,
        resourcePath = "$id.md",
        keywords = emptyList(),
        charCount = 0,
    )
}
