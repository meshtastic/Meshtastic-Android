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

import okio.ByteString.Companion.toByteString
import org.meshtastic.core.model.MeshLog
import org.meshtastic.feature.map.terrain.spatial.LatLon
import org.meshtastic.feature.map.terrain.spatial.SpatialCircle
import org.meshtastic.feature.map.terrain.spatial.SpatialFrame
import org.meshtastic.feature.map.terrain.spatial.SpatialHeightGrid
import org.meshtastic.feature.map.terrain.spatial.SpatialModelTransform
import org.meshtastic.feature.map.terrain.spatial.SpatialNodeSnapshot
import org.meshtastic.feature.map.terrain.spatial.SpatialSignal
import org.meshtastic.feature.map.terrain.spatial.SpatialTerrainGeometry
import org.meshtastic.proto.Data
import org.meshtastic.proto.FromRadio
import org.meshtastic.proto.MeshPacket
import org.meshtastic.proto.Neighbor
import org.meshtastic.proto.NeighborInfo
import org.meshtastic.proto.PortNum
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TerrainLinksTest {
    private val circle = SpatialCircle(47.61, -122.33, 800.0)

    private fun eastOfCentre(meters: Double) =
        LatLon(circle.latitude, circle.longitude + meters / circle.metersPerDegreeLongitude)

    private val radio = SpatialNodeSnapshot(1, eastOfCentre(0.0), isConnectedRadio = true)
    private val direct = SpatialNodeSnapshot(2, eastOfCentre(100.0), hopsAway = 0)
    private val third = SpatialNodeSnapshot(3, eastOfCentre(200.0), hopsAway = 1)
    private val fourth = SpatialNodeSnapshot(4, eastOfCentre(300.0), hopsAway = 1)
    private val nodes = listOf(radio, direct, third, fourth)
    private val now = 1_000_000L
    private val geometry =
        SpatialTerrainGeometry(
            SpatialHeightGrid(5, 5, FloatArray(25), BooleanArray(25) { true }, 0f, 0f),
            SpatialModelTransform(SpatialFrame(circle.bounds), 0.0, 0.0),
        )

    private fun report(reporter: Long, neighbor: Long, snr: Float, age: Long = 60, viaMqtt: Boolean = false) =
        NeighborReport(reporter, neighbor, snr, now - age, viaMqtt)

    private fun links(vararg reports: NeighborReport) =
        terrainLinks(reports.toList(), nodes, now) { if (it >= 0) SpatialSignal.GOOD else SpatialSignal.BAD }

    // Node 0 given a position, so only the node 0 rule can leave its reports out.
    private fun linksWithNodeZero(vararg reports: NeighborReport) =
        terrainLinks(reports.toList(), nodes + SpatialNodeSnapshot(0, eastOfCentre(400.0)), now) { SpatialSignal.GOOD }

    @Test
    fun `two nodes that report each other are one link under the lower number`() {
        val links = links(report(4, 3, 5f), report(3, 4, 5f))

        assertEquals(listOf(3L to 4L), links.map { it.a to it.b })
        assertEquals(listOf(false), links.map { it.isOneWay })
    }

    @Test
    fun `a link is rated by the worse of its two directions`() {
        val links = links(report(3, 4, 5f), report(4, 3, -8f))

        assertEquals(listOf(SpatialSignal.BAD), links.map { it.signal }.distinct())
    }

    @Test
    fun `a pair only one node reports is a one-way link`() {
        assertEquals(listOf(TerrainLink(3, 4, SpatialSignal.GOOD, isOneWay = true)), links(report(4, 3, 5f)))
    }

    @Test
    fun `a report of a node with no position gives no link`() {
        assertEquals(emptyList(), links(report(3, 9, 5f), report(9, 4, 5f)))
    }

    @Test
    fun `a report that came over MQTT gives no link`() {
        assertEquals(emptyList(), links(report(3, 4, 5f, viaMqtt = true)))
    }

    @Test
    fun `a report is kept for a day and no longer`() {
        assertEquals(1, links(report(3, 4, 5f, age = 24 * 60 * 60)).size)
        assertEquals(emptyList(), links(report(3, 4, 5f, age = 24 * 60 * 60 + 1)))
    }

    @Test
    fun `the newest report of a direction is the one that counts whatever order they come in`() {
        val links = links(report(3, 4, 5f, age = 10), report(3, 4, -8f, age = 100))

        assertEquals(listOf(SpatialSignal.GOOD), links.map { it.signal })
    }

    @Test
    fun `the radio's link to a node it hears is left to the table's own arc`() {
        // Node 2 is heard by the radio directly, which the table already joins; node 3 is a hop away by the radio.
        val links = links(report(2, 1, 5f), report(3, 1, 5f))

        assertEquals(listOf(1L to 3L), links.map { it.a to it.b })
    }

    @Test
    fun `a node's report of itself gives no link`() {
        assertEquals(emptyList(), links(report(3, 3, 5f)))
    }

    @Test
    fun `a report from node 0 gives no link`() {
        assertEquals(emptyList(), linksWithNodeZero(report(0, 4, 5f)))
    }

    @Test
    fun `a report of node 0 gives no link`() {
        // Firmware reads a lone neighbor numbered 0 as a dummy report.
        assertEquals(emptyList(), linksWithNodeZero(report(3, 0, 5f)))
    }

    @Test
    fun `a report is read from its packet's sender not the log's node and a request gives none`() {
        fun log(packet: MeshPacket) = MeshLog(
            uuid = "u",
            message_type = "Packet",
            received_date = 2_000_500,
            raw_message = "",
            // The connected node's packets are logged under NODE_NUM_LOCAL.
            fromNum = MeshLog.NODE_NUM_LOCAL,
            portNum = PortNum.NEIGHBORINFO_APP.value,
            fromRadio = FromRadio.Builder().also { it.packet = packet }.build(),
        )
        val neighbor =
            Neighbor.Builder()
                .also {
                    it.node_id = 4
                    it.snr = 5.5f
                }
                .build()
        val info = NeighborInfo.Builder().also { it.neighbors = listOf(neighbor) }.build()
        fun packet(payload: ByteArray, wantResponse: Boolean) = MeshPacket.Builder()
            .also { p ->
                p.from = 3
                p.via_mqtt = true
                p.decoded =
                    Data.Builder()
                        .also {
                            it.portnum = PortNum.NEIGHBORINFO_APP
                            it.payload = payload.toByteString()
                            it.want_response = wantResponse
                        }
                        .build()
            }
            .build()

        val reports = neighborReports(listOf(log(packet(info.encode(), false)), log(packet(ByteArray(0), true))))

        assertEquals(listOf(NeighborReport(3, 4, 5.5f, 2_000, viaMqtt = true)), reports)
    }

    @Test
    fun `a two-way link between two nodes in one place draws no broken vertices`() {
        val sameSpot = SpatialNodeSnapshot(4, third.coordinate, hopsAway = 1)
        val markers = nodeMarkers(geometry, listOf(third, sameSpot), circle)

        val mesh = markerMeshData(markers, meshLinks = listOf(TerrainLink(3, 4, SpatialSignal.GOOD, isOneWay = false)))

        assertTrue(mesh!!.positions.all { it.isFinite() })
    }

    @Test
    fun `a link is drawn only between two nodes that both stand on the table`() {
        val offTable = SpatialNodeSnapshot(5, eastOfCentre(2000.0))
        val markers = nodeMarkers(geometry, listOf(third, fourth, offTable), circle)
        val tops = markers.associate { it.node.id to it.top }

        val lines =
            linkLines(
                markers,
                listOf(
                    TerrainLink(3, 4, SpatialSignal.GOOD, isOneWay = true),
                    TerrainLink(4, 5, SpatialSignal.GOOD, isOneWay = false),
                ),
            )

        assertEquals(listOf(tops[3L] to tops[4L]), lines.map { it.from to it.to })
        assertEquals(listOf(true), lines.map { it.isDashed })
    }

    @Test
    fun `dashes are whole and centered and as many as fit`() {
        fun assertDashes(expected: List<Pair<Float, Float>>, length: Float) {
            val dashes = dashes(length, dash = 0.004f, gap = 0.003f)
            assertEquals(expected.size, dashes.size, "dashes in $length")
            expected.forEachIndexed { i, (start, end) ->
                assertEquals(start, dashes[i].start, 1e-6f)
                assertEquals(end, dashes[i].endInclusive, 1e-6f)
            }
        }
        // Three dashes and two gaps take 0.018 of 0.02, leaving 0.001 at each end.
        assertDashes(listOf(0.001f to 0.005f, 0.008f to 0.012f, 0.015f to 0.019f), 0.02f)
        // Two dashes and a gap fit 0.011 exactly.
        assertDashes(listOf(0f to 0.004f, 0.007f to 0.011f), 0.011f)
        assertDashes(listOf(0f to 0.003f), 0.003f)
    }
}
