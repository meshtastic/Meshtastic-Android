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

import org.meshtastic.feature.map.terrain.GeoBounds
import org.meshtastic.feature.map.terrain.TerrainTileMath
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.log2
import kotlin.math.max

/** The kinds of name on the terrain table, most important first: a city wins a spot over a town, a town over a lake. */
enum class PlaceKind {
    Region,
    City,
    Town,
    Water,
    Village,
    Suburb,
    Neighborhood,
}

/**
 * A name from the basemap to print on the terrain table.
 *
 * @param minZoom the basemap's `min_zoom`: the name is printed from this map zoom on
 * @param rank the basemap's `population_rank`: bigger places first within a kind
 */
data class PlaceLabel(val name: String, val position: LatLon, val kind: PlaceKind, val minZoom: Double, val rank: Int)

/** How a kind of name is set: size and letter spacing in points, weight as a CSS number. */
class PlaceStyle(
    val sizePoints: Float,
    val weight: Int = 400,
    val italic: Boolean = false,
    val uppercase: Boolean = false,
    val kernPoints: Float = 0f,
)

/** A name with its box on the canvas, in points from the table's center, x east and y south. */
class PlacedLabel(
    val label: PlaceLabel,
    val text: String,
    val centerX: Float,
    val centerY: Float,
    val width: Float,
    val height: Float,
)

/**
 * Which place and water names to print flat on the terrain table and where: the bigger places first, each where it is
 * clear of the ones already placed and inside the disk. Worked on a canvas of [CANVAS_POINTS] across the table.
 */
object SpatialPlaceLabels {
    /** Points across the table: a name is the size it has on a 2D map this wide. */
    const val CANVAS_POINTS = 1024f

    /** Clear space kept around each name, in points. */
    const val PADDING = 4f

    /** Names stay inside this share of the disk's radius, so none is cut by the bezel. */
    const val DISK_SHARE = 0.94f

    /** Most names on one table: they share one image. */
    const val MAX_LABELS = 48

    /** Most vector tiles read for one table's names: a target only, when a region's min zoom is deeper than that. */
    const val MAX_TILES = 64

    private const val TILE_POINTS = 256
    private const val FULL_TURN = 360.0

    /** Vector tiles are read at twice the canvas's resolution. */
    private const val TILE_ZOOM_AHEAD = 1

    private val ORDER = compareBy<PlaceLabel>({ it.kind }, { -it.rank }, { it.minZoom }, { it.name })

    /** The size, weight and case each kind is printed in. */
    fun style(kind: PlaceKind): PlaceStyle = when (kind) {
        PlaceKind.Region -> PlaceStyle(REGION_POINTS, uppercase = true, kernPoints = 2f)
        PlaceKind.City -> PlaceStyle(CITY_POINTS, weight = 600)
        PlaceKind.Town -> PlaceStyle(TOWN_POINTS, weight = 500)
        PlaceKind.Water -> PlaceStyle(WATER_POINTS, italic = true, kernPoints = 0.5f)
        PlaceKind.Village -> PlaceStyle(VILLAGE_POINTS)
        PlaceKind.Suburb -> PlaceStyle(SUBURB_POINTS, weight = 500, uppercase = true, kernPoints = 1.2f)
        PlaceKind.Neighborhood -> PlaceStyle(NEIGHBORHOOD_POINTS, weight = 500, uppercase = true, kernPoints = 1f)
    }

    /** The 2D map zoom that draws [bounds] [canvasPoints] wide: a name shows when its `min_zoom` is at most this. */
    fun styleZoom(bounds: GeoBounds, canvasPoints: Float = CANVAS_POINTS): Double {
        val lonSpan = max(bounds.east - bounds.west, MIN_LON_SPAN_DEGREES)
        return log2(canvasPoints / TILE_POINTS * FULL_TURN / lonSpan)
    }

    /** The zoom of [zooms] to read names at: the one drawn for [bounds], lowered until it takes [maxTiles] tiles. */
    fun tileZoom(bounds: GeoBounds, zooms: IntRange, maxTiles: Int = MAX_TILES): Int {
        var zoom = (floor(styleZoom(bounds)).toInt() + TILE_ZOOM_AHEAD).coerceIn(zooms)
        while (zoom > zooms.first && TerrainTileMath.tileCountAt(zoom, bounds) > maxTiles) zoom--
        return zoom
    }

    /**
     * The names to print at [zoom], most important first, each inside the disk of [radius] points and clear of the ones
     * before it.
     *
     * @param point where a coordinate is on the canvas
     * @param measure a text's width and height in points when set in a style
     * @param maxWidth the widest name that can be printed, in points: a wider one is skipped and takes no space
     */
    fun place(
        labels: List<PlaceLabel>,
        zoom: Double,
        radius: Float,
        point: (LatLon) -> Vec2,
        measure: (String, PlaceStyle) -> Vec2,
        maxLabels: Int = MAX_LABELS,
        maxWidth: Float = Float.POSITIVE_INFINITY,
    ): List<PlacedLabel> {
        val placed = ArrayList<PlacedLabel>()
        for (label in labels.filter { it.minZoom <= zoom }.sortedWith(ORDER)) {
            if (placed.size == maxLabels) break
            val style = style(label.kind)
            val text = if (style.uppercase) label.name.uppercase() else label.name
            val size = measure(text, style)
            val center = point(label.position)
            val candidate = PlacedLabel(label, text, center.x, center.y, size.x, size.y)
            val fits = size.x <= maxWidth && candidate.isInside(radius * DISK_SHARE)
            if (fits && placed.none { it.crowds(candidate) }) placed += candidate
        }
        return placed
    }

    private fun PlacedLabel.isInside(radius: Float): Boolean =
        hypot(abs(centerX) + width / 2, abs(centerY) + height / 2) <= radius

    /** Whether the two boxes, each grown by [PADDING], overlap. */
    private fun PlacedLabel.crowds(other: PlacedLabel): Boolean =
        abs(centerX - other.centerX) < (width + other.width) / 2 + 2 * PADDING &&
            abs(centerY - other.centerY) < (height + other.height) / 2 + 2 * PADDING
}

private const val REGION_POINTS = 13f
private const val CITY_POINTS = 15f
private const val TOWN_POINTS = 13f
private const val WATER_POINTS = 12f
private const val VILLAGE_POINTS = 11.5f
private const val SUBURB_POINTS = 11f
private const val NEIGHBORHOOD_POINTS = 10f
private const val MIN_LON_SPAN_DEGREES = 1e-9
