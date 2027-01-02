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
package org.meshtastic.core.testing.message

import org.meshtastic.core.model.DataPacket
import org.meshtastic.core.model.DatabaseSource
import org.meshtastic.core.model.Node
import org.meshtastic.core.repository.MessagingController
import org.meshtastic.core.repository.QueuedClaim
import org.meshtastic.core.repository.RadioSessionContext
import org.meshtastic.proto.RemoteShell
import org.meshtastic.proto.SharedContact

/** Recording [MessagingController]. */
class FakeMessagingController : MessagingController {
    data class Reaction(val emoji: String, val replyId: Int, val contactKey: String, val source: DatabaseSource?)

    data class Shell(val destNum: Int, val frame: RemoteShell)

    val sentMessages = mutableListOf<DataPacket>()
    val sentQueuedClaims = mutableListOf<QueuedClaim.Claimed>()
    val reactions = mutableListOf<Reaction>()
    val importedContacts = mutableListOf<SharedContact>()
    val sharedContactNums = mutableListOf<Int>()
    val shellFrames = mutableListOf<Shell>()

    /** What [sendSharedContact] answers. */
    var sharedContactResult = true

    /** What [newRemoteShellSessionId] answers. */
    var remoteShellSessionId: Int? = null

    override suspend fun sendMessage(packet: DataPacket) {
        sentMessages += packet
    }

    override suspend fun sendQueuedMessage(claim: QueuedClaim.Claimed) {
        sentQueuedClaims += claim
        sentMessages += claim.packet
    }

    override suspend fun sendReaction(emoji: String, replyId: Int, contactKey: String, source: DatabaseSource?) {
        reactions += Reaction(emoji, replyId, contactKey, source)
    }

    override suspend fun importContact(contact: SharedContact) {
        importedContacts += contact
    }

    override suspend fun sendSharedContact(nodeNum: Int): Boolean {
        sharedContactNums += nodeNum
        return sharedContactResult
    }

    override suspend fun sendSharedContactOn(
        session: RadioSessionContext,
        source: DatabaseSource,
        node: Node,
    ): Boolean {
        sharedContactNums += node.num
        return sharedContactResult
    }

    override fun newRemoteShellSessionId(): Int? = remoteShellSessionId

    override suspend fun sendRemoteShell(destNum: Int, frame: RemoteShell) {
        shellFrames += Shell(destNum, frame)
    }
}
