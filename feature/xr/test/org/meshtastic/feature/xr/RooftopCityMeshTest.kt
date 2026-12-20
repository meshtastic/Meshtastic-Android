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

import org.meshtastic.feature.map.terrain.cinema.CityBuilding
import org.meshtastic.feature.map.terrain.cinema.Meters
import org.meshtastic.feature.map.terrain.cinema.WallGrid
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RooftopCityMeshTest {
    /** A 10 m square 100 m east of the eye, counterclockwise, from sea level to 30 m, each wall cut 2 across 3 up. */
    private val square =
        CityBuilding(
            outline = listOf(Meters(100.0, 0.0), Meters(110.0, 0.0), Meters(110.0, 10.0), Meters(100.0, 10.0)),
            bottomMeters = 0.0,
            topMeters = 30.0,
            distanceMeters = 100.0,
            walls = List(4) { WallGrid(2, 3) },
        )

    @Test
    fun `every wall is cut into its grid and the roof is two triangles`() {
        val mesh = assertNotNull(RooftopCityMesh.meshData(listOf(square), eyeMeters = 10.0))
        assertEquals(square.triangles, mesh.indices.size / 3)
        assertEquals(2 + 4 * 2 * 2 * 3, mesh.indices.size / 3)
    }

    @Test
    fun `heights are measured from the eye`() {
        val mesh = assertNotNull(RooftopCityMesh.meshData(listOf(square), eyeMeters = 10.0))
        val ys = mesh.positions.filterIndexed { i, _ -> i % 3 == 1 }
        assertEquals(-10f, ys.min(), 1e-4f)
        assertEquals(20f, ys.max(), 1e-4f)
    }

    @Test
    fun `the south wall faces south and the north wall north`() {
        val mesh = assertNotNull(RooftopCityMesh.meshData(listOf(square), eyeMeters = 10.0))
        val walls =
            (0 until mesh.vertexCount)
                .filter { mesh.normals[it * 3 + 1] == 0f }
                .map { v ->
                    Triple(mesh.positions[v * 3 + 2] + 0f, mesh.normals[v * 3] + 0f, mesh.normals[v * 3 + 2] + 0f)
                }
        // z is south: the wall at north 0 is z 0, the wall at north 10 is z -10.
        assertTrue(walls.filter { it.first == 0f && it.second == 0f }.all { it.third == 1f })
        assertTrue(walls.filter { it.first == -10f && it.second == 0f }.all { it.third == -1f })
        assertTrue(walls.any { it.first == -10f && it.third == -1f })
    }

    @Test
    fun `no buildings is no mesh`() {
        assertNull(RooftopCityMesh.meshData(emptyList(), eyeMeters = 0.0))
    }
}
