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
package org.meshtastic.feature.docs.viewmodel

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.meshtastic.feature.docs.data.DocBundleLoader
import org.meshtastic.feature.docs.data.KeywordSearchEngine
import org.meshtastic.feature.docs.model.DocBundle
import org.meshtastic.feature.docs.model.DocPage
import org.meshtastic.feature.docs.model.DocSection
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalCoroutinesApi::class)
class DocsBrowserViewModelTest {

    private val testDispatcher = StandardTestDispatcher()

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `clearing the query restores the bundle sorted by section then nav order`() = runTest(testDispatcher) {
        val loader = FakeBundleLoader(listOf(BETA, ALPHA, GAMMA))
        val viewModel = DocsBrowserViewModel(loader, KeywordSearchEngine(loader))
        backgroundScope.launch { viewModel.pages.collect {} }
        advanceUntilIdle()
        assertEquals(listOf(GAMMA, ALPHA, BETA), viewModel.pages.value)

        viewModel.onSearchQueryChange("alpha")
        advanceUntilIdle()
        assertEquals(listOf(ALPHA), viewModel.pages.value)

        viewModel.onSearchQueryChange("")
        advanceUntilIdle()
        assertEquals(listOf(GAMMA, ALPHA, BETA), viewModel.pages.value)
    }
}

private fun page(id: String, title: String, section: DocSection, navOrder: Int) = DocPage(
    id = id,
    title = title,
    section = section,
    navOrder = navOrder,
    resourcePath = "$id.md",
    keywords = emptyList(),
    charCount = 1,
)

private val ALPHA = page("alpha", "Alpha", DocSection.UserGuide, navOrder = 1)
private val BETA = page("beta", "Beta", DocSection.UserGuide, navOrder = 2)
private val GAMMA = page("gamma", "Gamma", DocSection.DeveloperGuide, navOrder = 9)

private class FakeBundleLoader(private val pages: List<DocPage>) : DocBundleLoader {
    override suspend fun load() = DocBundle(
        pages = pages,
        pageIndex = pages.associateBy { it.id },
        bundleVersion = "test",
        generatedAt = "",
        totalBytes = 0L,
    )

    override suspend fun readPage(pageId: String) = null

    override suspend fun hasTranslatedResource(pageId: String, locale: String) = false

    override fun pagesBySection(section: DocSection) = pages.filter { it.section == section }
}
