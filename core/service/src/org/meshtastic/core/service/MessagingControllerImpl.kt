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
package org.meshtastic.core.service

import co.touchlab.kermit.Logger
import okio.ByteString
import okio.ByteString.Companion.toByteString
import org.meshtastic.core.common.util.nowMillis
import org.meshtastic.core.common.util.safeCatching
import org.meshtastic.core.model.ContactKey
import org.meshtastic.core.model.DataPacket
import org.meshtastic.core.model.DatabaseSource
import org.meshtastic.core.model.MessageStatus
import org.meshtastic.core.model.Node
import org.meshtastic.core.model.NodeAddress
import org.meshtastic.core.model.Reaction
import org.meshtastic.core.repository.DataPair
import org.meshtastic.core.repository.MeshDataHandler
import org.meshtastic.core.repository.MessagingController
import org.meshtastic.core.repository.NodeManager
import org.meshtastic.core.repository.NodeRepository
import org.meshtastic.core.repository.PacketHandler
import org.meshtastic.core.repository.PacketRepository
import org.meshtastic.core.repository.PlatformAnalytics
import org.meshtastic.core.repository.QueuedClaim
import org.meshtastic.core.repository.RadioRequestRejectedException
import org.meshtastic.core.repository.RadioSessionContext
import org.meshtastic.proto.PortNum
import org.meshtastic.proto.RemoteShell
import org.meshtastic.proto.SharedContact
import org.meshtastic.proto.User
import org.meshtastic.sdk.AdminResult
import org.meshtastic.sdk.MeshtasticException
import org.meshtastic.sdk.NodeId
import org.meshtastic.sdk.RadioClient

/**
 * [MessagingController] implementation: sends data packets, reactions, and shared contacts.
 *
 * Focused collaborator of [RadioControllerImpl]. Data packets and reactions go through [PacketHandler], which queues
 * them on the session's SDK paced queue and projects their delivery onto Room; contacts use the SDK admin API.
 */
