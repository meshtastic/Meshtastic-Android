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

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.meshtastic.core.common.util.Geodesy
import org.meshtastic.feature.map.terrain.ElevationTile
import org.meshtastic.feature.map.terrain.GeoBounds
import org.meshtastic.feature.map.terrain.TerrainTileMath
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Where the spatial map reads elevation from: the terrain store in the app, a synthetic source in tests. */
interface ElevationTileSource {
    suspend fun elevationTile(z: Int, x: Int, y: Int): ElevationTile?

    /** The ground the tile's archive covers, null when nothing holds it. */
    suspend fun coverage(z: Int, x: Int, y: Int): GeoBounds?

    /** The finest zoom any configured archive carries, null with no archives. */
    suspend fun finestDataZoom(): Int?
}

/** Tile-grid math the height grid samples through. */
object TerrainSampling {
    const val TILE_SIZE = 256

    /** A coordinate located within a tile grid: the tile indices plus the sample-centered pixel position inside it. */
    data class TilePixel(val x: Int, val y: Int, val px: Double, val py: Double)

    fun tilePixel(latitude: Double, longitude: Double, z: Int, size: Int): TilePixel {
        val clamped = longitude.coerceIn(-HALF_TURN_DEGREES, HALF_TURN_DEGREES)
        val (xt, yt) = TerrainTileMath.tilePosition(z, latitude, clamped)
        val maxIndex = (1 shl z) - 1
        val x = floor(xt).toInt().coerceIn(0, maxIndex)
        val y = floor(yt).toInt().coerceIn(0, maxIndex)
        return TilePixel(x, y, (xt - x) * size - HALF_TEXEL, (yt - y) * size - HALF_TEXEL)
    }

    /** Bilinear elevation at a sample-centered pixel position, edge-clamped. */
    fun sample(tile: ElevationTile, px: Double, py: Double): Float {
        val x0 = floor(px).toInt()
        val y0 = floor(py).toInt()
        val tx = (px - x0).toFloat()
        val ty = (py - y0).toFloat()
        val p00 = tile.elevationAt(x0, y0)
        val p10 = tile.elevationAt(x0 + 1, y0)
        val p01 = tile.elevationAt(x0, y0 + 1)
        val p11 = tile.elevationAt(x0 + 1, y0 + 1)
        val top = p00 + (p10 - p00) * tx
        val bottom = p01 + (p11 - p01) * tx
        return top + (bottom - top) * ty
    }

    /** Ground meters between samples of a tile at the given zoom and row. */
    fun metersPerSample(z: Int, y: Int, size: Int): Double = TerrainTileMath.metersPerPixel(z, y, size)

    fun equatorMeters(): Double = Geodesy.WEB_MERCATOR_EQUATOR_M

    /** Half a texel: sample centers sit this far in from a pixel's edge. */
    const val HALF_TEXEL = 0.5

    private const val HALF_TURN_DEGREES = 180.0
}

