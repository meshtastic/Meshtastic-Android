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

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import okio.ByteString.Companion.encodeUtf8
import org.meshtastic.core.model.service.TracerouteResponse
import org.meshtastic.proto.Data
import org.meshtastic.proto.MeshPacket
import org.meshtastic.proto.PortNum
import org.meshtastic.sdk.ConnectionState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.seconds

/** Expected events come from the approved design: what each mesh source makes Chirpy feel, and when it must not. */
@OptIn(ExperimentalCoroutinesApi::class)
class ChirpyMoodFeedTest {
    private val packets = MutableSharedFlow<MeshPacket>(extraBufferCapacity = 8)
    private val unread = MutableStateFlow<UnreadMessages?>(UnreadMessages(ME, 3))
    private val connection = MutableStateFlow<ConnectionState>(ConnectionState.Connected)
    private val battery = MutableStateFlow<Int?>(10)
    private val nodeCount = MutableStateFlow(5)
    private val traceroutes = MutableStateFlow<TracerouteResponse?>(null)
    private val sources =
        ChirpyMoodSources(packets, unread, connection, battery, nodeCount, traceroutes, myNodeNum = { ME })

    private fun TestScope.collected(): MutableList<ChirpyMoodEvent> {
        val events = mutableListOf<ChirpyMoodEvent>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            chirpyMoodEvents(sources).collect(events::add)
        }
        return events
    }

    private fun text(from: Int, to: Int, body: String) = MeshPacket.Builder()
        .also {
            it.from = from
            it.to = to
            it.decoded =
                Data.Builder()
                    .also { d ->
                        d.portnum = PortNum.TEXT_MESSAGE_APP
                        d.payload = body.encodeUtf8()
                    }
                    .build()
        }
        .build()

    @Test
    fun `first values fire nothing even with the battery already low`() = runTest(timeout = 10.seconds) {
        val events = collected()
        assertEquals(emptyList(), events)
        battery.value = 50
        battery.value = 15
        nodeCount.value = 6
        assertEquals(
            listOf(ChirpyMoodEvent.BATTERY_OK, ChirpyMoodEvent.LOW_BATTERY, ChirpyMoodEvent.NODE_JOINED),
            events,
        )
    }

    @Test
    fun `a bell is an alert only from someone else and a text to us is a DM`() = runTest(timeout = 10.seconds) {
        val events = collected()
        packets.emit(text(from = ME, to = OTHER, body = "\u0007 test"))
        packets.emit(text(from = OTHER, to = BROADCAST, body = "\u0007 help"))
        packets.emit(text(from = OTHER, to = ME, body = "hi"))
        packets.emit(text(from = OTHER, to = BROADCAST, body = "hi all"))
        assertEquals(listOf(ChirpyMoodEvent.ALERT, ChirpyMoodEvent.DIRECT_MESSAGE), events)
    }

    @Test
    fun `opening disconnected starts sleepy and the first link up is a restore`() = runTest(timeout = 10.seconds) {
        connection.value = ConnectionState.Disconnected
        val events = collected()
        connection.value = ConnectionState.Connected
        assertEquals(listOf(ChirpyMoodEvent.CONNECTION_LOST, ChirpyMoodEvent.CONNECTION_RESTORED), events)
    }

    @Test
    fun `the node count filling from zero or rising while disconnected is no join`() = runTest(timeout = 10.seconds) {
        nodeCount.value = 0
        val events = collected()
        nodeCount.value = 40
        connection.value = ConnectionState.Disconnected
        nodeCount.value = 41
        assertEquals(listOf(ChirpyMoodEvent.CONNECTION_LOST), events)
    }

    @Test
    fun `the battery climbing out of the low range is OK`() = runTest(timeout = 10.seconds) {
        battery.value = 50
        val events = collected()
        battery.value = 15
        battery.value = 60
        assertEquals(listOf(ChirpyMoodEvent.LOW_BATTERY, ChirpyMoodEvent.BATTERY_OK), events)
    }

    private companion object {
        const val ME = 0x1234
        const val OTHER = 0x5678
        const val BROADCAST = -1
    }
}
