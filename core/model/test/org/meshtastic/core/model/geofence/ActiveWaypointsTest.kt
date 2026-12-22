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
package org.meshtastic.core.model.geofence

import org.meshtastic.core.model.DataPacket
import org.meshtastic.core.model.NodeAddress
import org.meshtastic.proto.Waypoint
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ActiveWaypointsTest {

    private val now = 1000L

    private fun packet(wp: Waypoint) = DataPacket(to = "!abcdabcd", channel = 0, waypoint = wp)

    /** The P1 regression: re-broadcasts of the same waypoint are separate rows; latest transmission must win. */
    @Test
    fun latestTransmissionWinsPerWaypointId() {
        val old =
            packet(
                Waypoint.Builder()
                    .also { wb ->
                        wb.id = 42
                        wb.geofence_radius = 100
                        wb.expire = 0
                    }
                    .build(),
            )
        val new =
            packet(
                Waypoint.Builder()
                    .also { wb ->
                        wb.id = 42
                        wb.geofence_radius = 5000
                        wb.expire = 0
                    }
                    .build(),
            )

        val active = listOf(old, new).activeWaypointPackets(now, ourNode)

        assertEquals(1, active.size)
        assertEquals(5000, active[42]?.waypoint?.geofence_radius)
    }

    @Test
    fun expiredWaypointsAreDropped() {
        val expired =
            packet(
                Waypoint.Builder()
                    .also { wb ->
                        wb.id = 1
                        wb.geofence_radius = 100
                        wb.expire = 500
                    }
                    .build(),
            ) // before now=1000
        val active =
            packet(
                Waypoint.Builder()
                    .also { wb ->
                        wb.id = 2
                        wb.geofence_radius = 100
                        wb.expire = 2000
                    }
                    .build(),
            ) // after now
        val never =
            packet(
                Waypoint.Builder()
                    .also { wb ->
                        wb.id = 3
                        wb.geofence_radius = 100
                        wb.expire = 0
                    }
                    .build(),
            ) // never expires

        val result = listOf(expired, active, never).activeWaypointPackets(now, ourNode)

        assertFalse(result.containsKey(1))
        assertTrue(result.containsKey(2))
        assertTrue(result.containsKey(3))
    }

    // Firmware reads expire as uint32 (meshUtils.h); a signed compare drops values above Int.MAX_VALUE.
    @Test
    fun `an expiry above Int MAX_VALUE is read unsigned`() {
        val far =
            packet(
                Waypoint.Builder()
                    .also { wb ->
                        wb.id = 4
                        wb.geofence_radius = 100
                        wb.expire = 4_000_000_000L.toInt()
                    }
                    .build(),
            )

        val result = listOf(far).activeWaypointPackets(now, ourNode)

        assertTrue(result.containsKey(4))
    }

    private val myNodeNum = 7

    private fun geofence(id: Int) = Waypoint.Builder()
        .also { wb ->
            wb.id = id
            wb.geofence_radius = 100
            wb.notify_on_enter = true
        }
        .build()

    private fun localPacket(wp: Waypoint) = DataPacket(to = "!abcdabcd", channel = 0, waypoint = wp) // from = ^local

    private fun remotePacket(wp: Waypoint) =
        DataPacket(to = "!abcdabcd", channel = 0, waypoint = wp).also { it.from = "!00000009" } // node 9

    @Test
    fun geofencesToMonitorKeepsOwnDropsForeign() {
        val packets = listOf(localPacket(geofence(1)), remotePacket(geofence(2)))

        val monitored = packets.geofencesToMonitor(myNodeNum, optedInIds = emptySet()).map { it.id }

        assertEquals(listOf(1), monitored) // only the locally-created geofence
    }

    @Test
    fun geofencesToMonitorIncludesOptedInForeign() {
        val packets = listOf(localPacket(geofence(1)), remotePacket(geofence(2)))

        val monitored = packets.geofencesToMonitor(myNodeNum, optedInIds = setOf(2)).map { it.id }.sorted()

        assertEquals(listOf(1, 2), monitored) // opting into #2 adds the foreign geofence back
    }

    @Test
    fun geofencesToMonitorDropsWaypointsWithNoCrossingNotifications() {
        val silent =
            localPacket(
                Waypoint.Builder()
                    .also { wb ->
                        wb.id = 1
                        wb.geofence_radius = 100
                    }
                    .build(),
            ) // notify_on_enter/exit both false

        assertTrue(listOf(silent).geofencesToMonitor(myNodeNum, optedInIds = emptySet()).isEmpty())
    }

    private val ourNode = 0x1234abcd

    private fun zoneRow(from: String, localOnly: Boolean = true, expire: Int = 0) = packet(
        Waypoint.Builder()
            .also { wb ->
                wb.id = 7
                wb.geofence_radius = 250
                wb.local_only = localOnly
                wb.expire = expire
            }
            .build(),
    )
        .also { it.from = from }

    @Test
    fun aRemoteRowStoredAfterOurLocalOnlyWaypointDoesNotReplaceIt() {
        val ours = zoneRow(from = NodeAddress.ID_LOCAL)
        val remote = zoneRow(from = "!0000beef", localOnly = false)

        val active = listOf(ours, remote).activeWaypointPackets(now, ourNode)

        assertEquals(true, active[7]?.waypoint?.local_only)
    }

    @Test
    fun ourNodeEchoOfALocalOnlyWaypointIsOursToo() {
        val echo = zoneRow(from = NodeAddress.numToDefaultId(ourNode))
        val remote = zoneRow(from = "!0000beef", localOnly = false)

        val active = listOf(echo, remote).activeWaypointPackets(now, ourNode)

        assertEquals(true, active[7]?.waypoint?.local_only)
    }

    @Test
    fun ourOwnLaterRowStillExpiresOurLocalOnlyWaypoint() {
        val ours = zoneRow(from = NodeAddress.ID_LOCAL)
        val deleted = zoneRow(from = NodeAddress.ID_LOCAL, expire = 1)

        assertTrue(listOf(ours, deleted).activeWaypointPackets(now, ourNode).isEmpty())
    }
}
