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
package org.meshtastic.core.ui.board

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.meshtastic.core.model.MeshLog
import org.meshtastic.core.model.Node
import org.meshtastic.core.model.widget.TelemetryLog
import org.meshtastic.core.repository.ConnectionStateProvider
import org.meshtastic.core.testing.node.FakeNodeRepository
import org.meshtastic.core.testing.packet.FakeMeshLogRepository
import org.meshtastic.core.testing.platform.FakeLocaleUnitsProvider
import org.meshtastic.proto.Data
import org.meshtastic.proto.FromRadio
import org.meshtastic.proto.MeshPacket
import org.meshtastic.proto.PortNum
import org.meshtastic.proto.Telemetry
import org.meshtastic.sdk.ConnectionState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.seconds

class BoardsFeedTest {

    private fun traceLog(fromNum: Int, wantResponse: Boolean) = MeshLog(
        uuid = "$fromNum-$wantResponse",
        message_type = "Packet",
        received_date = 1_000,
        raw_message = "",
        fromNum = fromNum,
        portNum = PortNum.TRACEROUTE_APP.value,
        fromRadio =
        FromRadio.Builder()
            .packet(
                MeshPacket.Builder()
                    .decoded(Data.Builder().portnum(PortNum.TRACEROUTE_APP).want_response(wantResponse).build())
                    .build(),
            )
            .build(),
    )

    @Test
    fun `only trace route requests this app sent awaiting a reply are matched to responses`() {
        val ours = traceLog(MeshLog.NODE_NUM_LOCAL, wantResponse = true)
        val relayed = traceLog(fromNum = REMOTE, wantResponse = true)
        val ourReply = traceLog(MeshLog.NODE_NUM_LOCAL, wantResponse = false)

        assertEquals(listOf(ours), localTraceRouteRequests(listOf(relayed, ours, ourReply)))
    }

    @Test
    fun `a picked node drives both boards`() {
        val nodes =
            listOf(Node(num = OURS, lastHeard = 900), Node(num = 2, lastHeard = 500), Node(num = 3, lastHeard = 800))

        assertEquals(BoardNodes(tracked = 2, telemetry = 2), boardNodes(2, OURS, nodes))
    }

    @Test
    fun `with no pick telemetry shows our radio and the tracker the newest heard other node`() {
        val nodes =
            listOf(
                Node(num = OURS, lastHeard = 900),
                Node(num = 2, lastHeard = 500),
                Node(num = 3, lastHeard = 800),
                Node(num = 4, lastHeard = 950, isIgnored = true),
            )

        assertEquals(BoardNodes(tracked = 3, telemetry = OURS), boardNodes(null, OURS, nodes))
        // A pick of our own radio, or of a node no longer in the DB, still tracks another node.
        assertEquals(BoardNodes(tracked = 3, telemetry = OURS), boardNodes(OURS, OURS, nodes))
        assertEquals(BoardNodes(tracked = 3, telemetry = OURS), boardNodes(99, OURS, nodes))
    }

    @Test
    fun `the tracker passes over an ignored node however recently it was heard`() {
        val nodes =
            listOf(
                Node(num = OURS, lastHeard = 900),
                Node(num = REMOTE, lastHeard = 800, isIgnored = true),
                Node(num = OTHER, lastHeard = 500),
                Node(num = SILENT, lastHeard = 0),
            )

        assertEquals(OTHER, lastHeardOther(nodes, ourNum = OURS))
    }

    @Test
    fun `telemetry loaded for one node is never shown for another`() {
        val log = TelemetryLog(newestRows = listOf(Telemetry.Builder().time(1).build()))

        assertEquals(TelemetryLog(), telemetryFor(REMOTE, OURS to log))
        assertEquals(log, telemetryFor(OURS, OURS to log))
    }

    @Test
    fun `the boards recompute on every tick while the mesh is quiet`() = runTest(timeout = 10.seconds) {
        val ticks = MutableSharedFlow<Unit>()
        val connection =
            object : ConnectionStateProvider {
                override val connectionState: StateFlow<ConnectionState> =
                    MutableStateFlow(ConnectionState.Connected)

                override val connectPending: StateFlow<Boolean> = MutableStateFlow(false)
            }
        val sources =
            BoardsSources(FakeNodeRepository(), FakeMeshLogRepository(), connection, FakeLocaleUnitsProvider())
        val seen = mutableListOf<BoardsSnapshot>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            boardsFeed(sources, ticks).collect(seen::add)
        }

        ticks.emit(Unit)
        val afterFirst = seen.size
        ticks.emit(Unit)
        ticks.emit(Unit)

        assertEquals(afterFirst + 2, seen.size)
    }

    private companion object {
        const val OURS = 1
        const val REMOTE = 2
        const val OTHER = 3
        const val SILENT = 4
    }
}
