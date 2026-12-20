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
import org.meshtastic.feature.map.terrain.spatial.contains
import org.meshtastic.feature.map.terrain.spatial.intersects
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * One of the tallest buildings, as somewhere to stand.
 *
 * @param coordinate a point on the roof, inside the outline even when it is concave
 * @param outline the roof's outline, for hanging a sky deck off one of its faces
 */
data class Rooftop(val coordinate: LatLon, val heightMeters: Double, val outline: List<LatLon> = emptyList())

/** Where a sky deck hangs off its tower: its seat, and the true bearing in degrees it looks out along. */
data class SkyDeck(val coordinate: LatLon, val facing: Double)

/**
 * What a rooftop search found.
 *
 * @param tallest the rooftops to choose from, tallest first
 * @param neighbors the tall buildings round them before the picker's limit and spacing apply, for scoring a sky deck's
 *   faces: a tower 70 m from another is left out of the picker but still blocks the view
 */
data class RooftopSearch(val tallest: List<Rooftop>, val neighbors: List<Rooftop>)

/** The rooftops the cinema's city rooftop and sky deck can stand on: the tallest buildings in the basemap. */
object RooftopSites {
    /** Enough rooftops to choose from. */
    const val COUNT = 12

    /** A rooftop this close to a taller one is the same tower: its podium or another of its parts. */
    const val SPACING_METERS = 150.0

    /** A roof smaller than this is a spire or a mast, not somewhere to stand. */
    const val MINIMUM_ROOF_SQUARE_METERS = 200.0

    /** How far out from its tower's face the sky deck's seat is. */
    const val DECK_OVERHANG_METERS = 2.2

    /** A face shorter than this is a corner or a notch, too narrow to hang a deck off. */
    const val SHORTEST_FACE_METERS = 8.0

    /** Other towers this far from a face count against the view out from it. */
    const val VIEW_REACH_METERS = 1_500.0

    /** How far round each first-pass rooftop the second pass looks: far enough for the towers standing with it. */
    const val REFINE_RADIUS_METERS = 700.0

    /** Tiles the second pass reads for each box round the first-pass rooftops. */
    const val REFINE_TILES = 30

    /** Tiles the first pass reads. It drops to the coarsest zoom with buildings before it gives up. */
    const val SEARCH_TILES = 160

    /** The search covers at most this far from the map's center: a city's towers stand together. */
    const val SEARCH_RADIUS_METERS = 12_000.0

    /** Up to this many tall buildings are kept to score a sky deck's faces against. */
    const val NEIGHBOR_COUNT = 150

    /** Buildings closer together than this count as one when scoring a face. */
    const val NEIGHBOR_SPACING_METERS = 30.0

    private const val INSIDE_TOWER_METERS = 1.5
    private const val OWN_TOWER_METERS = 30.0
    private const val NEAREST_TOWER_METERS = 50.0
    private const val SAME_SCORE = 1e-9

    /**
     * The tallest buildings whose height is in the data, tallest first, each at least [spacing] from every taller one
     * kept. Buildings with no height are left out: they are drawn at a guessed two floors, never the tallest. Empty
     * when none qualifies, which is a city room with nowhere to stand.
     */
    fun tallest(
        footprints: List<CityFootprint>,
        count: Int = COUNT,
        spacing: Double = SPACING_METERS,
        minimumRoof: Double = MINIMUM_ROOF_SQUARE_METERS,
    ): List<Rooftop> {
        val candidates =
            footprints
                .mapNotNull { footprint -> footprint.heightMeters?.takeIf { it > 0 }?.let { footprint.outline to it } }
                .filter { (outline, _) -> Footprints.roofArea(outline) >= minimumRoof }
                .sortedByDescending { (_, height) -> height }
        val kept = ArrayList<Rooftop>()
        for ((outline, height) in candidates) {
            if (kept.size >= count) break
            val point = Footprints.interiorPoint(outline)
            val clear = point != null && kept.all { LocalFrame(point).of(it.coordinate).length >= spacing }
            if (point != null && clear) kept.add(Rooftop(point, height, outline))
        }
        return kept
    }

    private class Face(val score: Double, val length: Double, val middle: Meters, val outward: Meters)

    /**
     * Where a sky deck hangs off [rooftop]'s tower: out from the middle of the face whose view the tall towers in
     * [others] block least, nearer and taller ones the most. Buildings under half the tower's height are below the deck
     * and do not count, which also leaves out the tower's own podium. Null when the roof has no outline or no face wide
     * enough.
     */
    fun deck(rooftop: Rooftop, others: List<Rooftop>): SkyDeck? {
        val frame = LocalFrame(rooftop.coordinate)
        val points = Footprints.counterclockwise(rooftop.outline, frame) ?: return null
        val towers =
            others
                .map { frame.of(it.coordinate) to it.heightMeters }
                .filter { (place, height) -> place.length > OWN_TOWER_METERS && height >= rooftop.heightMeters / 2 }
        var best: Face? = null
        for (i in points.indices) {
            val face = face(points[i], points[(i + 1) % points.size], towers) ?: continue
            val current = best
            val clearer = current == null || face.score < current.score - SAME_SCORE
            val wider = current != null && abs(face.score - current.score) < SAME_SCORE && face.length > current.length
            if (clearer || wider) best = face
        }
        return best?.let {
            val bearing = atan2(it.outward.east, it.outward.north) * DEGREES_PER_HALF_TURN / PI
            SkyDeck(
                frame.coordinate(it.middle + it.outward * DECK_OVERHANG_METERS),
                (bearing + FULL_TURN_DEGREES) % FULL_TURN_DEGREES,
            )
        }
    }

