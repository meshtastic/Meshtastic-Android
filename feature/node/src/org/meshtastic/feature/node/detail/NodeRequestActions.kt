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

/** Interface for high-level node request actions (e.g., requesting user info, position, telemetry). */
interface NodeRequestActions {
    val lastTracerouteTime: StateFlow<Long?>
    val lastRequestNeighborTimes: StateFlow<Map<Int, Long>>

    /** Routing error of each traceroute request the radio or mesh refused, by request id, for this app run. */
    val tracerouteNaks: StateFlow<Map<Int, Int>>
        get() = NO_NAKS

    suspend fun requestUserInfo(destNum: Int, longName: String, channelIndex: Int? = null)

    suspend fun requestNeighborInfo(destNum: Int, longName: String)

    suspend fun requestPosition(
        destNum: Int,
        longName: String,
        position: Position = Position(0.0, 0.0, 0),
        channelIndex: Int? = null,
    )

    suspend fun requestTelemetry(destNum: Int, longName: String, type: TelemetryType)

    suspend fun requestTraceroute(destNum: Int, longName: String, channelIndex: Int? = null)

    /** Re-fetches [destNum]'s device metadata, which also refreshes its admin session passkey. */
    suspend fun refreshMetadata(destNum: Int, longName: String)
}

private val NO_NAKS: StateFlow<Map<Int, Int>> = MutableStateFlow(emptyMap())
