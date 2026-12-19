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
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import co.touchlab.kermit.Logger
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.Named
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okio.FileSystem
import okio.Path.Companion.toPath
import org.meshtastic.app.map.offline.pmtiles.OfflineRegion
import org.meshtastic.app.map.offline.pmtiles.OfflineRegionExtractor
import org.meshtastic.app.map.offline.pmtiles.OfflineRegionStore
import org.meshtastic.core.common.di.ApplicationCoroutineScope
import org.meshtastic.core.common.di.PROCESS_LIFECYCLE
import org.meshtastic.core.common.util.nowMillis
import org.meshtastic.core.common.util.nowSeconds
import org.meshtastic.core.common.util.safeCatching
import org.meshtastic.core.di.CoroutineDispatchers
import org.meshtastic.core.repository.MapPrefs
import org.meshtastic.core.repository.NodeRepository
import org.meshtastic.core.repository.ServiceRepository
import org.meshtastic.feature.map.terrain.GeoBounds
import org.meshtastic.feature.map.terrain.TerrainDownloadState
import org.meshtastic.feature.map.terrain.TerrainRegionExtractor
import org.meshtastic.feature.map.terrain.TerrainTileStore
import org.meshtastic.feature.map.terrain.spatial.LatLon
import org.meshtastic.feature.map.terrain.spatial.SpatialNodeSnapshot
import org.meshtastic.feature.map.terrain.spatial.SpatialOfflineRegion
import org.meshtastic.feature.map.terrain.spatial.SpatialStorageLimits
import org.meshtastic.feature.map.terrain.spatial.SpatialTerrainAutoDecision
import org.meshtastic.feature.map.terrain.spatial.SpatialTerrainKeep
import org.meshtastic.feature.map.terrain.spatial.SpatialTerrainKeeper
import org.meshtastic.feature.map.terrain.spatial.SpatialTerrainRegions
import org.meshtastic.sdk.ConnectionState
import java.io.File
import kotlin.uuid.Uuid

/**
 * Runs the 3D map's terrain keeper over the offline regions: its region is terrain only, is not counted against the
 * user's regions, and is sized against the same storage limit theirs are.
 */
@SingleIn(AppScope::class)
@Inject
class TerrainKeeperHost(
    private val application: Application,
    private val nodeRepository: NodeRepository,
    private val serviceRepository: ServiceRepository,
    mapPrefs: MapPrefs,
    private val dispatchers: CoroutineDispatchers,
    private val scope: ApplicationCoroutineScope,
    @Named(PROCESS_LIFECYCLE) private val processLifecycle: Lifecycle,
) : SpatialTerrainRegions {

    private val store by lazy { OfflineRegionStore(File(application.filesDir, OfflineRegionStore.DIRECTORY)) }

    private val keeper =
        SpatialTerrainKeeper(
            regions = this,
            nodes = ::meshNodes,
            enabled = { mapPrefs.terrainAutoDownload.value },
            radio = { nodeRepository.ourNodeInfo.value?.num.takeIf { connected() } },
            limits = LIMITS,
            nowMillis = { nowMillis },
        )

    /** Runs the app's own check for as long as the app is in the foreground. */
    fun start() {
        scope.launch {
            processLifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                withContext(dispatchers.default) { keeper.run() }
            }
        }
    }

    /** The 3D map is building its terrain, which is when the managed region is first made. */
    fun tableOpened() {
        scope.launch { keeper.tableOpened() }
    }

    private fun connected() = serviceRepository.connectionState.value == ConnectionState.Connected

    private fun meshNodes(): List<SpatialNodeSnapshot> {
        val ours = nodeRepository.ourNodeInfo.value?.num
        return nodeRepository.nodeDBbyNum.value.values
            .filter { it.validPosition != null }
            .map { SpatialNodeSnapshot(it.num.toLong(), LatLon(it.latitude, it.longitude), it.num == ours) }
    }

    override suspend fun list(): List<SpatialOfflineRegion> = withContext(dispatchers.io) {
        safeCatching { store.list() }
            .getOrDefault(emptyList())
            .map {
                SpatialOfflineRegion(
                    id = it.id,
                    bounds = GeoBounds(it.southLat, it.westLon, it.northLat, it.eastLon),
                    hasTerrain = it.hasTerrain,
                    hasBasemap = it.includesBasemap,
                    managedBy = it.managedBy,
                    createdMillis = it.createdAtEpochSeconds * MILLIS_PER_SECOND,
                    totalByteCount = it.storedBytes,
                )
            }
    }

    override suspend fun downloadManaged(bounds: GeoBounds): Boolean = withContext(dispatchers.io) {
        val id = Uuid.random().toString()
        val tiles = TerrainTileStore(FileSystem.SYSTEM, store.terrainDir(id).absolutePath.toPath())
        var kept = false
        try {
            kept =
                safeCatching {
                    val maxZoom = SpatialTerrainKeep.maxZoom(bounds, TerrainRegionExtractor.MAX_TILES)
                    val state = maxZoom?.let { TerrainRegionExtractor(tiles).download(bounds, it).last() }
                    state is TerrainDownloadState.Complete &&
                        state.tileCount > 0 &&
                        store.replaceManaged(
                            managedRegion(id, bounds, state),
                            OfflineRegionExtractor.MAX_TOTAL_BYTES,
                        )
                }
                    .getOrDefault(false)
        } finally {
            // Also on the keeper's timeout, which cancels this mid-download.
            if (!kept) withContext(NonCancellable) { safeCatching { tiles.deleteAll() } }
        }
        Logger.i { "Terrain keeper download ${if (kept) "kept" else "not kept"}" }
        kept
    }

    private fun managedRegion(id: String, bounds: GeoBounds, state: TerrainDownloadState.Complete) = OfflineRegion(
        id = id,
        southLat = bounds.south,
        westLon = bounds.west,
        northLat = bounds.north,
        eastLon = bounds.east,
        minZoom = 0,
        maxZoom = 0,
        tileCount = state.tileCount,
        byteSize = 0,
        createdAtEpochSeconds = nowSeconds,
        hasTerrain = true,
        terrainByteSize = state.byteSize,
        terrainHasRegionalDetail = state.hasRegionalDetail,
        terrainSourceArchives = state.archives,
        terrainDownloadedAtEpochSeconds = nowSeconds,
        managedBy = SpatialTerrainAutoDecision.MANAGER,
        includesBasemap = false,
    )

    private companion object {
        const val MILLIS_PER_SECOND = 1_000L
        val LIMITS =
            SpatialStorageLimits(
                maxRegionBytes = OfflineRegionExtractor.MAX_TOTAL_BYTES,
                maxTotalBytes = OfflineRegionExtractor.MAX_TOTAL_BYTES,
            )
    }
}
