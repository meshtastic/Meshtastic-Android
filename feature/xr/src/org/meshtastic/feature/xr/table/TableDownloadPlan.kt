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
package org.meshtastic.feature.xr.table

import org.meshtastic.feature.map.terrain.GeoBounds
import org.meshtastic.feature.map.terrain.TerrainTileMath
import org.meshtastic.feature.map.terrain.spatial.contains

/** A downloaded basemap region the table can draw from: its [bounds] and the deepest zoom it holds. */
data class TableRegion(val bounds: GeoBounds, val maxZoom: Int)

/** A table area download's progress: running over [Running.completed] of [Running.total] tiles, or where it ended. */
sealed interface TableDownloadProgress {
    /** Still fetching tiles. */
    data class Running(val completed: Int, val total: Int) : TableDownloadProgress

    /** Kept as a region. */
    data object Done : TableDownloadProgress

    /** Nothing was kept. */
    data object Failed : TableDownloadProgress
}

/** What the table's download chip shows. */
enum class TableDownloadChip {
    Hidden,
    Offer,
    Running,
    Done,
    Retry,
}

/** Whether the table offers to download its area, and which zooms it asks for. */
object TableDownloadPlan {
    /** Protomaps puts every building in zoom 15, so deeper adds nothing the table draws. */
    const val MAX_ZOOM = 15

    /** [bounds] with longitudes in -180 until 180, as the downloader keeps them, so both count the same tiles. */
    fun area(bounds: GeoBounds): GeoBounds = bounds.copy(west = wrapped(bounds.west), east = wrapped(bounds.east))

    private fun wrapped(longitude: Double): Double =
        ((longitude + HALF_TURN) % FULL_TURN + FULL_TURN) % FULL_TURN - HALF_TURN

    /** Zooms 0 through the deepest whose tiles over [bounds], summed from zoom 0, stay within [maxTiles]. */
    fun zooms(bounds: GeoBounds, maxTiles: Int): IntRange? {
        var total = 0L
        var deepest = -1
        for (zoom in 0..MAX_ZOOM) {
            total += TerrainTileMath.tileCountAt(zoom, bounds)
            if (total > maxTiles) break
            deepest = zoom
        }
        return (0..deepest).takeIf { deepest >= 0 }
    }

    /** The zooms to download over [bounds], or null when one of [regions] already holds it that deep. */
    fun offer(bounds: GeoBounds, regions: List<TableRegion>, maxTiles: Int): IntRange? {
        val zooms = zooms(bounds, maxTiles) ?: return null
        return zooms.takeUnless { regions.any { it.bounds.contains(bounds) && it.maxZoom >= zooms.last } }
    }

    /** The chip for [progress]: an end shows only for a download [startedHere], and a running one always shows. */
    fun chip(progress: TableDownloadProgress?, startedHere: Boolean, offered: Boolean): TableDownloadChip = when {
        progress is TableDownloadProgress.Running -> TableDownloadChip.Running
        startedHere && progress == TableDownloadProgress.Done -> TableDownloadChip.Done
        startedHere && progress == TableDownloadProgress.Failed -> TableDownloadChip.Retry
        offered -> TableDownloadChip.Offer
        else -> TableDownloadChip.Hidden
    }

    private const val HALF_TURN = 180.0
    private const val FULL_TURN = 360.0
}
