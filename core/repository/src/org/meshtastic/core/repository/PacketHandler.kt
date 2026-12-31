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
package org.meshtastic.core.repository

import org.meshtastic.core.model.DataPacket
import org.meshtastic.core.model.DatabaseSource

/**
 * Sends packets through the session's SDK paced queue and projects each send's delivery status onto its durable Room
 * row.
 */
interface PacketHandler {
    /**
     * A fresh non-zero packet ID from the active session's SDK client, which numbers its own sends and RPCs from the
     * same counter, so a durable row and its wire packet share one identity.
     */
    fun generatePacketId(): Int

    /**
     * Sends a data packet under its persisted ID, assigning one when it has none. If the radio session refuses
     * admission, the packet is marked [org.meshtastic.core.model.MessageStatus.ERROR] and
     * [RadioRequestRejectedException] is thrown so the persistence owner can requeue or fail its durable record instead
     * of treating a normal return as successful admission.
     *
     * A non-null [admittedSource] binds a non-queued send, such as a reaction, to one database generation: the token is
     * compared against the database current at the radio submit, and a mismatch refuses the send the same way without
     * transmitting. A persisted data packet bound to [admittedSource] without its queued claim is refused rather than
     * admitted unverified; queued sends submit through [sendQueuedData] with their original claim.
     */
    suspend fun sendData(p: DataPacket, admittedSource: DatabaseSource? = null)

    /**
     * Sends the packet owned by [claim], a queued-row claim from the packet store. The claim's immutable row identity,
     * storage owner, attempt packet ID, and nonzero attempt token are rechecked against the active queued-send claim at
     * the radio submission boundary, so a settled or superseded attempt refuses with [RadioRequestRejectedException]
     * without transmitting, arming a timeout for, or settling a replacement claim. The original claim identity also
     * drives timeout arming and status projection for the admitted packet.
     */
    suspend fun sendQueuedData(claim: QueuedClaim.Claimed)

    /**
     * Re-arms the send-ACK timeout for every persisted packet still awaiting its routing ACK/NAK, so sends orphaned by
     * a disconnect or app restart become retryable instead of showing as sending forever. Call once per connection,
     * after the radio config is loaded.
     */
    fun rearmSendAckTimeouts()
}
