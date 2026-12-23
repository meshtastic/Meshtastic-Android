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

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import org.meshtastic.core.common.util.LocaleUnitsProvider
import org.meshtastic.core.common.util.MeasurementSystem
import org.meshtastic.core.common.util.TemperatureUnit
import org.meshtastic.core.common.util.nowMillis
import org.meshtastic.core.model.MeshLog
import org.meshtastic.core.model.Node
import org.meshtastic.core.model.widget.NodeTrackerInputs
import org.meshtastic.core.model.widget.NodeTrackerWidgetState
import org.meshtastic.core.model.widget.TelemetryLog
import org.meshtastic.core.model.widget.TelemetryWidgetInputs
import org.meshtastic.core.model.widget.TelemetryWidgetState
import org.meshtastic.core.model.widget.nodeTrackerState
import org.meshtastic.core.model.widget.telemetryWidgetState
import org.meshtastic.core.repository.ConnectionStateProvider
import org.meshtastic.core.repository.MeshLogRepository
import org.meshtastic.core.repository.NodeRepository
import org.meshtastic.proto.PortNum
import org.meshtastic.sdk.ConnectionState
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.seconds

private const val ROUTE_SCAN_LIMIT = 50

/** How far back a request is matched to its response for the round trip; older responses read as observed. */
private val REQUEST_WINDOW = 7.days
private val BOARD_TICK = 30.seconds

/** The repositories the boards read. */
class BoardsSources(
    val nodeRepository: NodeRepository,
    val meshLogRepository: MeshLogRepository,
    val connectionStateProvider: ConnectionStateProvider,
    val localeUnitsProvider: LocaleUnitsProvider,
)

/** What every board shows at once. */
data class BoardsSnapshot(
    val telemetry: TelemetryWidgetState,
    val tracker: NodeTrackerWidgetState,
    val traceRoute: TraceRouteBoardState,
    val isConnected: Boolean,
)

/**
 * The boards for [boardNodes] of [focusNodeNum] and the newest trace route, recomputed on every [ticks] emission so
 * staleness and AQI lapse age while the mesh is quiet.
 */
@OptIn(ExperimentalCoroutinesApi::class)
fun boardsFeed(
    sources: BoardsSources,
    ticks: Flow<Unit> = boardTicks(),
    focusNodeNum: Int? = null,
): Flow<BoardsSnapshot> {
    val inputs = boardInputs(sources)
    val log =
        inputs
            .map { boardNodes(focusNodeNum, it.ourNode?.num, it.nodes.values).telemetry }
            .distinctUntilChanged()
            .flatMapLatest { num ->
                num?.let { n ->
                    sources.meshLogRepository
                        .getTelemetryFrom(n)
                        .onStart { emit(emptyList()) }
                        .map { n to TelemetryLog.of(it) }
                } ?: flowOf<Pair<Int?, TelemetryLog>>(null to TelemetryLog())
            }
    return combine(inputs, log, traceRoutes(sources.meshLogRepository), ticks) {
            input,
            telemetry,
            (responses, requests),
            _,
        ->
        val chosen = boardNodes(focusNodeNum, input.ourNode?.num, input.nodes.values)
        BoardsSnapshot(
            telemetry =
            telemetryWidgetState(
                nodeNum = chosen.telemetry,
                hidden = emptySet(),
                seen = emptySet(),
                inputs = TelemetryWidgetInputs(input.nodes, input.ourNode?.num, input.units, input.temperature),
                log = telemetryFor(chosen.telemetry, telemetry),
            ),
            tracker =
            nodeTrackerState(
                chosen.tracked,
                NodeTrackerInputs(input.nodes, input.ourNode, input.connection, input.units),
            ),
            traceRoute = traceRouteBoardState(responses, requests, input.nodes),
            isConnected = input.connection is ConnectionState.Connected,
        )
    }
}

/** The [log] only when it was loaded for [nodeNum], so a radio switch never shows one node's readings. */
internal fun telemetryFor(nodeNum: Int?, log: Pair<Int?, TelemetryLog>): TelemetryLog =
    log.second.takeIf { log.first == nodeNum } ?: TelemetryLog()

/** One emission now and one every 30 seconds after. */
fun boardTicks(): Flow<Unit> = flow {
    while (true) {
        emit(Unit)
        delay(BOARD_TICK)
    }
}

/** The node the tracker board follows: the most recently heard one that is neither ours nor ignored. */
fun lastHeardOther(nodes: Collection<Node>, ourNum: Int?): Int? =
    nodes.filter { it.num != ourNum && it.lastHeard > 0 && !it.isIgnored }.maxByOrNull { it.lastHeard }?.num

/** The node the Node Tracker board follows and the one the Telemetry board follows, null for none. */
data class BoardNodes(val tracked: Int?, val telemetry: Int?)

/**
 * Both boards follow the node the user picked. Without one, telemetry shows the connected radio's own readings and the
 * tracker the most recently heard other node, since tracking our own radio has no distance or signal to show.
 */
fun boardNodes(focusNodeNum: Int?, ourNodeNum: Int?, nodes: Collection<Node>): BoardNodes {
    val focused = focusNodeNum?.takeIf { focus -> nodes.any { it.num == focus } }
    val tracked = focused?.takeIf { it != ourNodeNum } ?: lastHeardOther(nodes, ourNodeNum)
    return BoardNodes(tracked = tracked, telemetry = focused ?: ourNodeNum)
}

/** The trace route requests this app sent and awaits a reply to. */
fun localTraceRouteRequests(logs: List<MeshLog>): List<MeshLog> = logs.filter {
    it.fromNum == MeshLog.NODE_NUM_LOCAL && it.fromRadio.packet?.decoded?.want_response == true
}

private fun boardInputs(sources: BoardsSources): Flow<BoardInputs> = combine(
    sources.nodeRepository.nodeDBbyNum,
    sources.nodeRepository.ourNodeInfo,
    sources.connectionStateProvider.connectionState,
    sources.localeUnitsProvider.measurementSystem,
    sources.localeUnitsProvider.temperatureUnit,
    ::BoardInputs,
)

private fun traceRoutes(repository: MeshLogRepository): Flow<Pair<List<MeshLog>, List<MeshLog>>> = combine(
    repository.getResponseLogs(PortNum.TRACEROUTE_APP, ROUTE_SCAN_LIMIT).onStart { emit(emptyList()) },
    repository.getLogsOnPort(PortNum.TRACEROUTE_APP, nowMillis - REQUEST_WINDOW.inWholeMilliseconds).onStart {
        emit(emptyList())
    },
) { responses, requests ->
    responses to localTraceRouteRequests(requests)
}

private data class BoardInputs(
    val nodes: Map<Int, Node>,
    val ourNode: Node?,
    val connection: ConnectionState,
    val units: MeasurementSystem,
    val temperature: TemperatureUnit,
)
