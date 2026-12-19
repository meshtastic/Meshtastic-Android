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
package org.meshtastic.feature.map.layers

import androidx.lifecycle.ViewModel
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.binding
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import kotlinx.coroutines.flow.StateFlow

/** Imported map layers and per-layer opacity; both live in app singletons, so every instance sees the same state. */
@ViewModelKey
@ContributesIntoMap(AppScope::class, binding<ViewModel>())
@Inject
class MapLayersViewModel(private val manager: MapLayersManager, private val opacityStore: LayerOpacityStore) :
    ViewModel() {

    val mapLayers: StateFlow<List<MapLayerItem>> = manager.mapLayers

    val layerOpacity: StateFlow<Map<String, Float>> = opacityStore.opacity

    fun setOpacity(key: String, opacity: Float) = opacityStore.setOpacity(key, opacity)

    fun addMapLayer(picked: PickedMapFile) = manager.addMapLayer(picked)

    fun addGeoJsonLayer(name: String, geoJson: String, nodeNum: Int? = null) =
        manager.addGeoJsonLayer(name, geoJson, nodeNum)

    fun addNetworkMapLayer(name: String, url: String): String? = manager.addNetworkMapLayer(name, url)

    fun toggleLayerVisibility(layerId: String) = manager.toggleLayerVisibility(layerId)

    fun removeMapLayer(layerId: String) = manager.removeMapLayer(layerId)

    fun refreshMapLayer(layerId: String) = manager.refreshMapLayer(layerId)

    suspend fun readLayerBytes(layer: MapLayerItem): ByteArray? = manager.readLayerBytes(layer)
}
