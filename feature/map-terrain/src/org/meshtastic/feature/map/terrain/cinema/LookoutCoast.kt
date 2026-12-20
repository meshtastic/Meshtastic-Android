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

package org.meshtastic.feature.map.terrain.cinema

import org.meshtastic.core.common.util.Geodesy
import org.meshtastic.feature.map.terrain.GeoBounds
import org.meshtastic.feature.map.terrain.spatial.LatLon
import org.meshtastic.feature.map.terrain.spatial.LocalFrame
import org.meshtastic.feature.map.terrain.spatial.SpatialCircle
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * A coarse grid over the terrain, row-major from the north-west corner.
 *
 * @param heights the highest ground in each cell, where the sea reads as 0 m or below
 * @param covered whether the terrain has each cell at all
 * @param cellWidth a cell's width east to west, meters
 * @param cellHeight a cell's height north to south, meters
 */
class CoastGrid(
    val heights: FloatArray,
    val covered: BooleanArray,
    val columns: Int,
    val rows: Int,
    val cellWidth: Double,
    val cellHeight: Double,
) {
    internal val isValid: Boolean
        get() = columns > 0 && rows > 0 && heights.size == columns * rows && covered.size == heights.size

    /** Whether a cell is sea. Null off the grid or where the terrain does not reach. */
    internal fun isSea(column: Int, row: Int): Boolean? {
        val inside = column in 0 until columns && row in 0 until rows
        val index = row * columns + column
        return if (inside && covered[index]) heights[index] <= 0 else null
    }
}

/**
 * A cell a lighthouse could stand in.
 *
 * @param index the cell, row-major from the north-west corner
 * @param elevation the highest ground in it, meters
 * @param openBearings how many of [LookoutCoast.BEARINGS] directions look out over open water
 * @param facing the true bearing, degrees, of the middle of the widest stretch of open water
 */
data class CoastCandidate(val index: Int, val elevation: Float, val openBearings: Int, val facing: Double) {
    /** Open water first, and a high headland over a low spit. */
    val score: Float
        get() = openBearings + min(elevation, 100f) / 25
}

/** A headland the lighthouse can stand on, and the bearing of the open water it looks out on. */
data class Headland(val coordinate: LatLon, val elevation: Float, val facing: Double)

/** Finds where a lighthouse could stand: land at the water's edge that looks out over open sea. */
object LookoutCoast {
    /** The directions looked along from each cell, evenly round. */
    const val BEARINGS = 32

    /** How far out along each direction the water has to reach. */
    const val REACH_METERS = 6_000.0

    /** The share of a direction's covered cells that have to be sea for it to count as open water. */
    const val OPEN_SHARE = 0.9

    /** The least open water a candidate must look out on, in directions. */
    const val LEAST_OPEN = 4

    /** How many cells from the sea a candidate may be. */
    const val SHORE_CELLS = 2

    /** How far the lighthouse's floor stands above the ground. */
    const val STAND_HEIGHT_METERS = 24.0

    /** Headlands are at least this far apart. */
    const val SPACING_METERS = 3_000.0

    /** Enough headlands to choose from. */
    const val COUNT = 20
    private const val CELL_METERS = 250.0
    private const val FEWEST_CELLS = 48
    private const val MOST_CELLS = 600

    /** How many grid cells cover a side of the search box [meters] long. */
    fun cells(meters: Double): Int = (meters / CELL_METERS).toInt().coerceIn(FEWEST_CELLS, MOST_CELLS)

    /**
     * The box whose terrain is read for headlands in [box]: a headland at its edge looks out over sea past it, so it is
     * grown by [REACH_METERS] on every side, as far as the terrain in [limit] goes.
     */
    fun searchBounds(box: GeoBounds, limit: GeoBounds): GeoBounds {
        val dLat = REACH_METERS / Geodesy.METERS_PER_DEGREE_LATITUDE
        val dLon = dLat / max(MIN_COS_LATITUDE, cos((box.south + box.north) / 2 * PI / DEGREES_PER_HALF_TURN))
        return GeoBounds(
            south = max(limit.south, box.south - dLat),
            west = max(limit.west, box.west - dLon),
            north = min(limit.north, box.north + dLat),
            east = min(limit.east, box.east + dLon),
        )
    }

