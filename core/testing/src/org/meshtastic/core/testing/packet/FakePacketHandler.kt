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

import kotlinx.coroutines.flow.update
import org.meshtastic.core.common.util.nowMillis
import org.meshtastic.core.model.DataPacket
import org.meshtastic.core.model.DatabaseSource
import org.meshtastic.core.model.MessageStatus
import org.meshtastic.core.repository.PacketHandler
import org.meshtastic.core.repository.QueuedClaim
import org.meshtastic.core.repository.RadioRequestRejectedException
import org.meshtastic.core.testing.support.BaseFake

/** Recording [PacketHandler] for tests that send data packets without a radio session. */
class FakePacketHandler :
    BaseFake(),
    PacketHandler {

    private val mutableSentPackets = mutableListOf<DataPacket>()

    /** Snapshots of every data packet [sendData] or [sendQueuedData] accepted, in order. */
    val sentPackets: List<DataPacket>
        get() = mutableSentPackets.map { it.snapshot() }

    /** Every queued claim accepted by [sendQueuedData], in order, recorded before [onSendData] runs. */
    val sentQueuedClaims = mutableListOf<QueuedClaim.Claimed>()

    private val sentSourceLog = mutableStateFlow<List<DatabaseSource?>>(emptyList())

    /** The admitted database token each accepted send carried, aligned with [sentPackets]. */
    val sentAdmittedSources: List<DatabaseSource?>
        get() = sentSourceLog.value

    /** Thrown by [sendData] after it marks the packet [MessageStatus.ERROR], when set. */
    var sendDataFailure: RadioRequestRejectedException? = null

    private var nextPacketId = 1

    init {
        registerResetAction {
            mutableSentPackets.clear()
            sentQueuedClaims.clear()
            nextPacketId = 1
            sendDataFailure = null
            onSendData = {}
        }
    }

    override fun generatePacketId(): Int = nextPacketId++

    override suspend fun sendData(p: DataPacket, admittedSource: DatabaseSource?) {
        require(p.dataType != 0) { "Port numbers must be non-zero!" }
        if (p.id == 0) p.id = generatePacketId()
        accept(p, admittedSource, claim = null)
    }

    override suspend fun sendQueuedData(claim: QueuedClaim.Claimed) {
        require(claim.packet.dataType != 0) { "Port numbers must be non-zero!" }
        accept(claim.packet, claim.source, claim)
    }

    private fun accept(p: DataPacket, admittedSource: DatabaseSource?, claim: QueuedClaim.Claimed?) {
        sendDataFailure?.let { failure ->
            p.status = MessageStatus.ERROR
            throw failure
        }
        p.status = MessageStatus.QUEUED
        p.time = nowMillis
        mutableSentPackets += p.snapshot()
        sentSourceLog.update { it + admittedSource }
        claim?.let { sentQueuedClaims += it }
        onSendData(p)
    }

    /** Runs at the end of every accepted send, after the packet is stamped and recorded. */
    var onSendData: (DataPacket) -> Unit = {}

    private fun DataPacket.snapshot(): DataPacket = copy().also { it.errorMessage = errorMessage }

    override fun rearmSendAckTimeouts() = Unit
}
