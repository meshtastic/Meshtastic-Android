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

import org.meshtastic.feature.map.terrain.spatial.LatLon
import org.meshtastic.feature.map.terrain.spatial.SpatialTerrainGeometry
import org.meshtastic.feature.map.terrain.spatial.Vec3
import kotlin.math.abs

/** Finds the nearest surface along a local-space segment. A ray below or outside the disk cannot drop a relay. */
internal fun terrainHit(geometry: SpatialTerrainGeometry, near: Vec3, far: Vec3): LatLon? {
    val direction = far - near
    val positions = geometry.positions
    fun vertex(index: Int): Vec3 =
        Vec3(positions[index * COMPONENTS], positions[index * COMPONENTS + 1], positions[index * COMPONENTS + 2])
    var nearest = Float.POSITIVE_INFINITY
    var frontFacing = false
    for (triangle in 0 until geometry.surfaceTriangleCount) {
        val offset = triangle * COMPONENTS
        val a = vertex(geometry.indices[offset])
        val edge1 = vertex(geometry.indices[offset + 1]) - a
        val edge2 = vertex(geometry.indices[offset + 2]) - a
        val t = triangleHit(near, direction, a, edge1, edge2) ?: continue
        if (t in 0f..1f && t < nearest) {
            nearest = t
            frontFacing = edge1.dot(direction.cross(edge2)) > 0f
        }
    }
    if (!nearest.isFinite() || !frontFacing) return null
    return geometry.transform.coordinate(near.x + direction.x * nearest, near.z + direction.z * nearest)
}

/** Möller–Trumbore barycentric intersection, accepting either side of the surface. */
private fun triangleHit(near: Vec3, direction: Vec3, a: Vec3, edge1: Vec3, edge2: Vec3): Float? {
    val cross = direction.cross(edge2)
    val determinant = edge1.dot(cross)
    if (abs(determinant) <= HIT_EPSILON) return null
    val fromA = near - a
    val u = fromA.dot(cross) / determinant
    val q = fromA.cross(edge1)
    val v = direction.dot(q) / determinant
    return if (u in 0f..1f && v >= 0f && u + v <= 1f) edge2.dot(q) / determinant else null
}

private operator fun Vec3.minus(other: Vec3): Vec3 = Vec3(x - other.x, y - other.y, z - other.z)

private fun Vec3.dot(other: Vec3): Float = x * other.x + y * other.y + z * other.z

private fun Vec3.cross(other: Vec3): Vec3 =
    Vec3(y * other.z - z * other.y, z * other.x - x * other.z, x * other.y - y * other.x)

private const val HIT_EPSILON = 1e-10f

private const val COMPONENTS = 3
