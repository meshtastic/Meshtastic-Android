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
package org.meshtastic.core.data.manager

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import org.meshtastic.core.common.util.MetricFormatter
import org.meshtastic.core.repository.NeighborInfoHandler
import org.meshtastic.core.repository.NodeRepository
import org.meshtastic.core.repository.ServiceStateWriter
import org.meshtastic.proto.MeshPacket
import org.meshtastic.proto.NeighborInfo

@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class NeighborInfoHandlerImpl(
    private val serviceStateWriter: ServiceStateWriter,
    private val nodeRepository: NodeRepository,
) : NeighborInfoHandler {

    private val requestTimer = RequestTimer()

    override fun recordStartTime(requestId: Int) = requestTimer.start(requestId)

    private fun neighborLongName(nodeNum: Int, broadcastName: String): String =
        nodeRepository.nodeDBbyNum.value[nodeNum]?.displayName?.takeIf { it.isNotBlank() } ?: broadcastName

    override fun handleNeighborInfo(packet: MeshPacket) {
        val payload = packet.decoded?.payload ?: return
        val ni = NeighborInfo.ADAPTER.decode(payload)

        val from = packet.from

        // Format for UI response
        val requestId = packet.decoded?.request_id ?: 0

        val neighbors =
            ni.neighbors.joinToString("\n") { n ->
                val user = nodeRepository.getUser(n.node_id)
                val name = "${neighborLongName(n.node_id, user.long_name)} (${user.short_name})"
                "• $name (SNR: ${MetricFormatter.snr(n.snr)})"
            }

        val fromUser = nodeRepository.getUser(from)
        val formatted = "Neighbors of ${neighborLongName(from, fromUser.long_name)}:\n$neighbors"

        val responseText = requestTimer.appendDuration(requestId, formatted, "Neighbor info")

        serviceStateWriter.setNeighborInfoResponse(responseText)
    }
}
