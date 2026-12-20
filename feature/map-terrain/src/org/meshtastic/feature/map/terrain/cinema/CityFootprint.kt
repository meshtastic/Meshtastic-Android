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
import org.meshtastic.feature.map.terrain.spatial.LocalFrame
import kotlin.math.abs
import kotlin.math.hypot

/**
 * One building from the basemap as the cinema's city rooms read it: its outline and how tall it is.
 *
 * @param heightMeters null when the data carries none, as for most buildings in OpenStreetMap
 * @param minHeightMeters where a part starts above the ground, for the upper floors of a tower
 */
data class CityFootprint(val outline: List<LatLon>, val heightMeters: Double?, val minHeightMeters: Double = 0.0)

/** Meters east and north of some origin. */
data class Meters(val east: Double, val north: Double) {
    val length: Double
        get() = hypot(east, north)

    operator fun plus(other: Meters) = Meters(east + other.east, north + other.north)

    operator fun minus(other: Meters) = Meters(east - other.east, north - other.north)

    operator fun times(factor: Double) = Meters(east * factor, north * factor)

    infix fun dot(other: Meters): Double = east * other.east + north * other.north
}

/** Outline geometry the city rooms share. */
internal object Footprints {
    private const val SAME_POINT_METERS = 0.01

    /** Twice the area, positive when the corners run counterclockwise, east toward north. */
    fun signedArea(outline: List<Meters>): Double {
        var sum = 0.0
        for (i in outline.indices) {
            val p = outline[i]
            val q = outline[(i + 1) % outline.size]
            sum += p.east * q.north - q.east * p.north
        }
        return sum
    }

    /** The outline's area in square meters, close enough over a building's few tens of meters. */
    fun roofArea(outline: List<LatLon>): Double {
        val origin = outline.firstOrNull()
        if (origin == null || outline.size < MIN_POLYGON_CORNERS) return 0.0
        val frame = LocalFrame(origin)
        return abs(signedArea(outline.map(frame::of))) / 2
    }

    /** Drops repeated corners, including a last corner that closes the ring onto the first. */
    fun cleaned(points: List<Meters>): List<Meters> {
        val result = ArrayList<Meters>()
        for (p in points) if (result.isEmpty() || (result.last() - p).length > SAME_POINT_METERS) result.add(p)
        while (result.size > 1 && (result.first() - result.last()).length <= SAME_POINT_METERS) {
            result.removeAt(result.size - 1)
        }
        return result
    }

    /** [outline] in meters round [frame]'s origin, cleaned and counterclockwise. Null when it encloses nothing. */
    fun counterclockwise(outline: List<LatLon>, frame: LocalFrame): List<Meters>? {
        val points = cleaned(outline.map(frame::of))
        val area = if (points.size < MIN_POLYGON_CORNERS) 0.0 else signedArea(points)
        return when {
            area == 0.0 -> null
            area < 0 -> points.reversed()
            else -> points
        }
    }

    /**
     * A point inside the outline even when it is concave, where the average of the corners can fall outside: the middle
     * of the largest triangle filling it.
     */
    fun interiorPoint(outline: List<LatLon>): LatLon? {
        val frame = outline.firstOrNull()?.let(::LocalFrame)
        val corners = frame?.let { counterclockwise(outline, it) } ?: return null
        val roof = triangulate(corners)
        fun corner(triangle: Int, k: Int) = corners[roof[triangle + k]]
        fun area(triangle: Int) = abs(cross(corner(triangle, 0), corner(triangle, 1), corner(triangle, 2)))
        val largest = (roof.indices step TRIANGLE_CORNERS).maxByOrNull(::area)?.takeIf { area(it) > 0 }
        return largest?.let {
            frame.coordinate((corner(it, 0) + corner(it, 1) + corner(it, 2)) * (1.0 / TRIANGLE_CORNERS))
        }
    }

    /** Whether the point is inside the outline, by counting the edges a line east from it crosses. */
    fun contains(outline: List<LatLon>, point: LatLon): Boolean {
        var inside = false
        var j = outline.size - 1
        for (i in outline.indices) {
            val a = outline[i]
            val b = outline[j]
            if ((a.latitude > point.latitude) != (b.latitude > point.latitude)) {
                val along = (point.latitude - a.latitude) / (b.latitude - a.latitude)
                if (point.longitude < (b.longitude - a.longitude) * along + a.longitude) inside = !inside
            }
            j = i
        }
        return inside
    }

    /**
     * Triangles filling a counterclockwise outline, by cutting off one corner at a time, so concave roofs fill
     * correctly. What is left of a tangled outline that cannot be cut is filled as a fan.
     */
    fun triangulate(outline: List<Meters>): IntArray {
        val remaining = outline.indices.toMutableList()
        val result = ArrayList<Int>()
        var cut = true
        while (remaining.size > MIN_POLYGON_CORNERS && cut) {
            val ear = remaining.indices.firstOrNull { isEar(outline, remaining, it) }
            cut = ear != null
            if (ear != null) {
                result.add(remaining[(ear + remaining.size - 1) % remaining.size])
                result.add(remaining[ear])
                result.add(remaining[(ear + 1) % remaining.size])
                remaining.removeAt(ear)
            }
        }
        for (k in 1 until remaining.size - 1) {
            result.add(remaining[0])
            result.add(remaining[k])
            result.add(remaining[k + 1])
        }
        return result.toIntArray()
    }

    private fun isEar(outline: List<Meters>, remaining: List<Int>, k: Int): Boolean {
        val ia = remaining[(k + remaining.size - 1) % remaining.size]
        val ib = remaining[k]
        val ic = remaining[(k + 1) % remaining.size]
        val a = outline[ia]
        val b = outline[ib]
        val c = outline[ic]
        return cross(a, b, c) > 0 &&
            remaining.none { j ->
                val p = outline[j]
                j != ia && j != ib && j != ic && cross(a, b, p) >= 0 && cross(b, c, p) >= 0 && cross(c, a, p) >= 0
            }
    }

    private fun cross(a: Meters, b: Meters, c: Meters): Double =
        (b.east - a.east) * (c.north - a.north) - (b.north - a.north) * (c.east - a.east)
}

private const val MIN_POLYGON_CORNERS = 3
private const val TRIANGLE_CORNERS = 3
