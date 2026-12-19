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
import androidx.lifecycle.viewModelScope
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.binding
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okio.FileSystem
import okio.Path.Companion.toPath
import org.meshtastic.app.map.offline.pmtiles.OfflineBuildings
import org.meshtastic.app.map.offline.pmtiles.OfflinePlaces
import org.meshtastic.app.map.offline.pmtiles.OfflineRegionExtractor
import org.meshtastic.app.map.offline.pmtiles.OfflineRegionStore
import org.meshtastic.core.common.util.LocaleUnitsProvider
import org.meshtastic.core.common.util.MeasurementSystem
import org.meshtastic.core.common.util.nowMillis
import org.meshtastic.core.common.util.nowSeconds
import org.meshtastic.core.di.CoroutineDispatchers
import org.meshtastic.core.model.DataPacket
import org.meshtastic.core.model.effectiveLongName
import org.meshtastic.core.model.geofence.activeWaypointPackets
import org.meshtastic.core.model.geofence.toGeofence
import org.meshtastic.core.model.snrLimit
import org.meshtastic.core.model.util.GeoConstants.DEG_D
import org.meshtastic.core.model.util.toCodePointString
import org.meshtastic.core.model.util.waypointIconOrDefault
import org.meshtastic.core.repository.MapPrefs
import org.meshtastic.core.repository.MeshLogRepository
import org.meshtastic.core.repository.NodeRepository
import org.meshtastic.core.repository.PacketRepository
import org.meshtastic.core.repository.RadioConfigRepository
import org.meshtastic.core.repository.ServiceRepository
import org.meshtastic.core.repository.TracerouteSnapshotRepository
import org.meshtastic.core.ui.component.Quality
import org.meshtastic.core.ui.component.determineSignalQuality
import org.meshtastic.core.ui.viewmodel.stateInWhileSubscribed
import org.meshtastic.feature.map.terrain.GeoBounds
import org.meshtastic.feature.map.terrain.RegionTerrain
import org.meshtastic.feature.map.terrain.TerrainTileStore
import org.meshtastic.feature.map.terrain.spatial.LatLon
import org.meshtastic.feature.map.terrain.spatial.SpatialNodeSnapshot
import org.meshtastic.feature.map.terrain.spatial.SpatialRouteEntry
import org.meshtastic.feature.map.terrain.spatial.SpatialSignal
import org.meshtastic.feature.map.terrain.spatial.SpatialWaypointSnapshot
import org.meshtastic.feature.map.terrain.spatial.spatialRouteEntries
import org.meshtastic.feature.xr.ContourUnits
import org.meshtastic.feature.xr.DEFAULT_TERRAIN_FREQUENCY_MHZ
import org.meshtastic.feature.xr.SpatialNodeCard

import org.meshtastic.feature.xr.LINK_REPORT_MAX_AGE
import org.meshtastic.feature.xr.TerrainBuildingSource
import org.meshtastic.feature.xr.TerrainPlaceSource

import org.meshtastic.feature.xr.TerrainLink
import org.meshtastic.feature.xr.TerrainRoute
import org.meshtastic.feature.xr.TerrainRoutePick
import org.meshtastic.feature.xr.UnreadMessages
import org.meshtastic.feature.xr.settledUnreadMessages
import org.meshtastic.feature.xr.spatialNodeCard
import org.meshtastic.feature.xr.spatialRouteRecords
import org.meshtastic.feature.xr.neighborReports
import org.meshtastic.feature.xr.terrainFrequencyMHz
import org.meshtastic.feature.xr.terrainRouteFor

import org.meshtastic.feature.xr.terrainLinks
import org.meshtastic.proto.Config
import org.meshtastic.proto.PortNum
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

/** How many of the newest trace route logs are searched for routes the table can draw. */
private const val ROUTE_SCAN_LIMIT = 200

/** How often the waypoints are checked for having expired. */
private const val WAYPOINT_EXPIRY_TICK_MILLIS = 60_000L

/**
 * The waypoints the 2D map would show, as the table shows them: the newest transmission of each id with the expired
 * dropped, none when [showWaypoints] is off, and none without a position. A geofence comes only from
 * `Waypoint.toGeofence`, which is where its coordinates are decoded for the alert engine and the map overlays too.
 */
