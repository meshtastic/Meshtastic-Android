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

import org.meshtastic.feature.map.terrain.spatial.BearingMarker
import org.meshtastic.feature.map.terrain.spatial.LatLon
import org.meshtastic.feature.map.terrain.spatial.SpatialBearingMarkers
import org.meshtastic.feature.map.terrain.spatial.SpatialNodeSnapshot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class TableBearingMarkersTest {
    private val home = LatLon(45.0, -93.0)
    private val far = LatLon(45.1, -93.0)

    @Test
    fun `the connected radio is where the user stands and never a marker of its own`() {
        val radio = SpatialNodeSnapshot(id = 1, coordinate = home, isConnectedRadio = true)
        val other = SpatialNodeSnapshot(id = 2, coordinate = far, lastHeard = 100)
        val inputs = bearingInputs(listOf(other, radio))
        assertEquals(home, inputs.own?.coordinate)
        assertEquals(listOf(2), inputs.nodes.map { it.num })
    }

    @Test
    fun `without a connected radio there is no own fix`() {
        val inputs = bearingInputs(listOf(SpatialNodeSnapshot(id = 2, coordinate = far)))
        assertNull(inputs.own)
    }

    @Test
    fun `a node due east and above sits on the ring at plus x and table height`() {
        // North is -z on the map, so east is +x; the ring is 0.04 m past the 0.5 m disk and 0.02 m up.
        val direction =
            SpatialBearingMarkers.roomDirection(northYaw = 0f, bearingDegrees = 90.0, elevationDegrees = 30.0)
        val marker = BearingMarker(2, 90.0, 1000.0, 30.0, direction, 0)
        val at = ringPosition(marker)
        assertEquals(0.54f, at.x, 1e-4f)
        assertEquals(0.02f, at.y, 1e-4f)
        assertEquals(0f, at.z, 1e-4f)
    }
}
