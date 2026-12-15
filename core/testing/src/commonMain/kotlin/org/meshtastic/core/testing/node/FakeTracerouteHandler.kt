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
package org.meshtastic.core.testing.node

import kotlinx.coroutines.Job
import org.meshtastic.core.repository.RadioSessionContext
import org.meshtastic.core.repository.TracerouteHandler
import org.meshtastic.proto.MeshPacket

/** Recording [TracerouteHandler]. */
class FakeTracerouteHandler : TracerouteHandler {
    /** One [handleTraceroute] call. */
    data class Handled(
        val packet: MeshPacket,
        val logUuid: String?,
        val logInsertJob: Job?,
        val session: RadioSessionContext,
    )

    val startTimes = mutableListOf<Pair<Int, Int>>()
    val handled = mutableListOf<Handled>()

    override fun recordStartTime(requestId: Int, destination: Int) {
        startTimes += requestId to destination
    }

    override fun handleTraceroute(
        packet: MeshPacket,
        logUuid: String?,
        logInsertJob: Job?,
        session: RadioSessionContext,
    ) {
        handled += Handled(packet, logUuid, logInsertJob, session)
    }
}