internal fun spatialWaypoints(
    packets: List<DataPacket>,
    nowSeconds: Long,
    showWaypoints: Boolean,
): List<SpatialWaypointSnapshot> {
    if (!showWaypoints) return emptyList()
    return packets
        .activeWaypointPackets(nowSeconds)
        .values
        .mapNotNull { it.waypoint }
        .mapNotNull { waypoint ->
            val latitude = waypoint.latitude_i ?: return@mapNotNull null
            val longitude = waypoint.longitude_i ?: return@mapNotNull null
            val fence = waypoint.toGeofence()
            SpatialWaypointSnapshot(
                id = waypoint.id,
                coordinate = LatLon(latitude * DEG_D, longitude * DEG_D),
                name = waypoint.name,
                icon = waypoint.icon.waypointIconOrDefault().toCodePointString(),
                fenceRadiusMeters = fence?.circle?.radiusMeters,
                fenceBox = fence?.box?.let { GeoBounds(it.south, it.west, it.north, it.east) },
            )
        }
        .sortedBy { it.id }
}

/**
 * Feeds the spatial shell: positioned nodes, the waypoints, the trace route list and the one drawn, the picked node's
 * card, contour units and the offline building source.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@ViewModelKey
@ContributesIntoMap(AppScope::class, binding<ViewModel>())
@Inject
@Suppress("LongParameterList")
class SpatialShellViewModel(
    application: Application,
    nodeRepository: NodeRepository,
    radioConfigRepository: RadioConfigRepository,
    localeUnitsProvider: LocaleUnitsProvider,
    serviceRepository: ServiceRepository,
    packetRepository: PacketRepository,
    meshLogRepository: MeshLogRepository,
    tracerouteSnapshotRepository: TracerouteSnapshotRepository,
    meshLogRepository: MeshLogRepository,
    mapPrefs: MapPrefs,
    dispatchers: CoroutineDispatchers,
    terrainKeeper: TerrainKeeperHost,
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

    // Hidden with the 2D map's own Waypoints filter, and rechecked each minute so an expired one goes without a packet.
    private val expiryTick: Flow<Unit> = flow {
        while (true) {
            emit(Unit)
            delay(WAYPOINT_EXPIRY_TICK_MILLIS)
        }
    }

    val waypoints: StateFlow<List<SpatialWaypointSnapshot>> =
        combine(
            packetRepository.getWaypoints(),
            mapPrefs.mapFilters.map { it.showWaypoints }.distinctUntilChanged(),
            expiryTick,
        ) { packets, show, _ ->
            spatialWaypoints(packets, nowSeconds, show)
        }
            .distinctUntilChanged()
            .stateInWhileSubscribed(emptyList())

    // Bounded when collected, so the re-read on each log write skips the reports too old to give a link.
    private val neighborLogs = flow {
        emitAll(
            meshLogRepository.getLogsOnPort(
                PortNum.NEIGHBORINFO_APP,
                nowMillis - LINK_REPORT_MAX_AGE.inWholeMilliseconds,
            ),
        )
    }

    // Neighbor Info reports arrive hours apart, and a link ages out on the waypoints' tick.
    val meshLinks: StateFlow<List<TerrainLink>> =
        combine(
            neighborLogs.map(::neighborReports).distinctUntilChanged(),
            snapshots,
            snrLimit,
            expiryTick,
        ) { reports, nodes, snrLimit, _ ->
            terrainLinks(reports, nodes, nowSeconds) { signalOf(it, snrLimit) }
        }
            .distinctUntilChanged()
            .flowOn(dispatchers.default)
            .stateInWhileSubscribed(emptyList())

    // The screen that shows a trace route clears it, so the table keeps the last one that had a route.
    private val answers = serviceRepository.tracerouteResponse.filter { it?.hasOverlay == true }

    private val latestResponse = answers.onStart { emit(null) }

    private val nodeNames: Flow<Map<Int, String>> =
        nodeRepository.nodeDBbyNum
            .map { nodes -> nodes.mapValues { it.value.effectiveLongName } }
            .distinctUntilChanged()

    /** The trace route picker's list: the newest stored answers the table can draw. */
    val routes: StateFlow<List<SpatialRouteEntry>> =
        meshLogRepository
            .getResponseLogs(PortNum.TRACEROUTE_APP, ROUTE_SCAN_LIMIT)
            .flatMapLatest { logs ->
                combine(tracerouteSnapshotRepository.getSnapshotPositionsByLog(logs.map { it.uuid }), nodeNames) {
                        positions,
                        names,
                    ->
                    spatialRouteEntries(spatialRouteRecords(logs, positions, names))
                }
            }
            .distinctUntilChanged()
            .flowOn(dispatchers.default)
            .stateInWhileSubscribed(emptyList())

    private val routePick = MutableStateFlow<TerrainRoutePick>(TerrainRoutePick.Latest)

    /** The id of the listed route on the table, null when the one drawn is not in the list or there is none. */
    val selectedRouteId: StateFlow<String?> =
        combine(routePick, latestResponse) { pick, latest ->
            when (pick) {
                TerrainRoutePick.Latest -> latest?.logUuid
                is TerrainRoutePick.Stored -> pick.id
                TerrainRoutePick.None -> null
            }
        }
            .stateInWhileSubscribed(null)

    val route: StateFlow<TerrainRoute?> =
        combine(routePick, latestResponse, routes) { pick, latest, entries ->
            val latestRoute = latest?.let {
                TerrainRoute(it.forwardRoute.map(Int::toLong), it.returnRoute.map(Int::toLong))
            }
            terrainRouteFor(pick, latestRoute, entries)
        }
            .stateInWhileSubscribed(null)

    /** Draws the listed route [id], or with null takes the route off the table. */
    fun selectRoute(id: String?) {
        routePick.value = id?.let(TerrainRoutePick::Stored) ?: TerrainRoutePick.None
    }

    private val selectedNode = MutableStateFlow<Int?>(null)

    /** The card of the node picked on the table, null when none is or it has lost its position. */
    val nodeCard: StateFlow<SpatialNodeCard?> =
        combine(selectedNode, nodeRepository.nodeDBbyNum, nodeRepository.ourNodeInfo) { num, nodes, ours ->
            num?.let(nodes::get)?.let { spatialNodeCard(it, ours?.num) }
        }
            .stateInWhileSubscribed(null)

    /** Shows the card of node [id] as the table names it, or with null closes it. */
    fun selectNode(id: Long?) {
        selectedNode.value = id?.toInt()
    }

    val units: StateFlow<MeasurementSystem> = localeUnitsProvider.measurementSystem

    init {
        // A trace that has just come back takes the table over from whatever was picked.
        viewModelScope.launch { answers.collect { routePick.value = TerrainRoutePick.Latest } }
    }

    // Keyed by the local node, as the count follows the connected device's database.
    val unreadMessages: Flow<UnreadMessages> =
        settledUnreadMessages(nodeRepository.myNodeInfo.map { it?.myNodeNum }, packetRepository.getUnreadCountTotal())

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

    val ioDispatcher: CoroutineDispatcher = dispatchers.io

    // Made on first use: the store touches the disk, and this composes on phones too.
    private val store by lazy { OfflineRegionStore(File(application.filesDir, OfflineRegionStore.DIRECTORY)) }

    val buildings: TerrainBuildingSource =
        TerrainBuildingSource(
            attribution = OfflineRegionExtractor.ATTRIBUTION,
            available = { withContext(dispatchers.io) { OfflineBuildings.available(store) } },
            footprints = { bounds -> withContext(dispatchers.io) { OfflineBuildings.footprints(bounds, store) } },
            places =
            TerrainPlaceSource(
                attribution = OfflineRegionExtractor.ATTRIBUTION,
                available = { withContext(dispatchers.io) { OfflinePlaces.available(store) } },
                labels = { bounds -> withContext(dispatchers.io) { OfflinePlaces.labels(bounds, store) } },
            ),
        )

    /** The downloaded regions' terrain, read when a terrain build starts, which is the keeper's cue too. */
    val terrainRegions: suspend () -> List<RegionTerrain> = {
        terrainKeeper.tableOpened()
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
