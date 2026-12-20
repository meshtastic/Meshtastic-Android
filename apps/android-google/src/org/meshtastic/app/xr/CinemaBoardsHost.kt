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
package org.meshtastic.app.xr

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import org.meshtastic.core.common.util.LocaleUnitsProvider
import org.meshtastic.core.common.util.MeasurementSystem
import org.meshtastic.core.common.util.TemperatureUnit
import org.meshtastic.core.common.util.nowMillis
import org.meshtastic.core.di.CoroutineDispatchers
import org.meshtastic.core.model.MeshLog
import org.meshtastic.core.model.Node
import org.meshtastic.core.model.widget.NodeTrackerInputs
import org.meshtastic.core.model.widget.TelemetryWidgetInputs
import org.meshtastic.core.model.widget.nodeTrackerState
import org.meshtastic.core.model.widget.telemetryWidgetState
import org.meshtastic.core.repository.ConnectionStateProvider
import org.meshtastic.core.repository.MeshLogRepository
import org.meshtastic.core.repository.NodeRepository
import org.meshtastic.feature.xr.CinemaBoardsFeed
import org.meshtastic.feature.xr.CinemaBoardsSnapshot
import org.meshtastic.feature.xr.CinemaBoardsSource
import org.meshtastic.feature.xr.cinemaBoardNodes
import org.meshtastic.proto.PortNum
import org.meshtastic.proto.Telemetry
import org.meshtastic.sdk.ConnectionState
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.seconds

/** Feeds the cinema's wall boards: the widgets' tracker and telemetry states, and the stored trace routes. */
@SingleIn(AppScope::class)
@Inject
class CinemaBoardsHost(
    private val nodeRepository: NodeRepository,
    private val meshLogRepository: MeshLogRepository,
    private val connectionStateProvider: ConnectionStateProvider,
    private val localeUnitsProvider: LocaleUnitsProvider,
    private val dispatchers: CoroutineDispatchers,
) : CinemaBoardsFeed {
    /** Hands this to the cinema. */
    fun start() {
        CinemaBoardsSource.feed.value = this
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun boards(focusNodeNum: Int?): Flow<CinemaBoardsSnapshot> {
        val inputs = boardInputs()
        val history =
            inputs
                .map { cinemaBoardNodes(focusNodeNum, it.ourNode?.num, it.nodes.values).telemetry }
                .distinctUntilChanged()
                .flatMapLatest { num ->
                    num?.let { n -> telemetryOf(n).map { n to it } } ?: flowOf(null to emptyList())
                }
        return combine(inputs, history, traceRoutes(), ticks()) { input, tagged, (responses, requests), _ ->
            val chosen = cinemaBoardNodes(focusNodeNum, input.ourNode?.num, input.nodes.values)
            // Until the new node's history arrives, the last node's readings are not shown as its.
            val telemetry = tagged.second.takeIf { tagged.first == chosen.telemetry }.orEmpty()
            CinemaBoardsSnapshot(
                tracker =
                nodeTrackerState(
                    chosen.tracked,
                    NodeTrackerInputs(input.nodes, input.ourNode, input.connection, input.units),
                ),
                telemetry =
                telemetryWidgetState(
                    nodeNum = chosen.telemetry,
                    hidden = emptySet(),
                    seen = emptySet(),
                    inputs =
                    TelemetryWidgetInputs(input.nodes, input.ourNode?.num, input.units, input.temperature),
                    history = telemetry,
                ),
                traceRouteResponses = responses,
                traceRouteRequests = requests,
                nodes = input.nodes,
                isConnected = input.connection is ConnectionState.Connected,
            )
        }
            .flowOn(dispatchers.default)
    }

    private fun boardInputs(): Flow<BoardInputs> = combine(
        nodeRepository.nodeDBbyNum,
        nodeRepository.ourNodeInfo,
        connectionStateProvider.connectionState,
        localeUnitsProvider.measurementSystem,
        localeUnitsProvider.temperatureUnit,
        ::BoardInputs,
    )

    // The boards' staleness and AQI lapse are read from the clock, so they recompute as readings age.
    private fun ticks(): Flow<Unit> = flow {
        while (true) {
            emit(Unit)
            delay(BOARD_TICK)
        }
    }

    private fun telemetryOf(nodeNum: Int): Flow<List<Telemetry>> =
        meshLogRepository.getTelemetryFrom(nodeNum).onStart { emit(emptyList()) }

    private fun traceRoutes(): Flow<Pair<List<MeshLog>, List<MeshLog>>> = combine(
        meshLogRepository.getResponseLogs(PortNum.TRACEROUTE_APP, ROUTE_SCAN_LIMIT).onStart { emit(emptyList()) },
        meshLogRepository
            .getLogsOnPort(PortNum.TRACEROUTE_APP, nowMillis - REQUEST_WINDOW.inWholeMilliseconds)
            .onStart { emit(emptyList()) },
    ) { responses, requests ->
        responses to
            requests.filter {
                it.fromNum == MeshLog.NODE_NUM_LOCAL && it.fromRadio.packet?.decoded?.want_response == true
            }
    }

    private data class BoardInputs(
        val nodes: Map<Int, Node>,
        val ourNode: Node?,
        val connection: ConnectionState,
        val units: MeasurementSystem,
        val temperature: TemperatureUnit,
    )

    private companion object {
        const val ROUTE_SCAN_LIMIT = 50

        /** How far back a request is matched to its response for the round trip; older responses read as observed. */
        val REQUEST_WINDOW = 7.days
        val BOARD_TICK = 30.seconds
    }
}
