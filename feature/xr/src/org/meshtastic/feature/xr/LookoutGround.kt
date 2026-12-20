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
package org.meshtastic.feature.xr

import org.meshtastic.core.common.util.Geodesy
import org.meshtastic.feature.map.terrain.GeoBounds
import org.meshtastic.feature.map.terrain.cinema.LookoutSampler
import org.meshtastic.feature.map.terrain.cinema.LookoutSite
import org.meshtastic.feature.map.terrain.cinema.LookoutView
import org.meshtastic.feature.map.terrain.spatial.LatLon
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** The ground round a lookout site as read from the tiles, ring by ring out, spoke by spoke round. */
internal class LookoutGround(
    val site: LookoutSite,
    val eye: Double,
    val elevations: FloatArray,
    val distances: DoubleArray,
    val lowest: Float,
    val highest: Float,
)

/** Reads the ground round [site] out to the edge of [bounds]; null where no tile has any of it. */
internal suspend fun lookoutGround(site: LookoutSite, bounds: GeoBounds, sampler: LookoutSampler): LookoutGround? {
    val rings = LookoutView.RINGS
    val columns = LookoutView.SPOKES + 1
    val floor = site.elevation + site.kind.standHeight
    val outer = outerRadius(site.coordinate, bounds)
    val perLatitude = Geodesy.METERS_PER_DEGREE_LATITUDE
    val perLongitude = perLatitude * cos(site.coordinate.latitude * DEG)
    val elevations = FloatArray(rings * columns)
    val known = BooleanArray(rings * columns)
    val distances = DoubleArray(rings) { LookoutView.ringDistance(it, outer) }
    var lowest = Float.MAX_VALUE
    for (ring in 0 until rings) {
        val distance = distances[ring]
        for (spoke in 0 until columns) {
            val bearing = (spoke % LookoutView.SPOKES).toDouble() / LookoutView.SPOKES * 2 * PI
            val at =
                LatLon(
                    site.coordinate.latitude + distance * cos(bearing) / perLatitude,
                    site.coordinate.longitude + distance * sin(bearing) / perLongitude,
                )
            var elevation = sampler.elevation(at, LookoutView.zoom(distance)) ?: continue
            // The tower's footing cuts the ground flat: nothing right round it stands above its floor.
            if (distance < LookoutView.FOOTING_RADIUS) elevation = min(elevation, (floor - FOOTING_DROP).toFloat())
            val index = ring * columns + spoke
            elevations[index] = max(0f, elevation)
            known[index] = true
            lowest = min(lowest, elevations[index])
        }
    }
    if (lowest == Float.MAX_VALUE) return null
    for (index in elevations.indices) if (!known[index]) elevations[index] = lowest
    return LookoutGround(site, LookoutView.eyeElevation(site), elevations, distances, lowest, elevations.max())
}

/** [ground] drawn as seen from the room's seat: each sample along its line of sight, colored by height and slope. */
internal fun lookoutGroundMesh(ground: LookoutGround): TerrainMeshData {
    val rings = LookoutView.RINGS
    val spokes = LookoutView.SPOKES
    val columns = spokes + 1
    val heading = lookoutHeading(ground.site)
    val count = rings * columns
    val positions = FloatArray(count * XYZ)
    val local = DoubleArray(count * XYZ)
    val uvs = FloatArray(count * 2)
    for (ring in 0 until rings) {
        val distance = ground.distances[ring]
        for (spoke in 0 until columns) {
            val index = ring * columns + spoke
            val bearing = (spoke % spokes).toDouble() / spokes * FULL_TURN
            val radians = bearing * DEG
            val elevation = ground.elevations[index].toDouble()
            local[index * XYZ] = sin(radians) * distance
            local[index * XYZ + 1] = elevation
            local[index * XYZ + 2] = cos(radians) * distance
            val toward = LookoutView.direction(bearing, distance, elevation - ground.eye, heading)
            val depth = LookoutView.depth(distance)
            positions[index * XYZ] = toward.x * depth
            positions[index * XYZ + 1] = toward.y * depth
            positions[index * XYZ + 2] = toward.z * depth
            uvs[index * 2] = spoke.toFloat() / spokes
            uvs[index * 2 + 1] = ring.toFloat() / (rings - 1)
        }
    }
    val normals = FloatArray(count * XYZ)
    val colors = FloatArray(count * RGBA)
    for (index in 0 until count) {
        val slope = slopeUp(local, index, rings, columns)
        val shade = SHADE_FLOOR + (1 - SHADE_FLOOR) * slope
        val tint = heightColor(ground.elevations[index], ground.lowest, ground.highest)
        for (channel in 0 until XYZ) colors[index * RGBA + channel] = tint[channel] * shade
        colors[index * RGBA + XYZ] = 1f
        // Facing the seat: the mesh is unlit, so the normal only orients it.
        normals[index * XYZ] = -positions[index * XYZ]
        normals[index * XYZ + 1] = -positions[index * XYZ + 1]
        normals[index * XYZ + 2] = -positions[index * XYZ + 2]
    }
    val indices = IntArray((rings - 1) * spokes * TRIANGLE_PAIR)
    var i = 0
    for (ring in 0 until rings - 1) {
        for (spoke in 0 until spokes) {
            val a = ring * columns + spoke
            val b = a + 1
            val c = (ring + 1) * columns + spoke + 1
            val d = c - 1
            // Counterclockwise seen from above, where the seat looks down on the ground from.
            for (corner in intArrayOf(a, b, c, a, c, d)) indices[i++] = corner
        }
    }
    return TerrainMeshData(positions, normals, colors, indices, uvs)
}

