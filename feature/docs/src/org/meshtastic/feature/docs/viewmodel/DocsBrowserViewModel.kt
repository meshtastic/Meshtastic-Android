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
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.binding
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.onEach
import org.meshtastic.core.di.CoroutineDispatchers
import org.meshtastic.core.di.toViewModelScope
import org.meshtastic.core.ui.viewmodel.stateInWhileSubscribed
import org.meshtastic.feature.docs.data.DocBundleLoader
import org.meshtastic.feature.docs.data.KeywordSearchEngine
import org.meshtastic.feature.docs.model.DocPage

/** Lists the docs bundle, or the keyword-search results while a query is typed. */
@ViewModelKey
@ContributesIntoMap(AppScope::class, binding<ViewModel>())
@Inject
class DocsBrowserViewModel(
    bundleLoader: DocBundleLoader,
    searchEngine: KeywordSearchEngine,
    dispatchers: CoroutineDispatchers,
) : ViewModel(dispatchers.toViewModelScope()) {

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery

    private val _isLoading = MutableStateFlow(true)
    val isLoading: StateFlow<Boolean> = _isLoading

    @OptIn(ExperimentalCoroutinesApi::class)
    val pages: StateFlow<List<DocPage>> =
        _searchQuery
            .mapLatest { query ->
                if (query.isBlank()) {
                    bundleLoader.load().pages.sortedWith(compareBy({ it.section.toString() }, { it.navOrder }))
                } else {
                    searchEngine.search(query).map { it.page }
                }
            }
            .onEach { _isLoading.value = false }
            .stateInWhileSubscribed(initialValue = emptyList())

    fun onSearchQueryChange(query: String) {
        _searchQuery.value = query
    }
}
