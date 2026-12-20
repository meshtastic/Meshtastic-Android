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

import org.meshtastic.feature.map.terrain.spatial.LatLon
import org.meshtastic.feature.map.terrain.spatial.SpatialUnits.DEG
import org.meshtastic.feature.map.terrain.spatial.Vec3
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** What a lookout room stands on: a summit for the fire lookout, a headland for the lighthouse. */
enum class LookoutSiteKind(val standHeight: Double) {
    SUMMIT(SUMMIT_STAND_HEIGHT),
    COAST(LookoutCoast.STAND_HEIGHT_METERS),
}

/** A place a lookout room stands, its ground's height above sea level, and for a headland the bearing it faces. */
data class LookoutSite(
    val coordinate: LatLon,
    val elevation: Float,
    val kind: LookoutSiteKind,
    val facing: Double? = null,
)

/** How prominent a summit has to be to make the fire lookout's list. */
object LookoutSummitBar {
    /** Prominence bars in meters, strictest first: real mountains, then hills, then bumps. */
    val STEPS: List<Float> = listOf(300f, 150f, 50f, 0f)

    /** Enough summits to choose from; the bar is lowered until this many clear it. */
    const val ENOUGH = 10

    /** The strictest bar at least [ENOUGH] of [prominences] clear, or the lowest bar. */
    fun bar(prominences: List<Float>): Float =
        STEPS.firstOrNull { least -> prominences.count { it >= least } >= ENOUGH } ?: STEPS.last()
}

/** The highest ground in each cell of a coarse grid, row-major from the north-west corner. */
class HighGrid(val heights: FloatArray, val covered: BooleanArray, val columns: Int, val rows: Int)

/** A local top in a [HighGrid], and how far it rises above the saddle joining it to higher ground. */
data class LookoutPeak(val index: Int, val elevation: Float, val prominence: Float)

/** Finds the summits in a grid by prominence, so the list is not filled with one mountain's shoulders. */
object LookoutPeaks {
    /**
     * Every local top in [grid] with its prominence, highest first. The water is lowered over the grid a cell at a
     * time; each top is an island until it joins a taller one, and the height the two join at is the saddle.
     */
    fun prominent(grid: HighGrid): List<LookoutPeak> {
        val count = grid.heights.size
        val order = (0 until count).filter { grid.covered[it] }.sortedByDescending { grid.heights[it] }
        val parent = IntArray(count) { -1 }
        val top = IntArray(count)
        val prominence = FloatArray(count)
        val tops = ArrayList<Int>()
        fun root(cell: Int): Int {
            var found = cell
            while (parent[found] != found) found = parent[found]
            var walk = cell
            while (parent[walk] != found) {
                val next = parent[walk]
                parent[walk] = found
                walk = next
            }
            return found
        }
        for (cell in order) {
            parent[cell] = cell
            top[cell] = cell
            var joined = false
            for (neighbor in neighbors(cell, grid).filter { parent[it] != -1 }) {
                joined = true
                val mine = root(cell)
                val theirs = root(neighbor)
                if (mine == theirs) continue
                // The lower island drowns into the taller one at this cell's height; on a tie the first keeps its top.
                val mineTaller = grid.heights[top[mine]] > grid.heights[top[theirs]]
                val taller = if (mineTaller) mine else theirs
                val lower = if (mineTaller) theirs else mine
                prominence[top[lower]] = grid.heights[top[lower]] - grid.heights[cell]
                parent[lower] = taller
            }
            if (!joined) tops += cell
        }
        return tops
            .map { cell ->
                val highest = root(cell) == cell && top[cell] == cell
                LookoutPeak(cell, grid.heights[cell], if (highest) grid.heights[cell] else prominence[cell])
            }
            .sortedByDescending { it.elevation }
    }

    private fun neighbors(cell: Int, grid: HighGrid): List<Int> {
        val column = cell % grid.columns
        val row = cell / grid.columns
        return (-1..1)
            .flatMap { dr -> (-1..1).map { dc -> dr to dc } }
            .filter { (dr, dc) ->
                (dr != 0 || dc != 0) && row + dr in 0 until grid.rows && column + dc in 0 until grid.columns
            }
            .map { (dr, dc) -> (row + dr) * grid.columns + column + dc }
    }
}

/**
 * Real terrain seen from a lookout room: sampled in rings round the site and placed by its true bearing and angle above
 * the horizon from the seated eye, then pushed out along those lines of sight to between the room and the sky.
 */
object LookoutView {
    /** Rings of samples from the room out to the edge of the downloaded area. */
    const val RINGS = 40

    /** Samples round each ring; with [RINGS] the ground stays under 10,000 vertices, the platform's patch budget. */
    const val SPOKES = 240
    const val INNER_RADIUS = 20.0
    const val MAX_RADIUS = 90_000.0

    /** The true bearing the room's front faces, so the painted sunset sits west-northwest. */
    const val FRONT_HEADING = 156.0

    /** Earth's radius with the usual allowance for refraction: far ridges sit below a flat horizon. */
    const val EARTH_RADIUS = 7_450_000.0

    /** The seated eye above the room's floor. */
    const val EYE_HEIGHT = 1.15

    /** Within this of the site the tower's footing cuts the ground flat under its floor. */
    const val FOOTING_RADIUS = 40.0

    /** The seated eye's elevation above sea level in a room standing on [site]. */
    fun eyeElevation(site: LookoutSite): Double = site.elevation + site.kind.standHeight + EYE_HEIGHT

    /** How far out a point [distance] meters away is drawn: past the room sphere, short of the sky, in order. */
    fun depth(distance: Double): Float = (NEAREST_DEPTH + DEPTH_SPAN * (1 - exp(-distance / DEPTH_FALLOFF))).toFloat()

    /** Ring [ring]'s distance from the site, spaced geometrically out to [outer]. */
    fun ringDistance(ring: Int, outer: Double): Double =
        INNER_RADIUS * (outer / INNER_RADIUS).pow(ring.toDouble() / (RINGS - 1))

    /** The tile zoom a ring [distance] meters out is read at: finer near, coarser far. */
    fun zoom(distance: Double): Int = when {
        distance < NEAR_METERS -> NEAR_ZOOM
        distance < MIDDLE_METERS -> MIDDLE_ZOOM
        distance < FAR_METERS -> FAR_ZOOM
        else -> FARTHEST_ZOOM
    }

    /**
     * The unit direction, in the room's frame (front -z, y up), of a point at true [bearing] and horizontal [distance]
     * from the eye, [rise] meters above it before Earth's curve is taken off.
     */
    fun direction(bearing: Double, distance: Double, rise: Double, heading: Double = FRONT_HEADING): Vec3 {
        val azimuth = (bearing - heading) * DEG
        val drop = distance * distance / (2 * EARTH_RADIUS)
        val x = sin(azimuth) * distance
        val y = rise - drop
        val z = -cos(azimuth) * distance
        val length = sqrt(x * x + y * y + z * z)
        return Vec3((x / length).toFloat(), (y / length).toFloat(), (z / length).toFloat())
    }
}

/** The fire lookout's floor above its summit, as apple's tower stands. */
private const val SUMMIT_STAND_HEIGHT = 34.0
private const val NEAREST_DEPTH = 55
private const val DEPTH_SPAN = 845
private const val DEPTH_FALLOFF = 15_000
private const val NEAR_METERS = 1_500
private const val NEAR_ZOOM = 14
private const val MIDDLE_METERS = 6_000
private const val MIDDLE_ZOOM = 12
private const val FAR_METERS = 25_000
private const val FAR_ZOOM = 11
private const val FARTHEST_ZOOM = 10