internal class MessagingControllerImpl(
    private val packetHandler: PacketHandler,
    private val sessionAdmin: SessionAdmin,
    private val nodeManager: NodeManager,
    private val nodeRepository: NodeRepository,
    private val dataHandler: Lazy<MeshDataHandler>,
    private val analytics: PlatformAnalytics,
    private val packetRepository: Lazy<PacketRepository>,
) : MessagingController {

    private val myNodeNum: Int
        get() = nodeManager.myNodeNum.value ?: 0

    override suspend fun sendMessage(packet: DataPacket) {
        packetHandler.sendData(packet)
        dataHandler.value.rememberDataPacket(packet, myNodeNum, false)
        trackSentData(packet)
    }

    override suspend fun sendQueuedMessage(claim: QueuedClaim.Claimed) {
        packetHandler.sendQueuedData(claim)
        // A claimed row is already persisted in its owning database; never insert unscoped history for it. The
        // unbound rememberDataPacket launches work accepted by whichever database is current when it runs, which can
        // insert into a replacement database after a switch.
        trackSentData(claim.packet)
    }

    private fun trackSentData(packet: DataPacket) {
        val bytes = packet.bytes ?: ByteString.EMPTY
        analytics.track("data_send", DataPair("num_bytes", bytes.size), DataPair("type", packet.dataType))
        // Text messages report their own action from SendMessageUseCase, where the user acted; this path runs on
        // the send-queue worker and re-runs on retry, so counting them here would double up.
        if (packet.dataType != PortNum.TEXT_MESSAGE_APP.value) {
            val actionName = if (packet.dataType == PortNum.WAYPOINT_APP.value) "waypoint_send" else "data_send"
            analytics.trackAction(actionName, mapOf("port_num" to packet.dataType, "num_bytes" to bytes.size))
        }
    }

    private fun activeClient(): RadioClient? = sessionAdmin.activeClient()

    override fun newRemoteShellSessionId(): Int? = activeClient()?.remoteShell?.newSessionId()

    override suspend fun sendRemoteShell(destNum: Int, frame: RemoteShell) {
        val client = activeClient() ?: throw RadioRequestRejectedException("Remote shell frame")
        try {
            client.remoteShell.send(NodeId(destNum), frame)
        } catch (e: MeshtasticException) {
            throw RadioRequestRejectedException("Remote shell frame").apply { addSuppressed(e) }
        }
    }

    override suspend fun sendReaction(emoji: String, replyId: Int, contactKey: String, source: DatabaseSource?) {
        val myNum = nodeManager.myNodeNum.value ?: return
        val parsedKey = ContactKey(contactKey)
        // A retired conversation has no live slot; its absent channel prefix would otherwise read as the primary.
        // A null or superseded token at this check refuses before any radio work, so it neither transmits nor
        // persists, even when the replacement reuses its packet id. The token also rides into the radio submit,
        // which re-checks it against the database current at that instant: a switch before radio admission still
        // refuses transmission, while a switch after admission cannot recall the reaction but the insert re-admits
        // against the token so the reaction is never attached to the replacement database.
        val refusal =
            if (parsedKey.isRetired) {
                "Refusing to react in a retired conversation"
            } else if (source == null || packetRepository.value.activeSource() != source) {
                "Refusing to react without the row's database token"
            } else {
                null
            }
        if (refusal != null) {
            Logger.w { refusal }
            return
        }
        val channel = parsedKey.channel
        val destId = parsedKey.addressString
        val dataPacket =
            DataPacket(
                to = destId,
                dataType = PortNum.TEXT_MESSAGE_APP.value,
                bytes = emoji.encodeToByteArray().toByteString(),
                channel = channel,
                replyId = replyId,
                wantAck = true,
                emoji = EMOJI_INDICATOR,
            )
                .apply { from = nodeManager.getMyId().takeIf { it.isNotEmpty() } ?: NodeAddress.ID_LOCAL }
        packetHandler.sendData(dataPacket, source)
        analytics.trackAction("reaction_send")
        val user =
            nodeManager.nodeDBbyNodeNum[myNum]?.user
                ?: User.Builder().also { wb -> wb.id = nodeManager.getMyId() }.build()
        packetRepository.value.insertLocalReaction(
            Reaction(
                replyId = replyId,
                user = user,
                emoji = emoji,
                timestamp = nowMillis,
                snr = 0f,
                // Our own reaction was never received over the air, so it has no rssi reading.
                rssi = null,
                hopsAway = 0,
                packetId = dataPacket.id,
                status = dataPacket.status ?: MessageStatus.QUEUED,
                to = destId,
                channel = channel,
            ),
            myNum,
            source,
        )
    }

    override suspend fun sendSharedContact(nodeNum: Int): Boolean {
        val contact =
            nodeManager.myNodeNum.value?.let {
                verifiedContact(nodeRepository.getNode(NodeAddress.numToDefaultId(nodeNum)))
            } ?: return false
        return safeCatching { sessionAdmin.await("Share contact") { addContact(contact) } is AdminResult.Success }
            .getOrDefault(false)
    }

    override suspend fun sendSharedContactOn(
        session: RadioSessionContext,
        source: DatabaseSource,
        node: Node,
    ): Boolean {
        val contact = nodeManager.myNodeNum.value?.let { verifiedContact(node) } ?: return false
        return sessionAdmin.awaitOn("Share contact", session) {
            // The admin API was resolved for the captured session at the handoff; these checks drop the
            // best-effort share if the session or source moved while the lookup ran, never retargeting it.
            if (!sessionAdmin.isSessionActive(session)) return@awaitOn AdminResult.NodeUnreachable
            if (packetRepository.value.activeSource() != source) return@awaitOn AdminResult.NodeUnreachable
            if (!sessionAdmin.isSessionActive(session)) return@awaitOn AdminResult.NodeUnreachable
            addContact(contact)
        } is AdminResult.Success
    }

    /**
     * The verified contact [node] presents to firmware, or null when the node has no public key on file: firmware
     * assigns public_key unconditionally, so a keyless contact would clear the key the radio already holds.
     */
    private fun verifiedContact(node: Node): SharedContact? = if (node.user.public_key.size == 0) {
        Logger.w { "sendSharedContact rejected: no public key on file for node ${node.num}" }
        null
    } else {
        SharedContact.Builder()
            .also { wb ->
                wb.node_num = node.num
                wb.user = node.user
                wb.manually_verified = node.manuallyVerified
            }
            .build()
    }

    override suspend fun importContact(contact: SharedContact) {
        nodeManager.myNodeNum.value ?: return
        val user = contact.user
        // An empty key is not a no-op on the radio: it overwrites a stored key and breaks a working conversation.
        if (contact.node_num == 0 || user == null || user.public_key.size == 0) {
            Logger.w { "importContact rejected: missing node_num, user or public key (node_num=${contact.node_num})" }
            return
        }
        // Cross-platform policy: honor the verification state encoded by the sharer as-is
        // (see meshtastic/design standards/audits/nfc-alignment-audit.md).
        sessionAdmin.launch("Import contact") { addContact(contact) }
        nodeManager.handleReceivedUser(contact.node_num, user, manuallyVerified = contact.manually_verified)
    }

    private companion object {
        private const val EMOJI_INDICATOR = 1
    }
}
