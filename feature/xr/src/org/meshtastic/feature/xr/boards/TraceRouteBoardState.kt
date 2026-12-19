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

import org.meshtastic.core.model.MeshLog
import org.meshtastic.core.model.Node
import org.meshtastic.core.model.NodeAddress
import org.meshtastic.core.model.effectiveLongName
import org.meshtastic.core.model.fullRouteDiscovery

/** What the Trace Route board renders: the newest route that was answered or overheard, as Apple's cinema board. */
internal sealed interface TraceRouteBoardState {
    /** No route has been answered or overheard yet. */
    data object NoRoutes : TraceRouteBoardState

    /**
     * [forward] runs from our radio through the relays to the traced node, and [back] the other way; [back] is null
     * when the response reported no return route. [isObserved] marks a response that answers no request this app sent,
     * which also leaves [roundTripMillis] null.
     */
    data class Showing(
        val receivedMillis: Long,
        val isObserved: Boolean,
        val roundTripMillis: Long?,
        val forward: List<TraceRouteStop>,
        val back: List<TraceRouteStop>?,
    ) : TraceRouteBoardState {
        /** Relays between the two ends on the way out. */
        val hopsTowards: Int
            get() = relayCount(forward)

        /** Relays between the two ends on the way back, or null with no return route. */
        val hopsBack: Int?
            get() = back?.let(::relayCount)
    }
}

/**
 * One node on a traced route. [name] is null for a relay that did not add itself, which firmware fills with the
 * broadcast address; a node missing from the node DB is named by its id. [snr] is the signal this stop received the
 * packet at, in dB, null for the first stop and for a reading the firmware marked unknown.
 */
internal data class TraceRouteStop(val nodeNum: Int, val name: String?, val snr: Float?, val viaMqtt: Boolean = false)

/**
 * The board's state from the traceroute [responses] other nodes sent and the [requests] this app sent, in any order.
 * Requests that reached us and responses to a broadcast carry no route from us, so they are passed over.
 */
internal fun traceRouteBoardState(
    responses: List<MeshLog>,
    requests: List<MeshLog>,
    nodes: Map<Int, Node>,
): TraceRouteBoardState {
    val newest =
        responses
            .filter { log -> log.fromRadio.packet?.let { it.to != NodeAddress.NODENUM_BROADCAST } == true }
            .sortedByDescending { it.received_date }
            .firstOrNull { it.fromRadio.packet?.fullRouteDiscovery != null }
    val packet = newest?.fromRadio?.packet
    val route = packet?.fullRouteDiscovery ?: return TraceRouteBoardState.NoRoutes
    val requestId = packet.decoded?.request_id ?: 0
    val request = requests.firstOrNull { requestId != 0 && it.fromRadio.packet?.id == requestId }
    return TraceRouteBoardState.Showing(
        receivedMillis = newest.received_date,
        isObserved = request == null,
        roundTripMillis = request?.let { (newest.received_date - it.received_date).coerceAtLeast(0) },
        forward = stops(route.route, route.snr_towards, nodes),
        back = route.route_back.takeIf { it.isNotEmpty() }?.let { stops(it, route.snr_back, nodes) },
    )
}

private fun relayCount(stops: List<TraceRouteStop>): Int = (stops.size - ENDPOINTS).coerceAtLeast(0)

/** Each stop after the first has one SNR; a list of any other length cannot be matched to stops, so none is shown. */
private fun stops(route: List<Int>, snr: List<Int>, nodes: Map<Int, Node>): List<TraceRouteStop> {
    val matched = snr.size == route.size - 1
    return route.mapIndexed { index, num ->
        val node = nodes[num]
        TraceRouteStop(
            nodeNum = num,
            name =
            if (num == NodeAddress.NODENUM_BROADCAST) {
                null
            } else {
                node?.effectiveLongName.orEmpty().ifEmpty { NodeAddress.numToDefaultId(num) }
            },
            snr =
            if (matched && index > 0) snr[index - 1].takeIf { it != SNR_UNKNOWN }?.let { it / SNR_SCALE } else null,
            viaMqtt = node?.viaMqtt == true,
        )
    }
}

private const val ENDPOINTS = 2

/** Firmware sends SNR in quarter dB, with the lowest int8 for a hop that did not report one. */
private const val SNR_SCALE = 4f
private const val SNR_UNKNOWN = -128