/** Elevations sampled on a regular lon/lat grid over a box: the ground the terrain mesh is built on. */
class SpatialHeightGrid(
    val columns: Int,
    val rows: Int,
    /** Row-major, north to south, west to east. Meters above sea level. */
    val heights: FloatArray,
    val covered: BooleanArray,
    /** Lowest covered height after cleaning (meters); 0 with no coverage. */
    val baseElevation: Float,
    val maxElevation: Float,
) {
    /** How many vertices across and down, and which tile zoom to read them from. */
    data class Plan(val columns: Int, val rows: Int, val samplingZoom: Int) {
        val triangleCount: Int
            get() = 2 * (columns - 1) * (rows - 1)
    }

    val hasAnyTerrain: Boolean
        get() = covered.any { it }

    /** Cleaned, then bilinear height at a fraction across the grid (0..1 west to east, 0..1 north to south). */
    fun height(u: Double, v: Double): Float {
        val x = u.coerceIn(0.0, 1.0) * (columns - 1)
        val y = v.coerceIn(0.0, 1.0) * (rows - 1)
        val x0 = min(x.toInt(), columns - 2)
        val y0 = min(y.toInt(), rows - 2)
        val tx = (x - x0).toFloat()
        val ty = (y - y0).toFloat()
        val p00 = heights[y0 * columns + x0]
        val p10 = heights[y0 * columns + x0 + 1]
        val p01 = heights[(y0 + 1) * columns + x0]
        val p11 = heights[(y0 + 1) * columns + x0 + 1]
        val top = p00 + (p10 - p00) * tx
        val bottom = p01 + (p11 - p01) * tx
        return top + (bottom - top) * ty
    }

    /**
     * Sea clamp, flat water (a cell whose 3x3 median is in the water band flattens, which removes isolated water
     * spikes; every other cell keeps its own height), then uncovered cells sit at the lowest covered height with a
     * short feathered slope into it.
     */
    fun cleaned(featherCells: Int = DEFAULT_FEATHER_CELLS): SpatialHeightGrid {
        val count = columns * rows
        if (count == 0) return this
        val clamped = FloatArray(count) { if (covered[it]) max(heights[it], 0f) else 0f }
        val filtered = waterFlattened(clamped)
        var base = Float.MAX_VALUE
        var top = 0f
        for (index in 0 until count) {
            if (covered[index]) {
                base = min(base, filtered[index])
                top = max(top, filtered[index])
            }
        }
        if (base == Float.MAX_VALUE) base = 0f
        val distance = coverageDistance(featherCells)
        for (index in 0 until count) {
            if (!covered[index]) {
                filtered[index] = base
            } else if (featherCells > 0 && distance[index] < featherCells) {
                filtered[index] = base + (filtered[index] - base) * distance[index].toFloat() / featherCells
            }
        }
        return SpatialHeightGrid(columns, rows, filtered, covered, base, max(top, base))
    }

    /** [clamped] with each covered cell whose 3x3 median is in the water band set to sea level. */
    private fun waterFlattened(clamped: FloatArray): FloatArray {
        val filtered = clamped.copyOf()
        val window = FloatArray(MEDIAN_WINDOW)
        for (j in 0 until rows) {
            for (i in 0 until columns) {
                val index = j * columns + i
                if (covered[index]) {
                    fillWindow(window, clamped, i, j)
                    filtered[index] = if (medianOfNine(window) < WATER_BAND_METERS) 0f else clamped[index]
                }
            }
        }
        return filtered
    }

    /** The 3x3 neighborhood of cell ([i], [j]), edge-clamped, uncovered neighbors standing in as the cell itself. */
    private fun fillWindow(window: FloatArray, clamped: FloatArray, i: Int, j: Int) {
        val index = j * columns + i
        var n = 0
        for (dj in -1..1) {
            val jj = (j + dj).coerceIn(0, rows - 1)
            for (di in -1..1) {
                val neighbor = jj * columns + (i + di).coerceIn(0, columns - 1)
                window[n++] = if (covered[neighbor]) clamped[neighbor] else clamped[index]
            }
        }
    }

    /** Chamfer distance (in cells) from the nearest uncovered cell, two passes; unset with no feather. */
    private fun coverageDistance(featherCells: Int): IntArray {
        val far = Int.MAX_VALUE / 2
        val distance = IntArray(columns * rows) { if (covered[it]) far else 0 }
        if (distance.none { it == 0 } || featherCells <= 0) return distance
        for (j in 0 until rows) {
            for (i in 0 until columns) {
                val index = j * columns + i
                if (i > 0) distance[index] = min(distance[index], distance[index - 1] + 1)
                if (j > 0) distance[index] = min(distance[index], distance[index - columns] + 1)
            }
        }
        for (j in rows - 1 downTo 0) {
            for (i in columns - 1 downTo 0) {
                val index = j * columns + i
                if (i < columns - 1) distance[index] = min(distance[index], distance[index + 1] + 1)
                if (j < rows - 1) distance[index] = min(distance[index], distance[index + columns] + 1)
            }
        }
        return distance
    }

    /** The same ground on a grid at least [minimum] vertices across and down, read bilinearly. */
    fun upsampled(minimum: Int): SpatialHeightGrid {
        if (columns >= minimum && rows >= minimum) return this
        val newColumns = max(columns, minimum)
        val newRows = max(rows, minimum)
        val newHeights = FloatArray(newColumns * newRows)
        val newCovered = BooleanArray(newColumns * newRows)
        for (j in 0 until newRows) {
            val v = j.toDouble() / (newRows - 1)
            for (i in 0 until newColumns) {
                val u = i.toDouble() / (newColumns - 1)
                newHeights[j * newColumns + i] = height(u, v)
                val nearest = (v * (rows - 1)).roundToInt() * columns + (u * (columns - 1)).roundToInt()
                newCovered[j * newColumns + i] = covered[nearest]
            }
        }
        return SpatialHeightGrid(newColumns, newRows, newHeights, newCovered, baseElevation, maxElevation)
    }

    companion object {
        /**
         * Picks a grid that stays under the triangle budget and does not sample finer than twice the data resolution
         * (overzoomed tiles are just bilinear upsampling).
         */
        fun plan(frame: SpatialFrame, maxTriangles: Int = DEFAULT_MAX_TRIANGLES, dataMaxZoom: Int): Plan {
            val width = max(frame.widthMeters, 1.0)
            val depth = max(frame.depthMeters, 1.0)
            val aspect = width / depth
            val rowsMinusOne = max(1, sqrt(maxTriangles / (2 * aspect)).toInt())
            val columnsMinusOne = max(1, (aspect * rowsMinusOne).toInt())
            val budgetStep = max(width / columnsMinusOne, depth / rowsMinusOne)
            val dataStep =
                TerrainSampling.equatorMeters() * cos(frame.centerLatitude * PI / DEGREES_PER_HALF_TURN) /
                    (1 shl dataMaxZoom).toDouble() /
                    TerrainSampling.TILE_SIZE
            val step = max(budgetStep, dataStep / 2)
            val columns = max(2, (width / step).toInt() + 1)
            val rows = max(2, (depth / step).toInt() + 1)
            val pixel =
                TerrainSampling.tilePixel(
                    frame.centerLatitude,
                    frame.centerLongitude,
                    PLAN_START_ZOOM,
                    TerrainSampling.TILE_SIZE,
                )
            var zoom = PLAN_START_ZOOM
            while (zoom < min(dataMaxZoom + 2, PLAN_MAX_ZOOM)) {
                val y = pixel.y shl (zoom - PLAN_START_ZOOM)
                if (TerrainSampling.metersPerSample(zoom, y, TerrainSampling.TILE_SIZE) <= step) break
                zoom++
            }
            return Plan(columns, rows, zoom)
        }

        /**
         * Reads every vertex through the tiles at the plan's zoom, one tile fetch per tile. Vertices outside the
         * downloaded coverage are uncovered; the caller cleans and fills them.
         */
        suspend fun sample(frame: SpatialFrame, plan: Plan, source: ElevationTileSource): SpatialHeightGrid {
            val size = TerrainSampling.TILE_SIZE
            val z = plan.samplingZoom
            val bounds = frame.bounds
            val longitudes =
                List(plan.columns) {
                    LocalFrame.wrappedDegrees(bounds.west + (bounds.east - bounds.west) * it / (plan.columns - 1))
                }
            val latitudes = List(plan.rows) { bounds.north - (bounds.north - bounds.south) * it / (plan.rows - 1) }
            // tilePixel is separable: x/px depend on longitude only, y/py on latitude only.
            val columnPixels = longitudes.map { TerrainSampling.tilePixel(frame.centerLatitude, it, z, size) }
            val rowPixels = latitudes.map { TerrainSampling.tilePixel(it, frame.centerLongitude, z, size) }

            val heights = FloatArray(plan.columns * plan.rows)
            val covered = BooleanArray(plan.columns * plan.rows)
            val tiles = TileRowCache(source, z)
            for ((j, row) in rowPixels.withIndex()) {
                tiles.startRow(row.y)
                for ((i, column) in columnPixels.withIndex()) {
                    val entry = tiles.get(column.x)
                    if (entry != null && entry.second.contains(LatLon(latitudes[j], longitudes[i]))) {
                        val index = j * plan.columns + i
                        heights[index] = sampleScaled(entry.first, column, row, size)
                        covered[index] = true
                    }
                }
            }
            return SpatialHeightGrid(plan.columns, plan.rows, heights, covered, 0f, 0f)
        }

        /**
         * Pixels are in a [size]-pixel tile; a source may hand back a finer one (Mapterhorn's are 512). Scaled about
         * the texel's own edge, so the half-texel centering is not scaled with it.
         */
        private fun sampleScaled(
            tile: ElevationTile,
            column: TerrainSampling.TilePixel,
            row: TerrainSampling.TilePixel,
            size: Int,
        ): Float = TerrainSampling.sample(
            tile,
            (column.px + TerrainSampling.HALF_TEXEL) * tile.width / size - TerrainSampling.HALF_TEXEL,
            (row.py + TerrainSampling.HALF_TEXEL) * tile.height / size - TerrainSampling.HALF_TEXEL,
        )

        /** Median of nine values by a fixed comparison network, no sorting allocation per cell. */
        fun medianOfNine(v: FloatArray): Float {
            for (k in MEDIAN_NETWORK.indices step 2) {
                val lo = MEDIAN_NETWORK[k]
                val hi = MEDIAN_NETWORK[k + 1]
                if (v[lo] > v[hi]) {
                    val t = v[lo]
                    v[lo] = v[hi]
                    v[hi] = t
                }
            }
            return v[MEDIAN_INDEX]
        }

        private const val DEFAULT_FEATHER_CELLS = 6
        private const val DEFAULT_MAX_TRIANGLES = 400_000
        private const val MEDIAN_WINDOW = 9
        private const val MEDIAN_INDEX = 4

        /** A 3x3 median at or under this many meters is water. */
        private const val WATER_BAND_METERS = 0.5f
        private const val PLAN_START_ZOOM = 8
        private const val PLAN_MAX_ZOOM = 16
        private const val DEGREES_PER_HALF_TURN = 180.0

        /** Compare-and-swap pairs of the nine-input median network. */
        private val MEDIAN_NETWORK =
            intArrayOf(
                1,
                2,
                4,
                5,
                7,
                8,
                0,
                1,
                3,
                4,
                6,
                7,
                1,
                2,
                4,
                5,
                7,
                8,
                0,
                3,
                5,
                8,
                4,
                7,
                3,
                6,
                1,
                4,
                2,
                5,
                4,
                7,
                4,
                2,
                6,
                4,
                4,
                2,
            )
    }
}

/** One tile row's tiles and coverage, each fetched once; cleared when the row changes. */
private class TileRowCache(private val source: ElevationTileSource, private val z: Int) {
    private val tiles = HashMap<Int, Pair<ElevationTile, GeoBounds>?>()
    private var row = -1

    suspend fun startRow(y: Int) {
        if (y == row) return
        tiles.clear()
        row = y
        currentCoroutineContext().ensureActive()
    }

    suspend fun get(x: Int): Pair<ElevationTile, GeoBounds>? {
        if (tiles.containsKey(x)) return tiles[x]
        val coverage = source.coverage(z, x, row)
        val tile = if (coverage != null) source.elevationTile(z, x, row) else null
        return (if (coverage != null && tile != null) tile to coverage else null).also { tiles[x] = it }
    }
}
