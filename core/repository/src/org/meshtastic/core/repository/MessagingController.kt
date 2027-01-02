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
import org.meshtastic.core.model.Node
import org.meshtastic.proto.RemoteShell
import org.meshtastic.proto.SharedContact

/**
 * Messaging operations — sending data packets, reactions, and shared contacts.
 *
 * Data packets go through the SDK's paced send; remote shell frames go straight to the session client.
 *
 * @see RadioController
 */
interface MessagingController {

    /**
     * Sends an unbound data packet to the mesh. The send is not tied to a queued row, so local history is recorded for
     * it; queued rows submit through [sendQueuedMessage] with their claim.
     */
    suspend fun sendMessage(packet: DataPacket)

    /**
     * Sends the packet owned by [claim], a queued-row claim from the packet store. The packet handler validates the
     * original claim at the radio submission boundary, so a settled or superseded attempt refuses without transmitting
     * or settling its replacement. No local history is inserted because the claimed row already exists.
     */
    suspend fun sendQueuedMessage(claim: QueuedClaim.Claimed)

    /**
     * Sends an emoji reaction to a message. [source] is the token of the database that supplied the reacted row: a null
     * or superseded token sends and persists nothing, and no admission is held across the radio send. Awaits local DB
     * persistence.
     */
    suspend fun sendReaction(emoji: String, replyId: Int, contactKey: String, source: DatabaseSource?)

    /** Imports a shared contact into the firmware's NodeDB. */
    suspend fun importContact(contact: SharedContact)

    /**
     * Sends our shared contact information (identity and public key) to the firmware's NodeDB.
     *
     * @param nodeNum The destination node number.
     * @return `true` if the radio accepted the contact, `false` on timeout or failure.
     */
    suspend fun sendSharedContact(nodeNum: Int): Boolean

    /**
     * Sends our shared contact for [node] through [session]'s SDK admin API only while [session] still owns admission
     * and [source] still owns the selected database. The contact comes from the source-admitted lookup that supplied
     * [node], so a replacement database's contact with the same id can never be sent. Best-effort: returns false
     * without sending when the session or source is gone, the node has no key, or the radio refuses.
     */
    suspend fun sendSharedContactOn(session: RadioSessionContext, source: DatabaseSource, node: Node): Boolean

    /** A fresh non-zero remote shell session ID, or null without a radio session. */
    fun newRemoteShellSessionId(): Int?

    /**
     * Sends one remote shell [frame] to [destNum], PKI-encrypted with no `want_ack`.
     *
     * @throws RadioRequestRejectedException without a radio session, or with no public key stored for [destNum].
     */
    suspend fun sendRemoteShell(destNum: Int, frame: RemoteShell)
}
