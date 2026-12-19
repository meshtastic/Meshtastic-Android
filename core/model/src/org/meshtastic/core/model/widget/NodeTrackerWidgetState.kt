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
package org.meshtastic.core.model.widget

import org.meshtastic.core.common.util.MeasurementSystem
import org.meshtastic.core.model.Node
import org.meshtastic.core.model.NodeAddress
import org.meshtastic.core.model.effectiveLongName
import org.meshtastic.core.model.util.onlineTimeThreshold
import org.meshtastic.sdk.ConnectionState

/** What one Node Tracker instance renders. */
sealed interface NodeTrackerWidgetState {
    /** No node chosen yet, or the chosen one is missing from a populated node DB. Tapping reopens the picker. */
    data object NodeNotFound : NodeTrackerWidgetState

    data class Tracking(
        val nodeNum: Int,
        val shortName: String,
        val longName: String,
        val colors: Pair<Int, Int>,
        val batteryLevel: Int?,
        val snr: Float?,
        val rssi: Int?,
        val hopsAway: Int?,
        val lastHeard: Int,
        val distance: TrackedDistance?,
        val isStale: Boolean,
    ) : NodeTrackerWidgetState
}

/** Formatted only at render, so the state stays free of the platform's unit formatter. */
data class TrackedDistance(val meters: Int, val units: MeasurementSystem)

/** Everything a tracker needs besides its own node number, shared by every instance. */
data class NodeTrackerInputs(
    val nodes: Map<Int, Node> = emptyMap(),
    val ourNode: Node? = null,
    val connectionState: ConnectionState = ConnectionState.Disconnected,
    val units: MeasurementSystem = MeasurementSystem.METRIC,
)

/** What the tracker of [nodeNum] renders, falling back to [lastKnown] while no node DB is open. */
fun nodeTrackerState(
    nodeNum: Int?,
    inputs: NodeTrackerInputs,
    onlineThreshold: Int = onlineTimeThreshold(),
    lastKnown: NodeTrackerWidgetState.Tracking? = null,
): NodeTrackerWidgetState {
    val node = nodeNum?.let { inputs.nodes[it] }
    return when {
        node != null -> trackingOf(node, inputs, onlineThreshold)

        // An empty node DB means no radio's DB is open (disconnected, or no device selected), not that the node left.
        nodeNum != null && inputs.nodes.isEmpty() ->
            lastKnown?.takeIf { it.nodeNum == nodeNum }?.asLastKnown() ?: NodeTrackerWidgetState.NodeNotFound

        else -> NodeTrackerWidgetState.NodeNotFound
    }
}

/** How [this] reading renders once no node DB backs it: dimmed, and without a distance from a radio now gone. */
fun NodeTrackerWidgetState.Tracking.asLastKnown() = copy(distance = null, isStale = true)

private fun trackingOf(node: Node, inputs: NodeTrackerInputs, onlineThreshold: Int): NodeTrackerWidgetState.Tracking {
    val direct = node.hopsAway == 0 && !node.viaMqtt
    // A disconnected radio's last position would read as live, so distance is shown only while connected.
    val distance =
        inputs.ourNode
            ?.takeIf { inputs.connectionState is ConnectionState.Connected && it.num != node.num }
            ?.let { node.distance(it) }
            ?.takeIf { it > 0 }
            ?.let { TrackedDistance(it, inputs.units) }
    return NodeTrackerWidgetState.Tracking(
        nodeNum = node.num,
        shortName = node.user.short_name.ifEmpty { "???" },
        longName = node.effectiveLongName.ifEmpty { NodeAddress.numToDefaultId(node.num) },
        colors = node.colors,
        batteryLevel = node.batteryLevel,
        snr = if (direct) node.snrOrNull else null,
        rssi = if (direct) node.rssiOrNull else null,
        hopsAway = node.hopsAway.takeIf { it >= 0 },
        lastHeard = node.lastHeard,
        distance = distance,
        isStale = node.lastHeard <= onlineThreshold,
    )
}
