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
import org.meshtastic.feature.map.terrain.spatial.SpatialCircle
import org.meshtastic.feature.map.terrain.spatial.SpatialFrame
import org.meshtastic.feature.map.terrain.spatial.SpatialHeightGrid
import org.meshtastic.feature.map.terrain.spatial.SpatialModelTransform
import org.meshtastic.feature.map.terrain.spatial.SpatialNodeSnapshot
import org.meshtastic.feature.map.terrain.spatial.SpatialTerrainGeometry
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class TableSignalRingsTest {
    private val circle = SpatialCircle(47.61, -122.33, 800.0)

    /** Flat sea-level ground over the circle's box: 1600 m across, so a meter is 1/1600 of a model unit. */
    private val geometry =
        SpatialTerrainGeometry(
            SpatialHeightGrid(5, 5, FloatArray(25), BooleanArray(25) { true }, 0f, 0f),
            SpatialModelTransform(SpatialFrame(circle.bounds), 0.0, 0.0),
        )

    private fun eastOfCentre(meters: Double) =
        LatLon(circle.latitude, circle.longitude + meters / circle.metersPerDegreeLongitude)

    @Test
    fun `rings start at the light of an online tower and at no other node`() {
        // A node number past the signed range, as most are: the packet carries it as a negative Int.
        val tower = SpatialNodeSnapshot(0xFEEDFACEL, eastOfCentre(400.0), isInfrastructure = true)
        val pin = SpatialNodeSnapshot(2, eastOfCentre(100.0))
        val dark = SpatialNodeSnapshot(3, eastOfCentre(200.0), isInfrastructure = true, isOnline = false)
        val offTable = SpatialNodeSnapshot(4, eastOfCentre(2000.0), isInfrastructure = true)
        val nodes = listOf(tower, pin, dark, offTable)

        val light = assertNotNull(towerLight(nodes, 0xFEEDFACE.toInt(), geometry, circle))
        assertEquals(400f / 1600f, light.at.x, 1e-4f)
        assertEquals(0.05f, light.at.y, 1e-6f)
        listOf(2, 3, 4).forEach { assertNull(towerLight(nodes, it, geometry, circle), "node $it has no light") }
    }

    @Test
    fun `a ring shows from above and from below`() {
        val mesh = signalRingMeshData(segments = 8)

        assertEquals(emptyList(), misWound(mesh))
        // Two faces of two triangles a segment: one face alone is invisible from under the table's rim.
        assertEquals(8 * 4, mesh.indices.size / 3)
    }
}
