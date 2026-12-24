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

import org.meshtastic.feature.map.terrain.spatial.SpatialCircle
import org.meshtastic.feature.map.terrain.spatial.SpatialFrame
import org.meshtastic.feature.map.terrain.spatial.SpatialHeightGrid
import org.meshtastic.feature.map.terrain.spatial.SpatialModelTransform
import org.meshtastic.feature.map.terrain.spatial.SpatialStation
import org.meshtastic.feature.map.terrain.spatial.SpatialTerrainGeometry
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TableStationTest {
    @Test
    fun `no face of the station is wound away from its normal`() {
        assertEquals(emptyList(), misWound(stationMeshData()))
    }

    @Test
    fun `the station fits in the room kept above and below its middle`() {
        val positions = stationMeshData().positions

        val reach = (1 until positions.size step 3).maxOf { abs(positions[it]) }

        assertTrue(reach <= SpatialStation.HALF_HEIGHT, "reaches $reach")
    }

    @Test
    fun `the station floats clear of a roof that stands over the hills`() {
        val circle = SpatialCircle(47.61, -122.33, 800.0)
        val flat =
            SpatialTerrainGeometry(
                SpatialHeightGrid(5, 5, FloatArray(25), BooleanArray(25) { true }, 0f, 0f),
                SpatialModelTransform(SpatialFrame(circle.bounds), 0.0, 0.0),
            )
        val roofTop = 0.3f

        val place = stationPlace(angle = 0.0, zoom = 1.0, Ground(emptyList(), emptyList(), flat, circle, null, roofTop))

        assertEquals(roofTop + SpatialStation.CLEARANCE, place.y, 1e-6f)
    }
}