/** The true bearing the room faces: a headland its open water, a summit the painted sunset. */
internal fun lookoutHeading(site: LookoutSite): Double = site.facing ?: LookoutView.FRONT_HEADING

/** How directly the ground at [index] faces up, 0 a cliff to 1 level, from its ring and spoke neighbors. */
private fun slopeUp(local: DoubleArray, index: Int, rings: Int, columns: Int): Float {
    val ring = index / columns
    val spoke = index % columns
    val outward = (min(ring + 1, rings - 1)) * columns + spoke
    val inward = max(ring - 1, 0) * columns + spoke
    val next = ring * columns + min(spoke + 1, columns - 1)
    val previous = ring * columns + max(spoke - 1, 0)
    val ax = local[outward * XYZ] - local[inward * XYZ]
    val ay = local[outward * XYZ + 1] - local[inward * XYZ + 1]
    val az = local[outward * XYZ + 2] - local[inward * XYZ + 2]
    val bx = local[next * XYZ] - local[previous * XYZ]
    val by = local[next * XYZ + 1] - local[previous * XYZ + 1]
    val bz = local[next * XYZ + 2] - local[previous * XYZ + 2]
    val nx = ay * bz - az * by
    val ny = az * bx - ax * bz
    val nz = ax * by - ay * bx
    val length = sqrt(nx * nx + ny * ny + nz * nz)
    return if (length == 0.0) 1f else (abs(ny) / length).toFloat()
}

/** Low ground green, then brown, then gray rock toward the highest; water-level ground blue. */
private fun heightColor(elevation: Float, lowest: Float, highest: Float): FloatArray {
    if (elevation <= 0f) return WATER
    val t = if (highest > lowest) ((elevation - lowest) / (highest - lowest)).coerceIn(0f, 1f) else 0f
    val (from, to, f) = if (t < HALF) Triple(LOW, MID, t / HALF) else Triple(MID, HIGH, (t - HALF) / HALF)
    return FloatArray(XYZ) { from[it] + (to[it] - from[it]) * f }
}

/** How far the terrain reaches from [site]: to the farthest corner of [bounds], 5 km to [LookoutView.MAX_RADIUS]. */
private fun outerRadius(site: LatLon, bounds: GeoBounds): Double {
    val perLatitude = Geodesy.METERS_PER_DEGREE_LATITUDE
    val perLongitude = perLatitude * cos(site.latitude * DEG)
    val reach =
        listOf(
            bounds.south to bounds.west,
            bounds.south to bounds.east,
            bounds.north to bounds.west,
            bounds.north to bounds.east,
        )
            .maxOf { (lat, lon) ->
                val north = (lat - site.latitude) * perLatitude
                val east = (lon - site.longitude) * perLongitude
                sqrt(north * north + east * east)
            }
    return min(LookoutView.MAX_RADIUS, max(MIN_RADIUS, reach))
}

private const val XYZ = 3
private const val RGBA = 4
private const val TRIANGLE_PAIR = 6
private const val FULL_TURN = 360.0
private const val FOOTING_DROP = 0.5
private const val MIN_RADIUS = 5_000.0
private const val SHADE_FLOOR = 0.55f
private const val HALF = 0.5f
private val WATER = floatArrayOf(0.16f, 0.27f, 0.36f)
private val LOW = floatArrayOf(0.24f, 0.33f, 0.18f)
private val MID = floatArrayOf(0.42f, 0.36f, 0.25f)
private val HIGH = floatArrayOf(0.62f, 0.61f, 0.58f)

private const val DEG = PI / 180
