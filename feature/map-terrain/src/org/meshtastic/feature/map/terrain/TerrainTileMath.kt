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
package org.meshtastic.feature.map.terrain

import org.meshtastic.core.common.util.Geodesy
import kotlin.math.PI
import kotlin.math.asinh
import kotlin.math.atan
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.sinh
import kotlin.math.tan

/** A geographic bounding box, degrees. */
data class GeoBounds(val south: Double, val west: Double, val north: Double, val east: Double)

/** A single XYZ (google/osm-convention, not TMS) slippy-map tile index. */
data class TileIndex(val zoom: Int, val x: Int, val y: Int)

/** A point in geographic space, degrees — what [TerrainTileMath.lonLatAt] converts a tile-local position into. */
data class LonLat(val longitude: Double, val latitude: Double)

/**
 * Standard XYZ/slippy-map Web Mercator tile math. Depends on no map stack, so the terrain extractor, the Google
 * flavor's offline maps and MapLibre's node clustering share it.
 */
object TerrainTileMath {

    private const val MAX_LATITUDE = 85.05112878

    /** Where a point falls on the Web Mercator world, from 0.0 at the northwest corner to 1.0 on each axis. */
    fun worldFraction(latitude: Double, longitude: Double): Pair<Double, Double> {
        val clampedLat = latitude.coerceIn(-MAX_LATITUDE, MAX_LATITUDE)
        val latRad = clampedLat * PI / HALF_TURN_DEGREES
        val x = (longitude + FULL_TURN_DEGREES / 2) / FULL_TURN_DEGREES
        val y = (1.0 - asinh(tan(latRad)) / PI) / 2.0
        return x to y
    }

    fun tileAt(zoom: Int, latitude: Double, longitude: Double): TileIndex {
        val n = 2.0.pow(zoom)
        val max = (n - 1).toInt()
        val (x, y) = worldFraction(latitude, longitude)
        return TileIndex(zoom, (x * n).toInt().coerceIn(0, max), (y * n).toInt().coerceIn(0, max))
    }

    /** Where a point falls in fractional tile units at [zoom], as (x, y): `x = 3.25` is a quarter into column 3. */
    fun tilePosition(zoom: Int, latitude: Double, longitude: Double): Pair<Double, Double> {
        val n = 2.0.pow(zoom)
        val (x, y) = worldFraction(latitude, longitude)
        return x * n to y * n
    }

    /** Column [x] wrapped into the columns at [zoom], so a column past either side of ±180 names a real tile. */
    fun wrappedColumn(zoom: Int, x: Int): Int {
        val n = 1 shl zoom
        return (x % n + n) % n
    }

    /**
     * The x-index ranges [tilesAt] must enumerate for [bounds] at [zoom] — normally a single `[west.x, east.x]` range,
     * but split into two (`[west.x, maxX]` and `[0, east.x]`) when [bounds] crosses the antimeridian (e.g. west=170,
     * east=-170 — real for Fiji, or Chukotka/Alaska): a plain `IntRange` with `start > end` is empty in Kotlin, which
     * would otherwise silently enumerate zero tiles for a real, valid region.
     */
    private fun xRangesAt(zoom: Int, northwest: TileIndex, southeast: TileIndex): List<IntRange> =
        if (northwest.x <= southeast.x) {
            listOf(northwest.x..southeast.x)
        } else {
            listOf(northwest.x..(1 shl zoom) - 1, 0..southeast.x)
        }

    /** Every tile in [bounds] at [zoom], inclusive of both corners' own tiles. Antimeridian-aware — see [xRangesAt]. */
    fun tilesAt(zoom: Int, bounds: GeoBounds): List<TileIndex> {
        val northwest = tileAt(zoom, bounds.north, bounds.west)
        val southeast = tileAt(zoom, bounds.south, bounds.east)
        val tiles = mutableListOf<TileIndex>()
        for (xRange in xRangesAt(zoom, northwest, southeast)) {
            for (x in xRange) {
                for (y in northwest.y..southeast.y) {
                    tiles += TileIndex(zoom, x, y)
                }
            }
        }
        return tiles
    }

