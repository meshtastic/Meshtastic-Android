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
package org.meshtastic.app.xr

import android.app.Application
import androidx.lifecycle.ViewModel
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.binding
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import okio.FileSystem
import okio.Path.Companion.toPath
import org.meshtastic.app.map.offline.pmtiles.OfflineBuildings
import org.meshtastic.app.map.offline.pmtiles.OfflineRegionExtractor
import org.meshtastic.app.map.offline.pmtiles.OfflineRegionStore
import org.meshtastic.core.common.util.LocaleUnitsProvider
import org.meshtastic.core.common.util.MeasurementSystem
import org.meshtastic.core.di.CoroutineDispatchers
import org.meshtastic.core.model.snrLimit
import org.meshtastic.core.repository.NodeRepository
import org.meshtastic.core.repository.RadioConfigRepository
import org.meshtastic.core.repository.ServiceRepository
import org.meshtastic.core.ui.component.Quality
import org.meshtastic.core.ui.component.determineSignalQuality
import org.meshtastic.core.ui.viewmodel.stateInWhileSubscribed
import org.meshtastic.feature.map.terrain.GeoBounds
import org.meshtastic.feature.map.terrain.RegionTerrain
import org.meshtastic.feature.map.terrain.TerrainTileStore
import org.meshtastic.feature.map.terrain.spatial.LatLon
import org.meshtastic.feature.map.terrain.spatial.SpatialNodeSnapshot
import org.meshtastic.feature.map.terrain.spatial.SpatialSignal
import org.meshtastic.feature.xr.ContourUnits
import org.meshtastic.feature.xr.DEFAULT_TERRAIN_FREQUENCY_MHZ
import org.meshtastic.feature.xr.TerrainBuildingSource
import org.meshtastic.feature.xr.TerrainRoute
import org.meshtastic.feature.xr.terrainFrequencyMHz
import org.meshtastic.proto.Config
import java.io.File

private val INFRASTRUCTURE_ROLES =
    setOf(
        Config.DeviceConfig.Role.ROUTER,
        Config.DeviceConfig.Role.ROUTER_LATE,
        Config.DeviceConfig.Role.REPEATER,
        Config.DeviceConfig.Role.CLIENT_BASE,
    )

private fun signalOf(snr: Float, snrLimit: Float): SpatialSignal = when (determineSignalQuality(snr, snrLimit)) {
    Quality.GOOD -> SpatialSignal.GOOD
    Quality.FAIR -> SpatialSignal.FAIR
    Quality.BAD -> SpatialSignal.BAD
    Quality.NONE -> SpatialSignal.NONE
}

/** Feeds the spatial shell: positioned nodes, the last trace route, contour units and the offline building source. */
@ViewModelKey
@ContributesIntoMap(AppScope::class, binding<ViewModel>())
@Inject
class SpatialShellViewModel(
    application: Application,
    nodeRepository: NodeRepository,
    radioConfigRepository: RadioConfigRepository,
    localeUnitsProvider: LocaleUnitsProvider,
    serviceRepository: ServiceRepository,
    dispatchers: CoroutineDispatchers,
) : ViewModel() {

    // The node list rates signal against the connected radio's demodulation floor, so the table does too.
    private val snrLimit: Flow<Float> =
        radioConfigRepository.localConfigFlow.map { it.lora.snrLimit }.distinctUntilChanged()

    val frequencyMHz: StateFlow<Double> =
        combine(radioConfigRepository.localConfigFlow, radioConfigRepository.channelSetFlow) { config, channels ->
            terrainFrequencyMHz(config.lora, channels)
        }
            .distinctUntilChanged()
            .stateInWhileSubscribed(DEFAULT_TERRAIN_FREQUENCY_MHZ)

    val snapshots: StateFlow<List<SpatialNodeSnapshot>> =
        combine(nodeRepository.nodeDBbyNum, nodeRepository.ourNodeInfo, snrLimit) { nodes, ours, snrLimit ->
            nodes.values
                .filter { it.validPosition != null }
                .map {
                    SpatialNodeSnapshot(
                        id = it.num.toLong(),
                        coordinate = LatLon(it.latitude, it.longitude),
                        isConnectedRadio = it.num == ours?.num,
                        shortName = it.user.short_name,
                        color = it.colors.second,
                        isOnline = it.isOnline,
                        isFavorite = it.isFavorite,
                        viaMqtt = it.viaMqtt,
                        hopsAway = it.hopsAway,
                        signal =
                        it.snr.takeIf { snr -> snr != Float.MAX_VALUE }?.let { snr -> signalOf(snr, snrLimit) },
                        isInfrastructure = it.user.role in INFRASTRUCTURE_ROLES,
                        lastHeard = it.lastHeard,
                    )
                }
        }
            .stateInWhileSubscribed(emptyList())

    // The screen that shows a trace route clears it, so the table keeps the last one that had a route.
    val route: StateFlow<TerrainRoute?> =
        serviceRepository.tracerouteResponse
            .filter { it?.hasOverlay == true }
            .map { response ->
                response?.let { TerrainRoute(it.forwardRoute.map(Int::toLong), it.returnRoute.map(Int::toLong)) }
            }
            .stateInWhileSubscribed(null)

    // The app's own Units setting, as the 2D map's contours follow, not the device locale alone.
    val contourUnits: StateFlow<ContourUnits> =
        localeUnitsProvider.measurementSystem
            .map { if (it == MeasurementSystem.METRIC) ContourUnits.Metric else ContourUnits.Imperial }
            .stateInWhileSubscribed(
                if (localeUnitsProvider.measurementSystem.value == MeasurementSystem.METRIC) {
                    ContourUnits.Metric
                } else {
                    ContourUnits.Imperial
                },
            )

    val buildDispatcher: CoroutineDispatcher = dispatchers.default

    // Made on first use: the store touches the disk, and this composes on phones too.
    private val store by lazy { OfflineRegionStore(File(application.filesDir, OfflineRegionStore.DIRECTORY)) }

    val buildings: TerrainBuildingSource =
        TerrainBuildingSource(
            attribution = OfflineRegionExtractor.ATTRIBUTION,
            available = { withContext(dispatchers.io) { OfflineBuildings.available(store) } },
            footprints = { bounds -> withContext(dispatchers.io) { OfflineBuildings.footprints(bounds, store) } },
        )

    /** The downloaded regions' terrain, read when a terrain build starts. */
    val terrainRegions: suspend () -> List<RegionTerrain> = {
        withContext(dispatchers.io) {
            store
                .list()
                .filter { it.hasTerrain }
                .map { region ->
                    RegionTerrain(
                        store = TerrainTileStore(FileSystem.SYSTEM, store.terrainDir(region.id).absolutePath.toPath()),
                        bounds = GeoBounds(region.southLat, region.westLon, region.northLat, region.eastLon),
                    )
                }
        }
    }
}
