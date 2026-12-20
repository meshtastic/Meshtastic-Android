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

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Where the markers for the nodes out the lookout's windows go, by where each node is in the view. */
object LookoutMarkerGrouping {
    /** How wide a node's marker is in degrees of the view, whatever its distance. */
    const val MARKER_WIDTH_DEGREES = 2.4

    /** How far a marker's stem reaches down toward its node, in degrees: about a marker's height. */
    const val STEM_DEGREES = 2.5

    /** The lowest a marker's stem reaches; the sill is about 6.6 degrees below level from the seat. */
    const val LOWEST_MARKER_DEGREES = -4.0

    /** How close two markers' centers can come, in degrees, before they cover each other. */
    const val CLEARANCE_DEGREES = MARKER_WIDTH_DEGREES * 0.9

    /** How many heights a marker can stand at: its own, then a marker's width higher each time. */
    const val LEVELS = 3

    /** A marker: the nodes it stands for by index, the first the one it stands over, and its center above level. */
    data class Marker(val members: List<Int>, val center: Double)

    /** A node's place in the view: degrees clockwise from the front and above level. */
    data class ViewPoint(val azimuth: Double, val elevation: Double)

    /** The lowest a marker over a node [elevation] degrees above level stands. */
    fun center(elevation: Double): Double =
        max(elevation, LOWEST_MARKER_DEGREES) + STEM_DEGREES + MARKER_WIDTH_DEGREES / 2

    /** Where the stem under a marker over a node [elevation] degrees above level ends. */
    fun stemFoot(elevation: Double): Double = max(elevation, LOWEST_MARKER_DEGREES)

    /**
     * The markers for the nodes at [points], nearest first. Each node gets its own marker, raised on a taller stem when
     * one already placed is in the way; only when every height is taken does it join the marker nearest its own.
     */
    fun markers(points: List<ViewPoint>): List<Marker> {
        val members = ArrayList<MutableList<Int>>()
        val centers = ArrayList<Double>()
        val azimuths = ArrayList<Double>()
        points.forEachIndexed { index, point ->
            val base = center(point.elevation)
            fun covers(marker: Int, at: Double) = azimuthGap(point.azimuth, azimuths[marker]) < CLEARANCE_DEGREES &&
                abs(at - centers[marker]) < CLEARANCE_DEGREES
            val free =
                (0 until LEVELS)
                    .map { base + it * MARKER_WIDTH_DEGREES }
                    .firstOrNull { height -> centers.indices.none { covers(it, height) } }
            if (free != null) {
                members += mutableListOf(index)
                centers += free
                azimuths += point.azimuth
            } else {
                centers.indices
                    .filter { covers(it, base) }
                    .minByOrNull { abs(centers[it] - base) }
                    ?.let { members[it].add(index) }
            }
        }
        return members.indices.map { Marker(members[it].toList(), centers[it]) }
    }

    /** The angle between two bearings in degrees, at most 180. */
    fun azimuthGap(a: Double, b: Double): Double {
        val gap = abs(a - b) % FULL_TURN
        return min(gap, FULL_TURN - gap)
    }
}

private const val FULL_TURN = 360.0
