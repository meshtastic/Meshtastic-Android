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
import org.meshtastic.feature.map.terrain.ElevationTile
import org.meshtastic.feature.map.terrain.GeoBounds
import org.meshtastic.feature.map.terrain.TerrainTileMath
import org.meshtastic.feature.map.terrain.spatial.ElevationTileSource
import org.meshtastic.feature.map.terrain.spatial.LatLon
import org.meshtastic.feature.map.terrain.spatial.SpatialCircle
import org.meshtastic.feature.map.terrain.spatial.SpatialFrame
import org.meshtastic.feature.map.terrain.spatial.TerrainSampling
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min

/** Reads elevations for the lookout rooms, each tile once. A missing tile is no ground. */
class LookoutSampler(private val source: ElevationTileSource) {
    private val tiles = HashMap<Triple<Int, Int, Int>, ElevationTile?>()
    private var finest: Int? = null

    /** The ground at [coordinate] read at [zoom], or the source's finest if coarser; null where no tile has it. */
    suspend fun elevation(coordinate: LatLon, zoom: Int): Float? {
        val cap = finest ?: (source.finestDataZoom() ?: zoom).also { finest = it }
        val z = min(zoom, cap)
        val pixel = TerrainSampling.tilePixel(coordinate.latitude, coordinate.longitude, z, TerrainSampling.TILE_SIZE)
        val tile = tile(z, pixel.x, pixel.y) ?: return null
        return TerrainSampling.sample(tile, pixel.px, pixel.py)
    }

    /** The tile at [z]/[x]/[y], read once. */
    suspend fun tile(z: Int, x: Int, y: Int): ElevationTile? {
        val key = Triple(z, x, y)
        if (key !in tiles) tiles[key] = source.elevationTile(z, x, y)
        return tiles[key]
    }
}

/** Finds where the fire lookout and the lighthouse can stand in the downloaded terrain. */
object LookoutSearch {
    /** Summits and headlands stand at least this far apart. */
    const val SPACING_METERS = 3_000.0

    /** The coarse grid is read from tiles at this zoom. */
    const val GRID_ZOOM = 10

    /** A cell's top pixel this far over the next is a spike over water, and the next is taken. */
    const val SPIKE_METERS = 200f

    private const val CELL_METERS = 250.0
    private const val FEWEST_CELLS = 48
    private const val MOST_CELLS = 600
    private const val FINEST_ZOOM = 14
    private const val FALLBACK_ZOOM = 12

    /** How many cells across and down a grid over [bounds] has: about 250 m cells, 48 to 600 a side. */
    fun gridSize(bounds: GeoBounds): Pair<Int, Int> {
        val frame = SpatialFrame(bounds)
        return cells(frame.widthMeters) to cells(frame.depthMeters)
    }

    private fun cells(meters: Double) = (meters / CELL_METERS).toInt().coerceIn(FEWEST_CELLS, MOST_CELLS)

    /**
     * The highest ground in each cell of a [columns] by [rows] grid over [bounds], from every pixel of the tiles at
     * [zoom], so a narrow summit counts at its full height. Null where no tile has data.
     */
    suspend fun highestGrid(bounds: GeoBounds, columns: Int, rows: Int, zoom: Int, sampler: LookoutSampler): HighGrid? {
        val tops = CellTops(columns, rows)
        val size = TerrainSampling.TILE_SIZE
        val topLeft = TerrainSampling.tilePixel(bounds.north, bounds.west, zoom, size)
        val bottomRight = TerrainSampling.tilePixel(bounds.south, bounds.east, zoom, size)
        for (tileY in topLeft.y..bottomRight.y) {
            for (tileX in topLeft.x..bottomRight.x) {
                val tile = sampler.tile(zoom, tileX, tileY) ?: continue
                val cellColumns =
                    IntArray(tile.width) { px ->
                        val longitude =
                            TerrainTileMath.lonLatAt(zoom, tileX + (px + CENTER) / tile.width, tileY.toDouble())
                                .longitude
                        cell(longitude - bounds.west, bounds.east - bounds.west, columns)
                    }
                val cellRows =
                    IntArray(tile.height) { py ->
                        val latitude =
                            TerrainTileMath.lonLatAt(zoom, tileX.toDouble(), tileY + (py + CENTER) / tile.height)
                                .latitude
                        cell(bounds.north - latitude, bounds.north - bounds.south, rows)
                    }
                tops.add(tile, cellColumns, cellRows)
            }
        }
        return tops.grid()
    }

