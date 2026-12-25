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
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin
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

    // Regression: the windows lie flat across the cupola, half of each inside it, instead of on its sloping sides.
    @Test
    fun `the cupola's side windows lie on its sides`() {
        val positions = MeshAccumulator().apply { stationWindows() }.build().positions
        val side = 2 * PI / STATION_CUPOLA_SIDES
        val offSide =
            (positions.indices step 3).mapNotNull { at ->
                val x = positions[at] - STATION_CUPOLA_X
                val up = positions[at + 1] - STATION_CUPOLA_BOTTOM
                val z = positions[at + 2] - STATION_UNITY_Z
                val middle = (floor(atan2(z.toDouble(), x.toDouble()) / side) + 0.5) * side
                // The sides widen from a radius of 1.2 mm to 1.7 mm over the cupola's 2 mm.
                val wall = (0.0012 + 0.0005 * up / 0.002) * cos(side / 2)
                (x * cos(middle) + z * sin(middle) - wall).takeIf { up > 1e-5f }
            }

        assertEquals(STATION_CUPOLA_SIDES * 24, offSide.size)
        assertTrue(offSide.all { abs(it) < 1e-4 }, "up to ${offSide.maxOf { abs(it) }} m off")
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
