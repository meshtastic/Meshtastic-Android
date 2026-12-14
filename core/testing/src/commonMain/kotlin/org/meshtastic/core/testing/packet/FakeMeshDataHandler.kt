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
package org.meshtastic.core.testing.packet

import kotlinx.coroutines.Job
import org.meshtastic.core.model.DataPacket
import org.meshtastic.core.repository.MeshDataHandler
import org.meshtastic.core.repository.RadioSessionContext
import org.meshtastic.proto.MeshPacket
import org.meshtastic.sdk.MeshEvent

class FakeMeshDataHandler : MeshDataHandler {
    /** One [handleReceivedData] call. */
    data class ReceivedData(
        val packet: MeshPacket,
        val myNodeNum: Int,
        val session: RadioSessionContext,
        val logUuid: String?,
        val logInsertJob: Job?,
    )

    /** One [rememberDataPacket] call. */
    data class RememberedPacket(
        val dataPacket: DataPacket,
        val myNodeNum: Int,
        val updateNotification: Boolean,
        val session: RadioSessionContext?,
    )

    val receivedData = mutableListOf<ReceivedData>()
    val routingReports = mutableListOf<Pair<MeshEvent.RoutingReport, RadioSessionContext>>()
    val rememberedPackets = mutableListOf<RememberedPacket>()

    /** Runs inside every [handleReceivedData], so a test can route the packet onward. */
    var onReceivedData: (ReceivedData) -> Unit = {}

    override fun handleReceivedData(
        packet: MeshPacket,
        myNodeNum: Int,
        session: RadioSessionContext,
        logUuid: String?,
        logInsertJob: Job?,
    ) {
        val call = ReceivedData(packet, myNodeNum, session, logUuid, logInsertJob)
        receivedData += call
        onReceivedData(call)
    }

    override fun handleRoutingReport(report: MeshEvent.RoutingReport, session: RadioSessionContext) {
        routingReports += report to session
    }

    override fun rememberDataPacket(
        dataPacket: DataPacket,
        myNodeNum: Int,
        updateNotification: Boolean,
        session: RadioSessionContext?,
    ) {
        rememberedPackets += RememberedPacket(dataPacket, myNodeNum, updateNotification, session)
    }
}