    /**
     * How many tiles [tilesAt] would return for [zoom]/[bounds], computed from the two corner indices rather than by
     * materializing the list — stays O(1) per zoom regardless of how large the actual count is. Shared by
     * [TerrainRegionExtractor] (to bound memory before enumerating) and `:feature:map-maplibre`'s own pre-download
     * estimate shown in the layers sheet.
     */
    fun tileCountAt(zoom: Int, bounds: GeoBounds): Long {
        val northwest = tileAt(zoom, bounds.north, bounds.west)
        val southeast = tileAt(zoom, bounds.south, bounds.east)
        val rows = (southeast.y - northwest.y + 1).coerceAtLeast(0)
        val columns =
            xRangesAt(zoom, northwest, southeast).sumOf { range -> (range.last - range.first + 1).coerceAtLeast(0) }
        return columns.toLong() * rows.toLong()
    }

    /** The tile at [zoom] that contains [tile]; [zoom] must not be deeper than [tile]'s own. */
    fun ancestorAt(zoom: Int, tile: TileIndex): TileIndex {
        require(zoom in 0..tile.zoom) { "z$zoom is not an ancestor zoom of z${tile.zoom}" }
        val shift = tile.zoom - zoom
        return TileIndex(zoom, tile.x shr shift, tile.y shr shift)
    }

    /**
     * Inverse of [tileAt]: the geographic point at a fractional position within [tile] — [localX]/[localY] in the
     * tile's own `[0,1]×[0,1]` unit square, the same convention [ContourPoint] uses. Needed to place contour geometry
     * (which [ContourGenerator] emits tile-local) on a real map; nothing here needed the inverse before.
     *
     * Standard inverse spherical Web Mercator — the mirror of [tileAt]'s own `asinh(tan(...))` forward transform.
     */
    fun lonLatAt(tile: TileIndex, localX: Float, localY: Float): LonLat =
        lonLatAt(tile.zoom, (tile.x + localX).toDouble(), (tile.y + localY).toDouble())

    /** [lonLatAt] for a point given in fractional tile units at [zoom], e.g. `x = 3.25` is a quarter into column 3. */
    fun lonLatAt(zoom: Int, tileX: Double, tileY: Double): LonLat {
        val n = 2.0.pow(zoom)
        val x = tileX / n
        val y = tileY / n
        val longitude = x * FULL_TURN_DEGREES - FULL_TURN_DEGREES / 2
        val latitudeRadians = atan(sinh(PI * (1.0 - 2.0 * y)))
        val latitude = latitudeRadians * HALF_TURN_DEGREES / PI
        return LonLat(longitude = longitude, latitude = latitude)
    }

    /** Ground meters between samples of a tile row's center latitude, at [zoom] with [tileSize] samples per tile. */
    fun metersPerPixel(zoom: Int, tileY: Int, tileSize: Int): Double {
        val latitudeRadians = lonLatAt(zoom, 0.0, tileY + ROW_CENTER).latitude * PI / HALF_TURN_DEGREES
        return Geodesy.WEB_MERCATOR_EQUATOR_M * cos(latitudeRadians) / (tileSize * 2.0.pow(zoom))
    }

    private const val ROW_CENTER = 0.5
    private const val HALF_TURN_DEGREES = 180.0
    private const val FULL_TURN_DEGREES = 360.0
}

/**
 * This box grown outward to whole tile edges at [zoom], with [epsilon] tiles of slack so an edge already on a tile line
 * stays put.
 */
fun GeoBounds.snappedToTiles(zoom: Int, epsilon: Double = TILE_EDGE_SLACK): GeoBounds {
    val (left, top) = TerrainTileMath.tilePosition(zoom, north, west)
    val (right, bottom) = TerrainTileMath.tilePosition(zoom, south, east)
    val northwest = TerrainTileMath.lonLatAt(zoom, floor(left + epsilon), floor(top + epsilon))
    val southeast = TerrainTileMath.lonLatAt(zoom, ceil(right - epsilon), ceil(bottom - epsilon))
    return GeoBounds(
        south = southeast.latitude,
        west = northwest.longitude,
        north = northwest.latitude,
        east = southeast.longitude,
    )
}

private const val TILE_EDGE_SLACK = 1e-9
