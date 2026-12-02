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

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.meshtastic.core.di.CoroutineDispatchers
import org.meshtastic.feature.docs.data.DocBundleLoader
import org.meshtastic.feature.docs.model.DocBundle
import org.meshtastic.feature.docs.model.DocPage
import org.meshtastic.feature.docs.model.DocPageContent
import org.meshtastic.feature.docs.model.DocSection
import org.meshtastic.feature.docs.model.TranslationSource
import org.meshtastic.feature.docs.translation.DocTranslationService
import org.meshtastic.feature.docs.translation.DownloadResult
import org.meshtastic.feature.docs.translation.TranslationResult
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

@OptIn(ExperimentalCoroutinesApi::class)
class DocsPageViewModelTest {

    private val testDispatcher = StandardTestDispatcher()
    private val translation = CompletableDeferred<TranslationResult>()
    private val translationService = FakeTranslationService(translation)

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `English is shown before the runtime translation completes`() = runTest(testDispatcher) {
        val viewModel = viewModel()

        viewModel.load("fr")
        advanceUntilIdle()

        val pending = viewModel.uiState.value
        assertEquals(ENGLISH, pending.content?.markdown)
        assertFalse(pending.isLoading, "the English page must not wait on the translation")
        assertEquals(TranslationSource.UNTRANSLATED, pending.translationSource)

        translation.complete(TranslationResult.Success("Bonjour"))
        advanceUntilIdle()

        val translated = viewModel.uiState.value
        assertEquals("Bonjour", translated.content?.markdown)
        assertEquals(TranslationSource.ML_KIT, translated.translationSource)
    }

    @Test
    fun `a failed translation keeps the English page`() = runTest(testDispatcher) {
        val viewModel = viewModel()
        translation.complete(TranslationResult.Unavailable)

        viewModel.load("fr")
        advanceUntilIdle()

        assertEquals(listOf(PAGE.id to "fr"), translationService.requests)
        val state = viewModel.uiState.value
        assertEquals(ENGLISH, state.content?.markdown)
        assertEquals(TranslationSource.UNTRANSLATED, state.translationSource)
        assertFalse(state.isLoading)
    }

    private fun viewModel() = DocsPageViewModel(
        pageId = PAGE.id,
        bundleLoader = SinglePageBundleLoader(),
        translationService = translationService,
        dispatchers = CoroutineDispatchers(io = testDispatcher, main = testDispatcher, default = testDispatcher),
    )
}

private const val ENGLISH = "Hello"

private val PAGE =
    DocPage(
        id = "page",
        title = "Page",
        section = DocSection.UserGuide,
        navOrder = 1,
        resourcePath = "page.md",
        keywords = emptyList(),
        charCount = 5,
    )

private class SinglePageBundleLoader : DocBundleLoader {
    override suspend fun load() = DocBundle(
        pages = listOf(PAGE),
        pageIndex = mapOf(PAGE.id to PAGE),
        bundleVersion = "test",
        generatedAt = "",
        totalBytes = 0L,
    )

    override suspend fun readPage(pageId: String) = DocPageContent(page = PAGE, markdown = ENGLISH)

    override suspend fun hasTranslatedResource(pageId: String, locale: String) = false

    override fun pagesBySection(section: DocSection) = listOf(PAGE)
}

private class FakeTranslationService(private val result: CompletableDeferred<TranslationResult>) :
    DocTranslationService {
    val requests = mutableListOf<Pair<String, String>>()

    override suspend fun translatePage(pageId: String, markdown: String, targetLocale: String): TranslationResult {
        requests += pageId to targetLocale
        return result.await()
    }

    override suspend fun isLanguageAvailable(locale: String) = true

    override suspend fun downloadLanguageModel(locale: String) = DownloadResult.Success
}
