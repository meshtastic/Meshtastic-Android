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

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.runningFold
import org.meshtastic.core.repository.NodeRepository
import org.meshtastic.core.repository.ServiceRepository
import org.meshtastic.proto.MeshPacket
import org.meshtastic.proto.PortNum
import org.meshtastic.sdk.ConnectionState

/**
 * Chirpy's mood events from the app's repositories: alerts and DMs from received text packets, messages from rises in
 * [unread], link loss and return, the local node's battery going low, the node count rising and traceroute replies.
 */
internal fun chirpyMoodEvents(
    service: ServiceRepository,
    nodes: NodeRepository,
    unread: Flow<UnreadMessages?>,
): Flow<ChirpyMoodEvent> {
    val unreadCues = UnreadCueTracker()
    return merge(
        service.meshPacketFlow.mapNotNull { textEvent(it, nodes.myNodeInfo.value?.myNodeNum) },
        unread.mapNotNull { if (unreadCues.cue(it) != null) ChirpyMoodEvent.MESSAGE else null },
        service.connectionState.mapNotNull(::linked).distinctUntilChanged().drop(1).map {
            if (it) ChirpyMoodEvent.CONNECTION_RESTORED else ChirpyMoodEvent.CONNECTION_LOST
        },
        nodes.ourNodeInfo
            .map { it?.batteryLevel in LOW_BATTERY_PERCENTS }
            .distinctUntilChanged()
            .mapNotNull {
                if (it) ChirpyMoodEvent.LOW_BATTERY else null
            },
        nodes.totalNodeCount
            .edges { before, now -> before != null && now > before }
            .mapNotNull { if (it) ChirpyMoodEvent.NODE_JOINED else null },
        service.tracerouteResponse
            .drop(1)
            .filterNotNull()
            .distinctUntilChangedBy { it.requestId }
            .mapNotNull { if (it.hasOverlay) ChirpyMoodEvent.TRACEROUTE_SUCCESS else null },
    )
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
private val LOW_BATTERY_PERCENTS = 1..20
