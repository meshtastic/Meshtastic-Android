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
package org.meshtastic.feature.node.detail

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.meshtastic.core.model.Position
import org.meshtastic.core.model.TelemetryType

/** Records each request by destination; the state flows are set directly. */
class FakeNodeRequestActions : NodeRequestActions {
    data class Request(val destNum: Int, val longName: String, val channelIndex: Int? = null)

    data class PositionRequest(
        val destNum: Int,
        val longName: String,
        val position: Position,
        val channelIndex: Int? = null,
    )

    data class TelemetryRequest(val destNum: Int, val longName: String, val type: TelemetryType)

    override val lastTracerouteTime = MutableStateFlow<Long?>(null)
    override val lastRequestNeighborTimes = MutableStateFlow<Map<Int, Long>>(emptyMap())
    override val tracerouteNaks: StateFlow<Map<Int, Int>>
        field: MutableStateFlow<Map<Int, Int>> = MutableStateFlow(emptyMap())

    val userInfoRequests = mutableListOf<Request>()
    val neighborInfoRequests = mutableListOf<Request>()
    val positionRequests = mutableListOf<PositionRequest>()
    val telemetryRequests = mutableListOf<TelemetryRequest>()
    val tracerouteRequests = mutableListOf<Request>()
    val metadataRefreshes = mutableListOf<Request>()

    override suspend fun requestUserInfo(destNum: Int, longName: String, channelIndex: Int?) {
        userInfoRequests += Request(destNum, longName, channelIndex)
    }

    override suspend fun requestNeighborInfo(destNum: Int, longName: String) {
        neighborInfoRequests += Request(destNum, longName)
    }

    override suspend fun requestPosition(destNum: Int, longName: String, position: Position, channelIndex: Int?) {
        positionRequests += PositionRequest(destNum, longName, position, channelIndex)
    }

    override suspend fun requestTelemetry(destNum: Int, longName: String, type: TelemetryType) {
        telemetryRequests += TelemetryRequest(destNum, longName, type)
    }

    override suspend fun requestTraceroute(destNum: Int, longName: String, channelIndex: Int?) {
        tracerouteRequests += Request(destNum, longName, channelIndex)
    }

    override suspend fun refreshMetadata(destNum: Int, longName: String) {
        metadataRefreshes += Request(destNum, longName)
    }
}
