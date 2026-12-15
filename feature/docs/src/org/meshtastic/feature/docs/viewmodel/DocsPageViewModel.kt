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

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metrox.viewmodel.ManualViewModelAssistedFactory
import dev.zacsweers.metrox.viewmodel.ManualViewModelAssistedFactoryKey
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.meshtastic.core.di.CoroutineDispatchers
import org.meshtastic.core.di.toViewModelScope
import org.meshtastic.feature.docs.data.DefaultDocBundleLoader
import org.meshtastic.feature.docs.data.DocBundleLoader
import org.meshtastic.feature.docs.model.DocPageContent
import org.meshtastic.feature.docs.model.TranslationSource
import org.meshtastic.feature.docs.model.loadedTranslationSource
import org.meshtastic.feature.docs.translation.DocTranslationService
import org.meshtastic.feature.docs.translation.TranslationResult

/** What the page screen shows: the page content, whether it is still loading, and where its text came from. */
data class DocsPageUiState(
    val content: DocPageContent? = null,
    val isLoading: Boolean = true,
    val translationSource: TranslationSource = TranslationSource.UNTRANSLATED,
)

/** Loads one docs page for a locale: a bundled Crowdin file first, then English, then runtime translation. */
@AssistedInject
class DocsPageViewModel(
    @Assisted private val pageId: String,
    private val bundleLoader: DocBundleLoader,
    private val translationService: DocTranslationService,
    private val dispatchers: CoroutineDispatchers,
) : ViewModel(dispatchers.toViewModelScope()) {

    @AssistedFactory
    @ManualViewModelAssistedFactoryKey
    @ContributesIntoMap(AppScope::class)
    fun interface Factory : ManualViewModelAssistedFactory {
        fun create(pageId: String): DocsPageViewModel
    }

    private val _uiState = MutableStateFlow(DocsPageUiState())
    val uiState: StateFlow<DocsPageUiState> = _uiState

    private var loadJob: Job? = null

    /** Loads the page for [locale], superseding any load still running for another locale. */
    fun load(locale: String) {
        loadJob?.cancel()
        loadJob = viewModelScope.launch { loadPage(locale) }
    }

    private suspend fun loadPage(locale: String) {
        _uiState.update { it.copy(isLoading = true) }
        val loader = bundleLoader as? DefaultDocBundleLoader

        val (loaded, wasCrowdinLocalized) =
            if (loader != null) {
                withContext(dispatchers.io) { loader.readPageLocalized(pageId, locale) }
            } else {
                withContext(dispatchers.io) { bundleLoader.readPage(pageId) } to false
            }
        val loadedSource = loadedTranslationSource(wasCrowdinLocalized)

        // English shows immediately while a runtime translation runs, so a slow or failed translation never blanks it.
        _uiState.value = DocsPageUiState(content = loaded, isLoading = false, translationSource = loadedSource)

        if (!wasCrowdinLocalized && locale != "en" && loaded != null) {
            val result =
                withContext(dispatchers.io) {
                    translationService.translatePage(loaded.page.id, loaded.markdown.orEmpty(), locale)
                }
            if (result is TranslationResult.Success) {
                _uiState.value =
                    DocsPageUiState(
                        content = loaded.copy(markdown = result.translatedMarkdown),
                        isLoading = false,
                        translationSource = TranslationSource.ML_KIT,
                    )
            }
        }
    }
}
