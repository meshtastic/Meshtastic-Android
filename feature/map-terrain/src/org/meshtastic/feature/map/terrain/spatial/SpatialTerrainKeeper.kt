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
package org.meshtastic.feature.map.terrain.spatial

import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withTimeoutOrNull
import org.meshtastic.core.common.util.safeCatching
import org.meshtastic.feature.map.terrain.GeoBounds
import org.meshtastic.feature.map.terrain.MapterhornElevationTiles
import org.meshtastic.feature.map.terrain.MapterhornEndpoints
import org.meshtastic.feature.map.terrain.terrainTileCount

/** What keeps the 3D map's terrain on the device: which area, and how deep. */
object SpatialTerrainKeep {
    /**
     * What to download so terrain covers the mesh [nodes] show: nothing without a positioned node, and with [growOnly]
     * nothing until a managed region exists.
     */
    fun decide(
        nodes: List<SpatialNodeSnapshot>,
        regions: List<SpatialOfflineRegion>,
        backoff: SpatialTerrainBackoff,
        nowMillis: Long,
        growOnly: Boolean,
        limits: SpatialStorageLimits,
    ): SpatialTerrainAutoDecision {
        val box = SpatialMapArea.meshCircle(nodes)?.bounds ?: return SpatialTerrainAutoDecision.None
        return SpatialTerrainAutoDecision.make(
            box = box,
            regions = regions,
            isBusy = false,
            backoff = backoff,
            nowMillis = nowMillis,
            growOnly = growOnly,
            limits = limits,
            terrainOnly = true,
        )
    }

    /**
     * The deepest zoom whose terrain for [bounds] is at most [maxTiles] tiles, or null when none a region can stand in
     * from is. Only a small area starts from the regional high-resolution tier.
     */
    fun maxZoom(bounds: GeoBounds, maxTiles: Int): Int? {
        val deepest =
            if (SpatialTerrainAutoDecision.includesRegional(bounds)) {
                MapterhornEndpoints.REGIONAL_MAX_ZOOM
            } else {
                MapterhornEndpoints.GLOBAL_MAX_ZOOM
            }
        return (deepest downTo MapterhornElevationTiles.MIN_ZOOM).firstOrNull {
            terrainTileCount(bounds, it) <= maxTiles
        }
    }
}

/** The host's offline regions, as the keeper reads and grows them. */
interface SpatialTerrainRegions {
    suspend fun list(): List<SpatialOfflineRegion>

    /** Downloads terrain for [bounds] into a new managed region that replaces the older ones. False when it failed. */
    suspend fun downloadManaged(bounds: GeoBounds): Boolean
}

/**
 * Keeps the app-managed terrain region covering the mesh while Download Terrain Automatically is on. Only the 3D map
 * makes the region ([tableOpened]), so nothing downloads for someone who never opened it or deleted the region; the
 * app's own check ([run]) grows it. One download at a time, with one backoff between the two.
 */
class SpatialTerrainKeeper(
    private val regions: SpatialTerrainRegions,
    private val nodes: suspend () -> List<SpatialNodeSnapshot>,
    private val enabled: () -> Boolean,
    private val radio: () -> Int?,
    private val limits: SpatialStorageLimits,
    private val nowMillis: () -> Long,
) {
    // Touched by run's one coroutine only.
    private val schedule = SpatialTerrainCheckSchedule()
    private val downloading = Mutex()

    // Read and written while holding downloading.
    private var backoff = SpatialTerrainBackoff()

    /** Wakes every [TICK_MILLIS] and checks the mesh's area when the schedule says so, until cancelled. */
    suspend fun run(): Nothing {
        while (true) {
            delay(TICK_MILLIS)
            checkIfDue()
        }
    }

    private suspend fun checkIfDue() {
        val canCheck =
            enabled() &&
                !downloading.isLocked &&
                regions.list().any { it.managedBy == SpatialTerrainAutoDecision.MANAGER }
        if (!schedule.shouldCheck(nowMillis(), radio(), canCheck)) return
        // A failed read isn't an empty mesh: try again on the next tick.
        val mesh = safeCatching { nodes() }.getOrNull()
        if (mesh == null) schedule.undoLastCheck() else keep(mesh, growOnly = true)
    }

    /** The 3D map is building its terrain: makes the managed region when there is none, or grows it. */
    suspend fun tableOpened() {
        if (enabled()) keep(nodes(), growOnly = false)
    }

    private suspend fun keep(mesh: List<SpatialNodeSnapshot>, growOnly: Boolean) {
        if (!downloading.tryLock()) return
        try {
            val now = nowMillis()
            val target =
                SpatialTerrainKeep.decide(mesh, regions.list(), backoff, now, growOnly, limits).target ?: return
            val done = withTimeoutOrNull(DOWNLOAD_TIMEOUT_MILLIS) { regions.downloadManaged(target) } ?: false
            backoff = if (done) SpatialTerrainBackoff() else backoff.recordingFailure(target, nowMillis())
        } finally {
            downloading.unlock()
        }
    }

    companion object {
        /** How often [run] wakes. Most ticks only look at the schedule. */
        const val TICK_MILLIS = 30_000L
        const val DOWNLOAD_TIMEOUT_MILLIS = 900_000L
    }
}
