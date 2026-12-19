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

import org.meshtastic.core.model.MeshLog
import org.meshtastic.feature.map.terrain.spatial.LatLon
import org.meshtastic.feature.map.terrain.spatial.SpatialRouteEntry
import org.meshtastic.feature.map.terrain.spatial.SpatialRoutePoint
import org.meshtastic.proto.Data
import org.meshtastic.proto.FromRadio
import org.meshtastic.proto.MeshPacket
import org.meshtastic.proto.PortNum
import org.meshtastic.proto.Position
import org.meshtastic.proto.RouteDiscovery
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SpatialRouteRecordsTest {
    private val us = 0x5EA70001
    private val relay = 0x5EA70002
    private val them = 0x5EA70003

    /** The answer to a trace from [us] to [them] through [relay] each way, as the radio hands it over. */
    private fun answer(uuid: String, wantResponse: Boolean = false): MeshLog {
        val discovery =
            RouteDiscovery.Builder()
                .apply {
                    route = listOf(relay)
                    snr_towards = listOf(20, 24)
                    route_back = listOf(relay)
                    snr_back = listOf(16, 12)
                }
                .build()
        val data =
            Data.Builder()
                .apply {
                    portnum = PortNum.TRACEROUTE_APP
                    want_response = wantResponse
                    payload = RouteDiscovery.ADAPTER.encodeByteString(discovery)
                }
                .build()
        val packet =
            MeshPacket.Builder()
                .apply {
                    from = them
                    to = us
                    hop_start = 3
                    decoded = data
                }
                .build()
        return MeshLog(
            uuid = uuid,
            message_type = "Packet",
            received_date = 1_700_000_000_000,
            raw_message = "",
            fromNum = them,
            portNum = PortNum.TRACEROUTE_APP.value,
            fromRadio = FromRadio.Builder().apply { this.packet = packet }.build(),
        )
    }

    private fun at(latitudeI: Int, longitudeI: Int): Position = Position.Builder()
        .apply {
            latitude_i = latitudeI
            longitude_i = longitudeI
        }
        .build()

    @Test
    fun `an answer runs from the tracer to its target and back with its recorded positions`() {
        val record =
            spatialRouteRecords(
                logs = listOf(answer("a")),
                positions =
                mapOf("a" to mapOf(us to at(476_000_000, -1_223_300_000)), "b" to mapOf(them to at(1, 1))),
                names = mapOf(us to "Base", them to ""),
            )
                .single()

        assertEquals(listOf(us, relay, them).map(Int::toLong), record.forward)
        assertEquals(listOf(them, relay, us).map(Int::toLong), record.back)
        assertEquals("Base", record.originName)
        assertEquals("!5ea70003", record.targetName)
        assertEquals(1_700_000_000_000, record.timeMillis)
        assertEquals(setOf(us.toLong()), record.positions.keys)
        assertEquals(47.6, record.positions.getValue(us.toLong()).latitude, 1e-9)
        assertEquals(-122.33, record.positions.getValue(us.toLong()).longitude, 1e-9)
    }

    @Test
    fun `a trace request another node sent is not a route`() {
        assertEquals(emptyList(), spatialRouteRecords(listOf(answer("a", wantResponse = true)), emptyMap(), emptyMap()))
    }

    @Test
    fun `a stored pick that has left the list draws nothing in place of the latest`() {
        val latest = TerrainRoute(listOf(1, 2), listOf(2, 1))
        val entry =
            SpatialRouteEntry(
                id = "a",
                timeMillis = 0,
                originName = "Base",
                targetName = "Ridge",
                hopsTowards = 1,
                hopsBack = 1,
                forward = listOf(SpatialRoutePoint(7, LatLon(0.0, 0.0)), SpatialRoutePoint(9, LatLon(0.0, 0.1))),
                back = listOf(SpatialRoutePoint(9, LatLon(0.0, 0.1)), SpatialRoutePoint(7, LatLon(0.0, 0.0))),
            )

        assertEquals(latest, terrainRouteFor(TerrainRoutePick.Latest, latest, listOf(entry)))
        assertEquals(
            TerrainRoute(listOf(7, 9), listOf(9, 7)),
            terrainRouteFor(TerrainRoutePick.Stored("a"), latest, listOf(entry)),
        )
        assertNull(terrainRouteFor(TerrainRoutePick.Stored("gone"), latest, listOf(entry)))
        assertNull(terrainRouteFor(TerrainRoutePick.None, latest, listOf(entry)))
    }
}
