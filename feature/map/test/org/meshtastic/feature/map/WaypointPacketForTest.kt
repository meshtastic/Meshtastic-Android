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
package org.meshtastic.feature.map

import org.meshtastic.core.model.NodeAddress
import org.meshtastic.proto.Waypoint
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Where design#190 says a waypoint may go: a local-only one never to the mesh, and a zone only on a local-only one. */
class WaypointPacketForTest {

    private val broadcast = "0${NodeAddress.ID_BROADCAST}"
    private val myNodeNum = 0x1234abcd

    private fun waypoint(localOnly: Boolean, precision: Int? = null) = Waypoint.Builder()
        .also { wb ->
            wb.id = 42
            wb.geofence_radius = 250
            wb.local_only = localOnly
            wb.inside_position_precision = precision
        }
        .build()

    @Test
    fun `a local-only waypoint goes to our own node not the broadcast it was asked for`() {
        val packet = waypointPacketFor(waypoint(localOnly = true), broadcast, myNodeNum)

        assertEquals(NodeAddress.numToDefaultId(myNodeNum), packet?.to)
    }

    @Test
    fun `a local-only waypoint is not sent while our node number is unknown`() {
        assertNull(waypointPacketFor(waypoint(localOnly = true), broadcast, myNodeNum = null))
    }

    @Test
    fun `a local-only waypoint keeps its zone precision`() {
        val packet = waypointPacketFor(waypoint(localOnly = true, precision = 0), broadcast, myNodeNum)

        assertEquals(0, packet?.waypoint?.inside_position_precision)
    }

    @Test
    fun `a shared waypoint goes out without a zone precision`() {
        val packet = waypointPacketFor(waypoint(localOnly = false, precision = 13), broadcast, myNodeNum)

        assertEquals(NodeAddress.ID_BROADCAST, packet?.to)
        assertNull(packet?.waypoint?.inside_position_precision)
    }
}