    /** Which of [cells] a point [offset] into a span [span] wide falls in, or -1 outside it. */
    private fun cell(offset: Double, span: Double, cells: Int): Int =
        if (offset < 0 || offset > span) -1 else min(cells - 1, (offset / span * cells).toInt())

    /** The highest and next highest pixel in each cell of a grid, and whether any pixel fell in it. */
    private class CellTops(private val columns: Int, private val rows: Int) {
        private val highest = FloatArray(columns * rows) { -Float.MAX_VALUE }
        private val second = FloatArray(columns * rows) { -Float.MAX_VALUE }
        private val covered = BooleanArray(columns * rows)

        fun add(tile: ElevationTile, cellColumns: IntArray, cellRows: IntArray) {
            for (py in 0 until tile.height) {
                val row = cellRows[py].takeIf { it >= 0 } ?: continue
                for (px in 0 until tile.width) {
                    val column = cellColumns[px].takeIf { it >= 0 } ?: continue
                    add(row * columns + column, tile.elevationAt(px, py))
                }
            }
        }

        private fun add(index: Int, elevation: Float) {
            covered[index] = true
            if (elevation > highest[index]) {
                second[index] = highest[index]
                highest[index] = elevation
            } else if (elevation > second[index]) {
                second[index] = elevation
            }
        }

        fun grid(): HighGrid? {
            if (covered.none { it }) return null
            val heights =
                FloatArray(columns * rows) { index ->
                    val top = highest[index]
                    val next = if (second[index] > -Float.MAX_VALUE) second[index] else top
                    if (!covered[index]) 0f else max(0f, if (top - next > SPIKE_METERS) next else top)
                }
            return HighGrid(heights, covered, columns, rows)
        }
    }

    /** The middle of cell [index] of a [columns] by [rows] grid over [bounds]. */
    fun cellCenter(index: Int, bounds: GeoBounds, columns: Int, rows: Int): LatLon = LatLon(
        bounds.north - (bounds.north - bounds.south) * (index / columns + CENTER) / rows,
        bounds.west + (bounds.east - bounds.west) * (index % columns + CENTER) / columns,
    )

    /**
     * The mountains in [bounds]: the highest peaks standing well clear of the ground round them, at least
     * [SPACING_METERS] apart, highest first, at most [count], inside [area] when given.
     */
    suspend fun summits(
        bounds: GeoBounds,
        source: ElevationTileSource,
        area: SpatialCircle? = null,
        count: Int = 20,
    ): List<LookoutSite> {
        val sampler = LookoutSampler(source)
        val (columns, rows) = gridSize(bounds)
        val grid = highestGrid(bounds, columns, rows, GRID_ZOOM, sampler) ?: return emptyList()
        val peaks = LookoutPeaks.prominent(grid)
        val least = LookoutSummitBar.bar(peaks.map { it.prominence })
        val frame = SpatialFrame(bounds)
        val cell = max(frame.widthMeters / columns, frame.depthMeters / rows)
        val zoom = min(FINEST_ZOOM, source.finestDataZoom() ?: FALLBACK_ZOOM)
        val coarse = ArrayList<LatLon>()
        val distinct = ArrayList<LookoutSite>()
        for (peak in peaks.filter { it.prominence >= least }) {
            val coordinate = cellCenter(peak.index, bounds, columns, rows)
            val fresh = distinct.size < count && coarse.none { apart(it, coordinate) < SPACING_METERS }
            if (fresh) coarse += coordinate
            val inArea = area == null || area.distanceMeters(coordinate) <= area.radiusMeters + cell * CELL_MARGIN
            if (!fresh || !inArea) continue
            val start = LookoutSite(coordinate, peak.elevation, LookoutSiteKind.SUMMIT)
            val steps = listOf(cell * CELL_MARGIN to SUMMIT_STEP) + SUMMIT_FINE_STEPS
            val site = refine(start, steps, zoom, sampler)
            if (area?.contains(site.coordinate) != false) keepHighest(distinct, site)
        }
        return distinct.sortedByDescending { it.elevation }
    }