    /** The land cells near the sea that look out over open water, best first. */
    fun candidates(grid: CoastGrid): List<CoastCandidate> {
        if (!grid.isValid) return emptyList()
        val step = min(grid.cellWidth, grid.cellHeight)
        val samples = max(2, (REACH_METERS / step).toInt())
        // Each direction's walk, as cell offsets out to the reach. East is +column; north is -row.
        val walks =
            List(BEARINGS) { b ->
                val angle = b.toDouble() / BEARINGS * 2 * PI
                List(samples) { k ->
                    val distance = (k + 1) * step
                    nearestCell(sin(angle) * distance / grid.cellWidth) to
                        nearestCell(-cos(angle) * distance / grid.cellHeight)
                }
            }
        val found = ArrayList<CoastCandidate>()
        for (index in grid.heights.indices) {
            val column = index % grid.columns
            val row = index / grid.columns
            if (grid.isSea(column, row) != false || !nearSea(grid, column, row)) continue
            val open = walks.map { isOpen(grid, column, row, it) }
            val count = open.count { it }
            if (count >= LEAST_OPEN) found.add(CoastCandidate(index, grid.heights[index], count, facing(open)))
        }
        return found.sortedByDescending { it.score }
    }

    /** Rounds half away from zero, so a walk west or north steps as one east or south does. */
    private fun nearestCell(cells: Double): Int = if (cells < 0) -(-cells).roundToInt() else cells.roundToInt()

    /** Whether a walk out from a cell is over open water. Half of it at least has to be in the terrain. */
    private fun isOpen(grid: CoastGrid, column: Int, row: Int, walk: List<Pair<Int, Int>>): Boolean {
        val cells = walk.mapNotNull { (dx, dy) -> grid.isSea(column + dx, row + dy) }
        return cells.size * 2 >= walk.size && cells.count { it } >= OPEN_SHARE * cells.size
    }

    private fun nearSea(grid: CoastGrid, column: Int, row: Int): Boolean = (-SHORE_CELLS..SHORE_CELLS).any { dy ->
        (-SHORE_CELLS..SHORE_CELLS).any { dx -> grid.isSea(column + dx, row + dy) == true }
    }

    /**
     * The true bearing of the middle of the longest run of open directions, going round past north. North when every
     * direction is open, or none.
     */
    fun facing(open: List<Boolean>): Double {
        val count = open.size
        val closed = open.indexOf(false)
        var bestStart = 0
        var bestLength = 0
        if (closed >= 0) {
            // Start just after a closed direction, so no run is split across the end of the list.
            var runStart = 0
            var runLength = 0
            for (offset in 1..count) {
                val index = (closed + offset) % count
                if (!open[index]) {
                    runLength = 0
                    continue
                }
                if (runLength == 0) runStart = index
                runLength++
                if (runLength > bestLength) {
                    bestStart = runStart
                    bestLength = runLength
                }
            }
        }
        return if (bestLength == 0) {
            0.0
        } else {
            (bestStart + (bestLength - 1) / 2.0) / count * FULL_TURN_DEGREES % FULL_TURN_DEGREES
        }
    }

    /**
     * The headlands to offer from [candidates] of a grid of [columns] by [rows] cells over [bounds]: best first, at
     * least [spacing] apart, inside [area] when one is given, at most [count]. Each is at its cell's middle, which the
     * caller moves to the highest ground in the cell.
     */
    fun headlands(
        candidates: List<CoastCandidate>,
        bounds: GeoBounds,
        columns: Int,
        rows: Int,
        area: SpatialCircle? = null,
        count: Int = COUNT,
        spacing: Double = SPACING_METERS,
    ): List<Headland> {
        val chosen = ArrayList<Headland>()
        for (candidate in candidates) {
            if (chosen.size >= count) break
            val coordinate =
                LatLon(
                    bounds.north - (bounds.north - bounds.south) * (candidate.index / columns + CELL_CENTER) / rows,
                    bounds.west + (bounds.east - bounds.west) * (candidate.index % columns + CELL_CENTER) / columns,
                )
            val frame = LocalFrame(coordinate)
            val clear = chosen.none { frame.of(it.coordinate).length < spacing }
            if (clear && area?.contains(coordinate) != false) {
                chosen.add(Headland(coordinate, candidate.elevation, candidate.facing))
            }
        }
        return chosen
    }
}

private const val MIN_COS_LATITUDE = 0.01
private const val DEGREES_PER_HALF_TURN = 180
private const val FULL_TURN_DEGREES = 360
private const val CELL_CENTER = 0.5
