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
package org.meshtastic.feature.settings.filter

import androidx.lifecycle.ViewModel
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.binding
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import kotlinx.coroutines.flow.StateFlow
import org.meshtastic.core.repository.FilterPrefs
import org.meshtastic.core.repository.MessageFilter

@ViewModelKey
@ContributesIntoMap(AppScope::class, binding<ViewModel>())
class FilterSettingsViewModel(private val filterPrefs: FilterPrefs, private val messageFilter: MessageFilter) :
    ViewModel() {

    // Read through, never snapshot: the prefs flows start at their defaults until DataStore loads.
    val filterEnabled: StateFlow<Boolean> = filterPrefs.filterEnabled

    val filterWords: StateFlow<Set<String>> = filterPrefs.filterWords

    fun setFilterEnabled(enabled: Boolean) {
        filterPrefs.setFilterEnabled(enabled)
    }

    fun addFilterWord(word: String) {
        if (word.isBlank()) return
        val trimmed = word.trim()
        val current = filterPrefs.filterWords.value.toMutableSet()
        if (current.add(trimmed)) {
            filterPrefs.setFilterWords(current)
            messageFilter.rebuildPatterns()
        }
    }

    fun removeFilterWord(word: String) {
        val current = filterPrefs.filterWords.value.toMutableSet()
        if (current.remove(word)) {
            filterPrefs.setFilterWords(current)
            messageFilter.rebuildPatterns()
        }
    }
}