    /** The headlands in [bounds] a lighthouse could stand on, best first, each facing the middle of its open water. */
    suspend fun headlands(
        bounds: GeoBounds,
        source: ElevationTileSource,
        area: SpatialCircle? = null,
        count: Int = 20,
    ): List<LookoutSite> {
        val sampler = LookoutSampler(source)
        val (columns, rows) = gridSize(bounds)
        val grid = highestGrid(bounds, columns, rows, GRID_ZOOM, sampler) ?: return emptyList()
        val frame = SpatialFrame(bounds)
        val cellWidth = frame.widthMeters / columns
        val cellHeight = frame.depthMeters / rows
        val candidates =
            LookoutCoast.candidates(CoastGrid(grid.heights, grid.covered, columns, rows, cellWidth, cellHeight))
        val zoom = min(FINEST_ZOOM, source.finestDataZoom() ?: FALLBACK_ZOOM)
        val half = max(cellWidth, cellHeight) / 2
        return LookoutCoast.headlands(
            candidates,
            bounds,
            columns,
            rows,
            area,
            count,
            SPACING_METERS,
        )
            .mapNotNull { headland ->
                val start = LookoutSite(headland.coordinate, headland.elevation, LookoutSiteKind.COAST, headland.facing)
                refine(start, listOf(half to COAST_STEP, COAST_FINE_REACH to FINE_STEP), zoom, sampler).takeIf {
                    it.elevation > 0
                }
            }
    }

    /** The highest point near [site] at [zoom], searched in grids of (reach, step) meters round the best so far. */
    private suspend fun refine(
        site: LookoutSite,
        steps: List<Pair<Double, Double>>,
        zoom: Int,
        sampler: LookoutSampler,
    ): LookoutSite {
        var best: LookoutSite? = null
        for ((reach, step) in steps) {
            val center = (best ?: site).coordinate
            val perLatitude = Geodesy.METERS_PER_DEGREE_LATITUDE
            val perLongitude = perLatitude * cos(center.latitude * DEG)
            val offsets = generateSequence(-reach) { it + step }.takeWhile { it <= reach }.toList()
            for (north in offsets) {
                for (east in offsets) {
                    val at = LatLon(center.latitude + north / perLatitude, center.longitude + east / perLongitude)
                    val elevation = sampler.elevation(at, zoom) ?: continue
                    if (elevation > (best?.elevation ?: -Float.MAX_VALUE)) {
                        best = site.copy(coordinate = at, elevation = elevation)
                    }
                }
            }
        }
        return best ?: site
    }

    /** Adds [site] to [distinct], or puts it in place of a lower one within [SPACING_METERS]. */
    private fun keepHighest(distinct: MutableList<LookoutSite>, site: LookoutSite) {
        val near = distinct.indexOfFirst { apart(it.coordinate, site.coordinate) < SPACING_METERS }
        if (near < 0) {
            distinct += site
        } else if (site.elevation > distinct[near].elevation) {
            distinct[near] = site
        }
    }

    private fun apart(a: LatLon, b: LatLon): Double = LocalMeters(a).of(b).length
}

private const val DEG = PI / 180

/** A pixel's or cell's middle, in its own units. */
private const val CENTER = 0.5

/** How far past a coarse cell's middle its summit may lie, in cells. */
private const val CELL_MARGIN = 1.5
private const val SUMMIT_STEP = 100.0
private const val MIDDLE_REACH = 120.0
private const val MIDDLE_STEP = 20.0
private const val FINE_REACH = 25.0
private const val FINE_STEP = 5.0
private const val COAST_STEP = 25.0
private const val COAST_FINE_REACH = 30.0
private val SUMMIT_FINE_STEPS = listOf(MIDDLE_REACH to MIDDLE_STEP, FINE_REACH to FINE_STEP)
