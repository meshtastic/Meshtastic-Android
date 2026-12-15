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

/** One row of the docs list: a section heading or a page. */
internal sealed interface DocsListEntry {
    val key: String

    data class Header(val section: DocSection, val showDivider: Boolean) : DocsListEntry {
        override val key: String = "header-$section"
    }

    data class Page(val page: DocPage) : DocsListEntry {
        override val key: String = page.id
    }
}

/**
 * Rows for the docs list. Search results stay one flat list in the order given (the search engine's ranking); the
 * browsing table of contents groups pages by section, each section sorted by nav order.
 */
internal fun docsListEntries(pages: List<DocPage>, isSearching: Boolean): List<DocsListEntry> {
    if (isSearching) return pages.map { DocsListEntry.Page(it) }
    return buildList {
        listOf(DocSection.UserGuide, DocSection.DeveloperGuide).forEach { section ->
            val sectionPages = pages.filter { it.section == section }.sortedBy { it.navOrder }
            if (sectionPages.isEmpty()) return@forEach
            add(DocsListEntry.Header(section, showDivider = isNotEmpty()))
            sectionPages.forEach { add(DocsListEntry.Page(it)) }
        }
    }
}
