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
package org.meshtastic.feature.settings.search

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.binding
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import org.meshtastic.core.navigation.Route
import org.meshtastic.core.resources.getStringSuspend

/**
 * Backs the search field on the Settings screen.
 *
 * The catalog's text is resolved once, not per keystroke: reading a string resource suspends, and there are several
 * hundred of them. Matching then runs over the resolved copy.
 */
@ViewModelKey
@ContributesIntoMap(AppScope::class, binding<ViewModel>())
class SettingsSearchViewModel(private val fieldFocus: SettingsFieldFocus) : ViewModel() {

    private val _query = MutableStateFlow("")
    val query: StateFlow<String> = _query.asStateFlow()

    private val resolved = MutableStateFlow<List<ResolvedSettingsEntry>>(emptyList())

    /**
     * Whether this phone's own settings are offered. False while administering another node remotely: both settings
     * screens hide their app-settings section then, and search must not be a way back in to what they hide.
     */
    private val includeAppLocal = MutableStateFlow(true)

    val results: StateFlow<List<ResolvedSettingsEntry>> =
        combine(resolved, _query, includeAppLocal) { entries, query, includeLocal ->
            SettingsSearchMatcher.rank(entries.filter { includeLocal || !it.isAppLocal }, query)
        }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS), emptyList())

    init {
        viewModelScope.launch {
            resolved.value =
                SettingsSearchCatalog.entries().map { entry ->
                    ResolvedSettingsEntry(
                        id = entry.id,
                        title = getStringSuspend(entry.title),
                        description = entry.description?.let { getStringSuspend(it) },
                        screenTitle = getStringSuspend(entry.screenTitle),
                        route = entry.route,
                        isAppLocal = entry.isAppLocal,
                        fieldKey = entry.fieldKey,
                        keywords = entry.keywords?.let { splitKeywords(getStringSuspend(it)) }.orEmpty(),
                    )
                }
        }
    }

    fun setQuery(query: String) {
        _query.value = query
    }

    /** Records the control the chosen result names, so the screen it opens can scroll to it. Returns the screen. */
    fun select(entry: ResolvedSettingsEntry): Route {
        fieldFocus.request(entry.fieldKey)
        return entry.route
    }

    fun setIncludeAppLocal(include: Boolean) {
        includeAppLocal.value = include
    }

    private companion object {
        const val STOP_TIMEOUT_MILLIS = 5_000L

        /** The schema separates terms with `|` and ignores the whitespace around each. */
        fun splitKeywords(text: String): List<String> = text.split('|').map { it.trim() }.filter { it.isNotEmpty() }
    }
}
