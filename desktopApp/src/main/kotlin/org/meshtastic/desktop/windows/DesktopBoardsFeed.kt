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
package org.meshtastic.desktop.windows

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import org.meshtastic.core.common.util.LocaleUnitsProvider
import org.meshtastic.core.common.util.nowMillis
import org.meshtastic.core.di.CoroutineDispatchers
import org.meshtastic.core.model.Node
import org.meshtastic.core.model.widget.NodeTrackerInputs
import org.meshtastic.core.model.widget.NodeTrackerWidgetState
import org.meshtastic.core.model.widget.TelemetryWidgetInputs
import org.meshtastic.core.model.widget.TelemetryWidgetState
import org.meshtastic.core.model.widget.nodeTrackerState
import org.meshtastic.core.model.widget.telemetryWidgetState
import org.meshtastic.core.repository.ConnectionStateProvider
import org.meshtastic.core.repository.MeshLogRepository
import org.meshtastic.core.repository.NodeRepository
import org.meshtastic.core.ui.board.TraceRouteBoardState
import org.meshtastic.core.ui.board.traceRouteBoardState
import org.meshtastic.proto.PortNum
import org.meshtastic.sdk.ConnectionState
import kotlin.time.Duration.Companion.days

/** What every pinned board shows at once. */
internal data class DesktopBoards(
    val telemetry: TelemetryWidgetState,
    val tracker: NodeTrackerWidgetState,
    val traceRoute: TraceRouteBoardState,
    val isConnected: Boolean,
)

/**
 * Feeds the pinned boards: telemetry of our own node, the tracker on the most recently heard other node, and the newest
 * stored trace route, from the same state functions the widgets and XR boards use.
 */
@SingleIn(AppScope::class)
@Inject
class DesktopBoardsFeed(
    private val nodeRepository: NodeRepository,
    private val meshLogRepository: MeshLogRepository,
    private val connectionStateProvider: ConnectionStateProvider,
    private val localeUnitsProvider: LocaleUnitsProvider,
    private val dispatchers: CoroutineDispatchers,
) {
    @OptIn(ExperimentalCoroutinesApi::class)
    internal fun boards(): Flow<DesktopBoards> {
        val ourNum = nodeRepository.ourNodeInfo.map { it?.num }.distinctUntilChanged()
        val history = ourNum.flatMapLatest { num ->
            num?.let { meshLogRepository.getTelemetryFrom(it).onStart { emit(emptyList()) } } ?: flowOf(emptyList())
        }
        val routes =
            combine(
                meshLogRepository.getResponseLogs(PortNum.TRACEROUTE_APP, ROUTE_SCAN_LIMIT).onStart {
                    emit(emptyList())
                },
                meshLogRepository
                    .getLogsOnPort(PortNum.TRACEROUTE_APP, nowMillis - REQUEST_WINDOW.inWholeMilliseconds)
                    .onStart { emit(emptyList()) },
            ) { responses, requests ->
                responses to requests
            }
        val units =
            combine(localeUnitsProvider.measurementSystem, localeUnitsProvider.temperatureUnit) { m, t -> m to t }
        val mesh =
            combine(nodeRepository.nodeDBbyNum, nodeRepository.ourNodeInfo, connectionStateProvider.connectionState) {
                    nodes,
                    ourNode,
                    connection,
                ->
                Triple(nodes, ourNode, connection)
            }
        return combine(mesh, units, history, routes) {
                (nodes, ourNode, connection),
                (system, temperature),
                telemetry,
                (responses, requests),
            ->
            DesktopBoards(
                telemetry =
                telemetryWidgetState(
                    nodeNum = ourNode?.num,
                    hidden = emptySet(),
                    seen = emptySet(),
                    inputs = TelemetryWidgetInputs(nodes, ourNode?.num, system, temperature),
                    history = telemetry,
                ),
                tracker =
                nodeTrackerState(
                    lastHeardOther(nodes.values, ourNode?.num),
                    NodeTrackerInputs(nodes, ourNode, connection, system),
                ),
                traceRoute = traceRouteBoardState(responses, requests, nodes),
                isConnected = connection is ConnectionState.Connected,
            )
        }
            .flowOn(dispatchers.default)
    }

    private companion object {
        const val ROUTE_SCAN_LIMIT = 50

        /** How far back a request is matched to its response for the round trip, as on the XR boards. */
        val REQUEST_WINDOW = 7.days
    }
}

/** The node the tracker board follows: the most recently heard one that is not ours. */
internal fun lastHeardOther(nodes: Collection<Node>, ourNum: Int?): Int? =
    nodes.filter { it.num != ourNum && it.lastHeard > 0 }.maxByOrNull { it.lastHeard }?.num
