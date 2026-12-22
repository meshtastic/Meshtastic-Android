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

import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.runningFold
import org.meshtastic.core.model.service.TracerouteResponse
import org.meshtastic.core.repository.NodeRepository
import org.meshtastic.core.repository.ServiceRepository
import org.meshtastic.proto.MeshPacket
import org.meshtastic.proto.PortNum
import org.meshtastic.sdk.ConnectionState

/**
 * Chirpy's mood events. None fires for a source's first value except a link that is already down, which starts him
 * sleepy: alerts and DMs come from received text packets, messages from rises in the unread count, low battery when the
 * local node drops into 1-20 %, node joins from the node count rising while connected, and traceroute replies.
 */
internal fun chirpyMoodEvents(sources: ChirpyMoodSources): Flow<ChirpyMoodEvent> {
    val unreadCues = UnreadCueTracker()
    return merge(
        sources.packets.buffer(PACKET_BUFFER, BufferOverflow.DROP_OLDEST).mapNotNull {
            textEvent(it, sources.myNodeNum())
        },
        sources.unread.conflate().mapNotNull { if (unreadCues.cue(it) != null) ChirpyMoodEvent.MESSAGE else null },
        sources.connection.mapNotNull(::linked).distinctUntilChanged().edges(::linkEvent).filterNotNull(),
        sources.batteryLevel.conflate().map { it in LOW_BATTERY_PERCENTS }.edges(::batteryEvent).filterNotNull(),
        sources.nodeCount
            .conflate()
            .edges { before, now -> before != null && before > 0 && now > before }
            .mapNotNull {
                val connected = sources.connection.value == ConnectionState.Connected
                if (it && connected) ChirpyMoodEvent.NODE_JOINED else null
            },
        sources.traceroutes
            .drop(1)
            .filterNotNull()
            .distinctUntilChangedBy { it.requestId }
            .mapNotNull { if (it.hasOverlay) ChirpyMoodEvent.TRACEROUTE_SUCCESS else null },
    )
}

/** The flows [chirpyMoodEvents] reads, and the local node number at the moment a packet arrives. */
internal class ChirpyMoodSources(
    val packets: Flow<MeshPacket>,
    val unread: Flow<UnreadMessages?>,
    val connection: StateFlow<ConnectionState>,
    val batteryLevel: Flow<Int?>,
    val nodeCount: Flow<Int>,
    val traceroutes: Flow<TracerouteResponse?>,
    val myNodeNum: () -> Int?,
) {
    companion object {
        /** The sources from the app's repositories plus the shell's [unread] totals. */
        fun of(service: ServiceRepository, nodes: NodeRepository, unread: Flow<UnreadMessages?>) = ChirpyMoodSources(
            packets = service.meshPacketFlow,
            unread = unread,
            connection = service.connectionState,
            batteryLevel = nodes.ourNodeInfo.map { it?.batteryLevel },
            nodeCount = nodes.totalNodeCount,
            traceroutes = service.tracerouteResponse,
            myNodeNum = { nodes.myNodeInfo.value?.myNodeNum },
        )
    }
}

/** Alert for a received text carrying the bell character, DM for one sent to [myNodeNum], else null. */
private fun textEvent(packet: MeshPacket, myNodeNum: Int?): ChirpyMoodEvent? {
    val data = packet.decoded?.takeIf { it.portnum == PortNum.TEXT_MESSAGE_APP && packet.from != myNodeNum }
    return when {
        data == null -> null
        data.payload.toByteArray().contains(BELL) -> ChirpyMoodEvent.ALERT
        myNodeNum != null && packet.to == myNodeNum -> ChirpyMoodEvent.DIRECT_MESSAGE
        else -> null
    }
}

/** Low when the battery drops into the low range and OK when it climbs back out; nothing for the first value. */
private fun batteryEvent(before: Boolean?, now: Boolean): ChirpyMoodEvent? = when {
    before == false && now -> ChirpyMoodEvent.LOW_BATTERY
    before == true && !now -> ChirpyMoodEvent.BATTERY_OK
    else -> null
}

/** Lost when the link drops or is already down at the start; restored when it comes back after that. */
private fun linkEvent(before: Boolean?, now: Boolean): ChirpyMoodEvent? = when {
    !now -> ChirpyMoodEvent.CONNECTION_LOST
    before == false -> ChirpyMoodEvent.CONNECTION_RESTORED
    else -> null
}

/** Whether the radio is linked; null while connecting or configuring, which neither loses nor restores it. */
private fun linked(state: ConnectionState): Boolean? = when (state) {
    ConnectionState.Connected,
    is ConnectionState.DeviceSleeping,
    -> true

    ConnectionState.Disconnected,
    is ConnectionState.Failed,
    is ConnectionState.Reconnecting,
    -> false

    else -> null
}

/** Each value paired with the one before it (null for the first), mapped by [edge]. */
private fun <T, R> Flow<T>.edges(edge: (T?, T) -> R): Flow<R> =
    runningFold<T, Pair<T?, T>?>(null) { last, now -> last?.second to now }.filterNotNull().map { (a, b) -> edge(a, b) }

private const val BELL: Byte = 7
private const val PACKET_BUFFER = 64
private val LOW_BATTERY_PERCENTS = 1..20
