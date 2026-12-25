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

import org.meshtastic.feature.map.terrain.spatial.Vec3
import org.meshtastic.feature.map.terrain.spatial.cross
import org.meshtastic.feature.map.terrain.spatial.dot
import org.meshtastic.feature.map.terrain.spatial.minus

/**
 * Where each triangle of [mesh] that faces away from its first corner's normal starts in the index list. The table's
 * material draws one side only, so such a triangle is a hole seen from outside.
 */
internal fun misWound(mesh: TerrainMeshData): List<Int> {
    fun at(values: FloatArray, vertex: Int) = Vec3(values[vertex * 3], values[vertex * 3 + 1], values[vertex * 3 + 2])
    return (mesh.indices.indices step 3).filter { first ->
        val a = at(mesh.positions, mesh.indices[first])
        val b = at(mesh.positions, mesh.indices[first + 1])
        val c = at(mesh.positions, mesh.indices[first + 2])
        (b - a).cross(c - a).dot(at(mesh.normals, mesh.indices[first])) <= 0f
    }
}
