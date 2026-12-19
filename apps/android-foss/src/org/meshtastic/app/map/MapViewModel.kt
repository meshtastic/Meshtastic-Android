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
package org.meshtastic.app.map

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.CreationExtras
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metrox.viewmodel.ViewModelAssistedFactory
import dev.zacsweers.metrox.viewmodel.ViewModelAssistedFactoryKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.meshtastic.core.common.util.LocaleUnitsProvider
import org.meshtastic.core.network.repository.NetworkRepository
import org.meshtastic.core.repository.MapCameraPosition
import org.meshtastic.core.repository.MapPrefs
import org.meshtastic.core.repository.NodeRepository
import org.meshtastic.core.repository.NotificationPrefs
import org.meshtastic.core.repository.PacketRepository
import org.meshtastic.core.repository.RadioConfigRepository
import org.meshtastic.core.repository.RadioController
import org.meshtastic.feature.map.BaseMapViewModel
import org.meshtastic.feature.map.layers.MapLayerItem
import org.meshtastic.feature.map.layers.MapLayersManager
import org.meshtastic.feature.map.layers.PickedMapFile

@Suppress("LongParameterList")
@AssistedInject
class MapViewModel(
    mapPrefs: MapPrefs,
    packetRepository: PacketRepository,
    nodeRepository: NodeRepository,
    radioController: RadioController,
    radioConfigRepository: RadioConfigRepository,
    notificationPrefs: NotificationPrefs,
    private val mapLayersManager: MapLayersManager,
    @Assisted savedStateHandle: SavedStateHandle,
    localeUnitsProvider: LocaleUnitsProvider,
    networkRepository: NetworkRepository,
) : BaseMapViewModel(
    mapPrefs,
    nodeRepository,
    packetRepository,
    radioController,
    radioConfigRepository,
    notificationPrefs,
    localeUnitsProvider,
    networkRepository,
) {

    @AssistedFactory
    @ViewModelAssistedFactoryKey(MapViewModel::class)
    @ContributesIntoMap(AppScope::class)
    fun interface Factory : ViewModelAssistedFactory {
        override fun create(extras: CreationExtras): MapViewModel = create(extras.createSavedStateHandle())

        fun create(savedStateHandle: SavedStateHandle): MapViewModel
    }

    private val mutableInitialCameraState = MutableStateFlow<InitialCameraState>(InitialCameraState.Loading)
    internal val initialCameraState: StateFlow<InitialCameraState> = mutableInitialCameraState.asStateFlow()

    init {
        viewModelScope.launch {
            mutableInitialCameraState.value = InitialCameraState.Ready(mapPrefs.awaitCameraPosition())
        }
    }

    internal fun saveCameraPosition(latitude: Double, longitude: Double, zoom: Double) {
        mapPrefs.setCameraPosition(MapCameraPosition(latitude, longitude, zoom))
    }

    private val _selectedWaypointId = MutableStateFlow(savedStateHandle.get<Int>("waypointId"))
    val selectedWaypointId: StateFlow<Int?> = _selectedWaypointId.asStateFlow()

    fun setWaypointId(id: Int?) {
        if (_selectedWaypointId.value != id) {
            _selectedWaypointId.value = id
        }
    }

    var mapStyleId: Int
        get() = mapPrefs.mapStyle.value
        set(value) {
            mapPrefs.setMapStyle(value)
        }

    /** Imported overlay layers; owned by the flavor-neutral [MapLayersManager] and drawn by the MapLibre map. */
    val mapLayers: StateFlow<List<MapLayerItem>> = mapLayersManager.mapLayers

    fun addMapLayer(picked: PickedMapFile) = mapLayersManager.addMapLayer(picked)

    fun addGeoJsonLayer(name: String, geoJson: String, nodeNum: Int? = null) =
        mapLayersManager.addGeoJsonLayer(name, geoJson, nodeNum)

    fun addNetworkMapLayer(name: String, url: String) {
        mapLayersManager.addNetworkMapLayer(name, url)
    }

    fun toggleLayerVisibility(layerId: String) = mapLayersManager.toggleLayerVisibility(layerId)

    fun removeMapLayer(layerId: String) = mapLayersManager.removeMapLayer(layerId)

    fun refreshMapLayer(layerId: String) = mapLayersManager.refreshMapLayer(layerId)

    fun refreshAllVisibleNetworkLayers() = mapLayersManager.refreshAllVisibleNetworkLayers()

    suspend fun readLayerBytes(layerItem: MapLayerItem): ByteArray? = mapLayersManager.readLayerBytes(layerItem)
}

internal sealed interface InitialCameraState {
    data object Loading : InitialCameraState

    data class Ready(val position: MapCameraPosition?) : InitialCameraState
}
