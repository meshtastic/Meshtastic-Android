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
package org.meshtastic.feature.map.terrain.tiles3d

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * The ground the table shows: a circle of [radiusMeters] around a center, from [minHeightMeters] up to
 * [maxHeightMeters] above the ellipsoid. The default floor sits below the Dead Sea and the lowest geoid.
 */
data class TableRegion(
    val latitude: Double,
    val longitude: Double,
    val radiusMeters: Double,
    val maxHeightMeters: Double,
    val minHeightMeters: Double = DEFAULT_MIN_HEIGHT,
) {
    /** The tangent frame at the region's center, on the ellipsoid. */
    val frame: EnuFrame = EnuFrame(Geodetic(latitude, longitude, 0.0))

    /** Ground at the rim drops below the center's tangent plane by r²/2ρ; high ground there also reaches outward. */
    private val floor = minHeightMeters - radiusMeters * radiusMeters / (2 * Wgs84.MIN_RADIUS_OF_CURVATURE)
    private val reach = radiusMeters * (1 + max(maxHeightMeters, 0.0) / Wgs84.MIN_RADIUS_OF_CURVATURE)

    /** Conservative overlap test: true for every box that meets the region, and for a few near misses. */
    fun intersects(box: OrientedBox): Boolean {
        val center = frame.toLocal(box.center)
        val axes = box.halfAxes.map { frame.rotate(it) }
        val verticalReach = axes.sumOf { abs(it.z) }
        val heightOverlaps = center.z + verticalReach >= floor && center.z - verticalReach <= maxHeightMeters
        return heightOverlaps && (containsVerticalAxis(center, axes) || footprintDistance(center, axes) <= reach)
    }

    /** Slab test of the vertical line through the region's center against the box. */
    private fun containsVerticalAxis(center: Ecef, axes: List<Ecef>): Boolean {
        var low = Double.NEGATIVE_INFINITY
        var high = Double.POSITIVE_INFINITY
        for (axis in axes) {
            val offset = -(center dot axis)
            val halfSquared = axis dot axis
            if (abs(axis.z) < EPSILON) {
                if (abs(offset) > halfSquared) return false
            } else {
                val a = (-halfSquared - offset) / axis.z
                val b = (halfSquared - offset) / axis.z
                low = max(low, min(a, b))
                high = min(high, max(a, b))
            }
        }
        return low <= high
    }

    /** Distance from the center to the box's outline seen from above, made of its projected edges. */
    private fun footprintDistance(center: Ecef, axes: List<Ecef>): Double {
        val corners = CORNER_SIGNS.map { (sx, sy, sz) -> center + axes[0] * sx + axes[1] * sy + axes[2] * sz }
        return EDGES.minOf { (from, to) -> distanceToSegment(corners[from], corners[to]) }
    }

    private fun distanceToSegment(a: Ecef, b: Ecef): Double {
        val dx = b.x - a.x
        val dy = b.y - a.y
        val lengthSquared = dx * dx + dy * dy
        val t = if (lengthSquared < EPSILON) 0.0 else ((-a.x * dx - a.y * dy) / lengthSquared).coerceIn(0.0, 1.0)
        val px = a.x + t * dx
        val py = a.y + t * dy
        return sqrt(px * px + py * py)
    }

    private companion object {
        const val DEFAULT_MIN_HEIGHT = -600.0
        const val EPSILON = 1e-9
        val CORNER_SIGNS =
            listOf(-1.0, 1.0).flatMap { x ->
                listOf(-1.0, 1.0).flatMap { y -> listOf(-1.0, 1.0).map { z -> Triple(x, y, z) } }
            }

        /** Corner index pairs that differ in exactly one sign: the box's 12 edges. */
        val EDGES =
            CORNER_SIGNS.indices.flatMap { i ->
                CORNER_SIGNS.indices.filter { j -> j > i && (i xor j).countOneBits() == 1 }.map { j -> i to j }
            }
    }
}
