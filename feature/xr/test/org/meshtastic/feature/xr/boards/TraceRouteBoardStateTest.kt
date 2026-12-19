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
package org.meshtastic.feature.xr.boards

import okio.ByteString.Companion.toByteString
import org.meshtastic.core.model.MeshLog
import org.meshtastic.core.model.Node
import org.meshtastic.core.model.NodeAddress
import org.meshtastic.proto.Data
import org.meshtastic.proto.FromRadio
import org.meshtastic.proto.MeshPacket
import org.meshtastic.proto.PortNum
import org.meshtastic.proto.RouteDiscovery
import org.meshtastic.proto.User
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

class TraceRouteBoardStateTest {

    private val nodes =
        listOf(US to "Base", RELAY to "Ridge", TARGET to "Cabin").associate { (num, name) ->
            num to Node(num = num, user = User.Builder().long_name(name).build())
        }

    private fun route(
        relays: List<Int> = emptyList(),
        snrTowards: List<Int> = emptyList(),
        relaysBack: List<Int> = emptyList(),
        snrBack: List<Int> = emptyList(),
    ): RouteDiscovery = RouteDiscovery.Builder()
        .also {
            it.route = relays
            it.snr_towards = snrTowards
            it.route_back = relaysBack
            it.snr_back = snrBack
        }
        .build()

    @Suppress("LongParameterList")
    private fun log(
        receivedMillis: Long,
        from: Int = TARGET,
        to: Int = US,
        id: Int = 0,
        requestId: Int = 0,
        wantResponse: Boolean = false,
        route: RouteDiscovery = route(),
    ): MeshLog {
        val data =
            Data.Builder()
                .also {
                    it.portnum = PortNum.TRACEROUTE_APP
                    it.want_response = wantResponse
                    it.request_id = requestId
                    it.payload = RouteDiscovery.ADAPTER.encode(route).toByteString()
                }
                .build()
        val packet =
            MeshPacket.Builder()
                .also {
                    it.from = from
                    it.to = to
                    it.id = id
                    it.hop_start = 3
                    it.decoded = data
                }
                .build()
        return MeshLog(
            uuid = "$receivedMillis",
            message_type = "Packet",
            received_date = receivedMillis,
            raw_message = "",
            fromNum = from,
            portNum = PortNum.TRACEROUTE_APP.value,
            fromRadio = FromRadio.Builder().packet(packet).build(),
        )
    }

    private fun showing(vararg responses: MeshLog, requests: List<MeshLog> = emptyList()) =
        assertIs<TraceRouteBoardState.Showing>(traceRouteBoardState(responses.toList(), requests, nodes))

    @Test
    fun `the newest response addressed to us is the route shown`() {
        val tracedUs = log(receivedMillis = 9_000, wantResponse = true)
        val toEveryone = log(receivedMillis = 8_000, to = NodeAddress.NODENUM_BROADCAST)
        val older = log(receivedMillis = 1_000, from = RELAY)
        val newest = log(receivedMillis = 3_000, from = TARGET)
        val middle = log(receivedMillis = 2_000, from = RELAY)

        val state = showing(tracedUs, older, toEveryone, newest, middle)

        assertEquals(3_000, state.receivedMillis)
        assertEquals(listOf(US, TARGET), state.forward.map { it.nodeNum })
        assertEquals(
            TraceRouteBoardState.NoRoutes,
            traceRouteBoardState(listOf(tracedUs, toEveryone), emptyList(), nodes),
        )
    }

    @Test
    fun `each stop after the first carries the SNR it heard the packet at`() {
        val route =
            route(
                relays = listOf(RELAY),
                snrTowards = listOf(24, -20),
                relaysBack = listOf(RELAY, STRANGER),
                snrBack = listOf(-12, 9, 40),
            )

        val state = showing(log(receivedMillis = 1_000, route = route))

        assertEquals(
            listOf(
                TraceRouteStop(US, "Base", null),
                TraceRouteStop(RELAY, "Ridge", 6f),
                TraceRouteStop(TARGET, "Cabin", -5f),
            ),
            state.forward,
        )
        assertEquals(listOf(null, -3f, 2.25f, 10f), state.back?.map { it.snr })
        assertEquals(1, state.hopsTowards)
        assertEquals(2, state.hopsBack)
    }

    @Test
    fun `a relay that did not add itself has no name and a node missing from the DB is named by its id`() {
        val route = route(relays = listOf(NodeAddress.NODENUM_BROADCAST, STRANGER), snrTowards = listOf(-128, 8, -128))

        val state = showing(log(receivedMillis = 1_000, route = route))

        assertEquals(listOf("Base", null, "!00a1b2c3", "Cabin"), state.forward.map { it.name })
        assertEquals(listOf(null, null, 2f, null), state.forward.map { it.snr })
        assertEquals(2, state.hopsTowards)
    }

    @Test
    fun `an SNR list that does not line up with the stops gives no readings`() {
        val tooFew = route(relays = listOf(RELAY), snrTowards = listOf(24))
        val tooMany = route(relays = listOf(RELAY), snrTowards = listOf(24, 24, 24))

        listOf(tooFew, tooMany).forEach { route ->
            assertEquals(
                listOf(null, null, null),
                showing(log(receivedMillis = 1_000, route = route)).forward.map { it.snr },
            )
        }
    }

    @Test
    fun `a response answering our request is timed and any other is observed`() {
        val request = log(receivedMillis = 1_000, from = US, to = TARGET, id = 77, wantResponse = true)
        val unsent = log(receivedMillis = 500, from = US, to = TARGET, id = 0, wantResponse = true)

        val answered = showing(log(receivedMillis = 4_200, requestId = 77), requests = listOf(unsent, request))
        val overheard = showing(log(receivedMillis = 4_200, requestId = 0), requests = listOf(unsent, request))

        assertEquals(false, answered.isObserved)
        assertEquals(3_200, answered.roundTripMillis)
        assertEquals(true, overheard.isObserved)
        assertNull(overheard.roundTripMillis)
    }

    @Test
    fun `a response without a return route shows none rather than an empty one`() {
        val state = showing(log(receivedMillis = 1_000, route = route(snrTowards = listOf(12))))

        assertNull(state.back)
        assertNull(state.hopsBack)
        assertEquals(0, state.hopsTowards)
    }

    private companion object {
        const val US = 0x10
        const val RELAY = 0x20
        const val TARGET = 0x30
        const val STRANGER = 0x00A1B2C3
    }
}
