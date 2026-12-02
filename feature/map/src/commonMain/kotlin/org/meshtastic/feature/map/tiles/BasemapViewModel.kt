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
package org.meshtastic.feature.map.tiles

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.binding
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.meshtastic.core.repository.MapPrefs
import org.meshtastic.core.repository.MapTileProviderPrefs
import org.meshtastic.core.ui.viewmodel.stateInWhileSubscribed

/** The persisted basemap choice: an index into the built-in list, and a separate id for a user-defined source. */
data class BasemapPrefsState(val styleIndex: Int, val customTileProviderId: String?)

/** A preference value that has been read from disk; distinguishes "not read yet" from a persisted null. */
private data class Loaded<T>(val value: T)

/** The basemap preferences and the user's custom tile sources, for every map that offers a basemap menu. */
@ViewModelKey
@ContributesIntoMap(AppScope::class, binding<ViewModel>())
@Inject
class BasemapViewModel(
    private val mapPrefs: MapPrefs,
    private val tilePrefs: MapTileProviderPrefs,
    private val tileProviderRepository: CustomTileProviderRepository,
) : ViewModel() {

    private val styleIndex = MutableStateFlow<Loaded<Int>?>(null)
    private val selectedCustomId = MutableStateFlow<Loaded<String?>?>(null)

    val customTileProviders: StateFlow<List<CustomTileProviderConfig>> =
        tileProviderRepository.getCustomTileProviders().stateInWhileSubscribed(initialValue = emptyList())

    /**
     * Null until both preferences have been read from disk once.
     *
     * [MapPrefs.mapStyle] and [MapTileProviderPrefs.selectedCustomTileProviderId] are eager StateFlows that start at a
     * hardcoded default and only take on the persisted value after their first disk read, so a map composed before that
     * read opens on the default basemap and swaps moments later; a changed base style unloads the live style under map
     * content still attaching to it. Each flow's replayed current value is dropped for the same reason: it can still be
     * the default.
     */
    val selection: StateFlow<BasemapPrefsState?> =
        combine(styleIndex, selectedCustomId) { style, custom ->
            if (style == null || custom == null) null else BasemapPrefsState(style.value, custom.value)
        }
            .stateInWhileSubscribed(initialValue = null)

    init {
        // Subscribe before reading: drop(1) must drop only the subscription replay. The awaited reads fill only a
        // still-null slot, so they never clobber a newer collected value.
        viewModelScope.launch { mapPrefs.mapStyle.drop(1).collect { styleIndex.value = Loaded(it) } }
        viewModelScope.launch {
            tilePrefs.selectedCustomTileProviderId.drop(1).collect { selectedCustomId.value = Loaded(it) }
        }
        viewModelScope.launch {
            val style = Loaded(mapPrefs.awaitMapStyle())
            val custom = Loaded(tilePrefs.awaitSelectedCustomTileProviderId())
            styleIndex.update { it ?: style }
            selectedCustomId.update { it ?: custom }
        }
    }

    fun selectCustom(id: String) {
        viewModelScope.launch { tilePrefs.setSelectedCustomTileProviderId(id) }
    }

    fun selectBuiltIn(index: Int) {
        viewModelScope.launch {
            tilePrefs.setSelectedCustomTileProviderId(null)
            mapPrefs.setMapStyle(index)
        }
    }

    fun addCustomTileProvider(config: CustomTileProviderConfig) {
        viewModelScope.launch { tileProviderRepository.addCustomTileProvider(config) }
    }

    fun updateCustomTileProvider(config: CustomTileProviderConfig) {
        viewModelScope.launch { tileProviderRepository.updateCustomTileProvider(config) }
    }

    fun deleteCustomTileProvider(id: String) {
        viewModelScope.launch { tileProviderRepository.deleteCustomTileProvider(id) }
    }
}
