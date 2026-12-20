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
import kotlinx.coroutines.flow.MutableStateFlow
import org.meshtastic.core.model.MeshLog
import org.meshtastic.core.model.Node
import org.meshtastic.core.model.widget.NodeTrackerWidgetState
import org.meshtastic.core.model.widget.TelemetryWidgetState

/**
 * What the cinema's wall boards show: the tracked node, the telemetry node, the stored traceroute responses and the
 * requests this app sent, and the node DB that names the route's stops.
 */
class CinemaBoardsSnapshot(
    val tracker: NodeTrackerWidgetState,
    val telemetry: TelemetryWidgetState,
    val traceRouteResponses: List<MeshLog>,
    val traceRouteRequests: List<MeshLog>,
    val nodes: Map<Int, Node>,
    val isConnected: Boolean,
)

/** Where the cinema's wall boards read live mesh data; the app hands one to [CinemaBoardsSource]. */
fun interface CinemaBoardsFeed {
    /** The boards' data as it changes, following [focusNodeNum] when the user picked a node. */
    fun boards(focusNodeNum: Int?): Flow<CinemaBoardsSnapshot>
}

/** The feed the wall boards read, set by the app; with none the cinema shows no boards. */
object CinemaBoardsSource {
    val feed = MutableStateFlow<CinemaBoardsFeed?>(null)
}

/** The node the Node Tracker board follows and the one the Telemetry board follows, null for none. */
data class CinemaBoardNodes(val tracked: Int?, val telemetry: Int?)

/**
 * Both boards follow the node the user picked. Without one, telemetry shows the connected radio's own readings and the
 * tracker the most recently heard other node, since tracking our own radio has no distance or signal to show.
 */
fun cinemaBoardNodes(focusNodeNum: Int?, ourNodeNum: Int?, nodes: Collection<Node>): CinemaBoardNodes {
    val focused = focusNodeNum?.takeIf { focus -> nodes.any { it.num == focus } }
    val tracked =
        focused?.takeIf { it != ourNodeNum }
            ?: nodes
                .filter { it.num != ourNodeNum && it.lastHeard > 0 && !it.isIgnored }
                .maxByOrNull { it.lastHeard }
                ?.num
    return CinemaBoardNodes(tracked = tracked, telemetry = focused ?: ourNodeNum)
}
