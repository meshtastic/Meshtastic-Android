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
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.tan

/**
 * Where a city room stands: on a roof, or on a sky deck hung off a tower's face.
 *
 * @param groundElevationMeters the ground under it, above sea level
 * @param buildingHeightMeters how tall the building it stands on is
 * @param facing for a sky deck, the true bearing in degrees it hangs out along; null on a roof
 */
data class RooftopSite(
    val coordinate: LatLon,
    val groundElevationMeters: Double,
    val buildingHeightMeters: Double,
    val facing: Double? = null,
) {
    val isSkyDeck: Boolean
        get() = facing != null

    /** The seated eye's height above sea level. */
    val eyeElevationMeters: Double
        get() = groundElevationMeters + buildingHeightMeters + EYE_HEIGHT_METERS

    private companion object {
        const val EYE_HEIGHT_METERS = 1.15
    }
}

/** How many flat pieces a wall is cut into, along it and up it. */
data class WallGrid(val across: Int, val up: Int)

/**
 * One building of the city round a rooftop.
 *
 * @param outline meters east and north of the site, counterclockwise, so each wall's outward side is to its right
 * @param bottomMeters where its walls start, above sea level
 * @param topMeters its roof, above sea level
 * @param distanceMeters from the site to its nearest corner
 * @param walls the pieces of the wall from each corner to the next
 */
data class CityBuilding(
    val outline: List<Meters>,
    val bottomMeters: Double,
    val topMeters: Double,
    val distanceMeters: Double,
    val walls: List<WallGrid>,
) {
    /** What it costs to draw: its roof, and two triangles for each piece of wall. */
    val triangles: Int
        get() = outline.size - 2 + walls.sumOf { 2 * it.across * it.up }
}

/** Which of the basemap's buildings stand round a city room, and how finely each is drawn. */
object RooftopCity {
    /** Buildings this far from the rooftop are drawn. From a tall roof they are down near the horizon by then. */
    const val RADIUS_METERS = 3_500.0

    /** Tiles decoded for the buildings round the rooftop: enough for the radius at zoom 15 in most of the world. */
    const val MAX_TILES = 110
    const val TRIANGLE_BUDGET = 240_000

    /** For buildings with no height in the data: about two floors. */
    const val DEFAULT_HEIGHT_METERS = 6.0

    /** Walls longer than this are cut into pieces, so a long wall follows its line of sight from the deck. */
    const val SEGMENT_METERS = 40.0

    /** Each piece of wall spans at most this many degrees across and up as seen from the deck. */
    const val MAX_SPAN_DEGREES = 5.0

    /** A rooftop's deck hides everything more than this far below level. */
    const val DECK_DIP_DEGREES = 15.0

    private const val MAX_ACROSS = 64
    private const val MAX_UP = 32
    private const val LEAST_TWICE_AREA = 1.0

    /** The box of buildings to decode round [site]. */
    fun bounds(site: RooftopSite): GeoBounds {
        val dLat = RADIUS_METERS / Geodesy.METERS_PER_DEGREE_LATITUDE
        val dLon = dLat / cos(site.coordinate.latitude * PI / DEGREES_PER_HALF_TURN)
        return GeoBounds(
            south = site.coordinate.latitude - dLat,
            west = site.coordinate.longitude - dLon,
            north = site.coordinate.latitude + dLat,
            east = site.coordinate.longitude + dLon,
        )
    }

    /**
     * The buildings drawn round [site], nearest first, until [triangleBudget] is spent. Each of [footprints] stands on
     * the same index of [grounds], its ground's elevation, or is left out where that is null because the terrain does
     * not reach. The building the site is on is left out, and from a rooftop so is one whose roof is hidden under the
     * deck's edge; a sky deck's glass floor hides nothing.
     */
    fun select(
        site: RooftopSite,
        footprints: List<CityFootprint>,
        grounds: List<Double?>,
        triangleBudget: Int = TRIANGLE_BUDGET,
    ): List<CityBuilding> {
        val frame = LocalFrame(site.coordinate)
        val home = site.facing?.let { RooftopSites.towerBehind(site.coordinate, it) } ?: site.coordinate
        val placed =
            footprints
                .mapIndexedNotNull { index, footprint ->
                    grounds.getOrNull(index)?.let { place(site, frame, home, footprint, it) }
                }
                .sortedBy { it.distanceMeters }
        val kept = ArrayList<CityBuilding>()
        var triangles = 0
        for (building in placed) {
            if (triangles + building.triangles > triangleBudget) break
            triangles += building.triangles
            kept.add(building)
        }
        return kept
    }

    private fun place(
        site: RooftopSite,
        frame: LocalFrame,
        home: LatLon,
        footprint: CityFootprint,
        ground: Double,
    ): CityBuilding? {
        val eye = site.eyeElevationMeters
        val outline =
            Footprints.counterclockwise(footprint.outline, frame)?.takeIf {
                abs(Footprints.signedArea(it)) > LEAST_TWICE_AREA && !Footprints.contains(footprint.outline, home)
            }
        val nearest = outline?.minOf { it.length } ?: Double.MAX_VALUE
        val height = max(footprint.heightMeters ?: DEFAULT_HEIGHT_METERS, 1.0)
        val bottom = ground + footprint.minHeightMeters.coerceIn(0.0, height - 1)
        val top = ground + height
        val visible = site.isSkyDeck || top - eye > -nearest * tan(DECK_DIP_DEGREES * PI / DEGREES_PER_HALF_TURN)
        return outline
            ?.takeIf { nearest <= RADIUS_METERS && visible }
            ?.let { corners ->
                val walls =
                    corners.indices.map { wallGrid(corners[it], corners[(it + 1) % corners.size], bottom, top, eye) }
                CityBuilding(corners, bottom, top, nearest, walls)
            }
    }

    /**
     * How a wall from [p] to [q] is cut so no piece is longer than [SEGMENT_METERS] or spans more than
     * [MAX_SPAN_DEGREES] from the eye. A flat piece spanning more would cut inside the room's sphere.
     */
    fun wallGrid(p: Meters, q: Meters, bottom: Double, top: Double, eye: Double): WallGrid {
        val nearest = max(1.0, minOf(p.length, q.length, ((p + q) * MIDPOINT_WEIGHT).length))
        val lengths = p.length * q.length
        val turn =
            if (lengths == 0.0) 0.0 else acos(((p dot q) / lengths).coerceIn(-1.0, 1.0)) * DEGREES_PER_HALF_TURN / PI
        val rise = (atan((top - eye) / nearest) - atan((bottom - eye) / nearest)) * DEGREES_PER_HALF_TURN / PI
        val across = max(ceil((q - p).length / SEGMENT_METERS), ceil(turn / MAX_SPAN_DEGREES)).toInt()
        val up = ceil(rise / MAX_SPAN_DEGREES).toInt()
        return WallGrid(across.coerceIn(1, MAX_ACROSS), up.coerceIn(1, MAX_UP))
    }
}

private const val DEGREES_PER_HALF_TURN = 180
private const val MIDPOINT_WEIGHT = 0.5