    /** The face from [p] to [q] of a counterclockwise outline, whose outward side is to the right of its direction. */
    private fun face(p: Meters, q: Meters, towers: List<Pair<Meters, Double>>): Face? {
        val length = (q - p).length
        if (length < SHORTEST_FACE_METERS) return null
        val along = (q - p) * (1 / length)
        val outward = Meters(along.north, -along.east)
        val middle = (p + q) * MIDPOINT_WEIGHT
        val score = towers.sumOf { (place, height) ->
            val toward = place - middle
            val distance = toward.length
            if (distance > VIEW_REACH_METERS) {
                0.0
            } else {
                max(0.0, outward dot (toward * (1 / distance))) * height / max(distance, NEAREST_TOWER_METERS)
            }
        }
        return Face(score, length, middle, outward)
    }

    /** The point on the tower's face behind a sky deck's seat. */
    fun faceBehind(deck: LatLon, facing: Double): LatLon = back(deck, DECK_OVERHANG_METERS, facing)

    /** A point inside the tower a sky deck hangs off, so the city round it can leave that tower out. */
    fun towerBehind(deck: LatLon, facing: Double): LatLon =
        back(deck, DECK_OVERHANG_METERS + INSIDE_TOWER_METERS, facing)

    private fun back(deck: LatLon, meters: Double, facing: Double): LatLon {
        val bearing = facing * PI / DEGREES_PER_HALF_TURN
        return LocalFrame(deck).coordinate(Meters(-meters * sin(bearing), -meters * cos(bearing)))
    }

    /** The box the rooftops are searched in: [box] cut down to [SEARCH_RADIUS_METERS] round [center], or its middle. */
    fun searchBox(box: GeoBounds, center: LatLon? = null): GeoBounds {
        val latitude = center?.latitude ?: ((box.south + box.north) / 2)
        val longitude = center?.longitude ?: ((box.west + box.east) / 2)
        val dLat = SEARCH_RADIUS_METERS / Geodesy.METERS_PER_DEGREE_LATITUDE
        val dLon = dLat / max(MIN_COS_LATITUDE, cos(latitude * PI / DEGREES_PER_HALF_TURN))
        return GeoBounds(
            south = max(box.south, latitude - dLat),
            west = max(box.west, longitude - dLon),
            north = min(box.north, latitude + dLat),
            east = min(box.east, longitude + dLon),
        )
    }

    /**
     * The tallest rooftops in [box], read in two passes. A box as big as a city only fits the tile cap at a coarse
     * zoom, and a coarse tile keeps whole buildings but drops building parts, so a tower mapped only in parts is not
     * there at all. Towers stand together, so the second pass reads the boxes round the first pass's rooftops again at
     * the finest zoom, where the parts are, and chooses from both. [decode] reads the buildings in a box from at most
     * the given number of tiles.
     */
    suspend fun search(
        box: GeoBounds,
        maxTiles: Int = SEARCH_TILES,
        decode: suspend (GeoBounds, Int) -> List<CityFootprint>,
    ): RooftopSearch {
        val footprints = decode(box, maxTiles).toMutableList()
        for (refine in refineBoxes(tallest(footprints), box)) footprints += decode(refine, REFINE_TILES)
        return RooftopSearch(tallest(footprints), tallest(footprints, NEIGHBOR_COUNT, NEIGHBOR_SPACING_METERS))
    }

    /**
     * A box [radius] round each rooftop, kept inside [box], with boxes that overlap joined into one so no tile is read
     * twice for neighboring towers. A rooftop outside [box] gets none: the first pass reads whole tiles, which reach
     * past the box, and its box cut to [box] would be inside out.
     */
    fun refineBoxes(rooftops: List<Rooftop>, box: GeoBounds, radius: Double = REFINE_RADIUS_METERS): List<GeoBounds> {
        val dLat = radius / Geodesy.METERS_PER_DEGREE_LATITUDE
        val boxes =
            rooftops
                .map { it.coordinate }
                .filter { box.contains(it) }
                .map {
                    val dLon = dLat / cos(it.latitude * PI / DEGREES_PER_HALF_TURN)
                    GeoBounds(
                        south = max(it.latitude - dLat, box.south),
                        west = max(it.longitude - dLon, box.west),
                        north = min(it.latitude + dLat, box.north),
                        east = min(it.longitude + dLon, box.east),
                    )
                }
                .toMutableList()
        var joined = true
        while (joined) {
            val pair =
                boxes.indices.firstNotNullOfOrNull { i ->
                    (i + 1 until boxes.size).firstOrNull { boxes[i].intersects(boxes[it]) }?.let { i to it }
                }
            joined = pair != null
            if (pair != null) {
                val a = boxes[pair.first]
                val b = boxes.removeAt(pair.second)
                boxes[pair.first] =
                    GeoBounds(min(a.south, b.south), min(a.west, b.west), max(a.north, b.north), max(a.east, b.east))
            }
        }
        return boxes
    }

    /** A roof's area in square meters. */
    fun roofArea(outline: List<LatLon>): Double = Footprints.roofArea(outline)

    /** Whether [point] is on the roof [outline] goes round. */
    fun isOnRoof(outline: List<LatLon>, point: LatLon): Boolean = Footprints.contains(outline, point)
}

private const val DEGREES_PER_HALF_TURN = 180
private const val FULL_TURN_DEGREES = 360
private const val MIDPOINT_WEIGHT = 0.5
private const val MIN_COS_LATITUDE = 0.01
