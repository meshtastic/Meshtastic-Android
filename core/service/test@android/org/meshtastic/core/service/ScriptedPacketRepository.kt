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

import androidx.paging.PagingData
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import org.meshtastic.core.model.ContactSettings
import org.meshtastic.core.model.DataPacket
import org.meshtastic.core.model.DatabaseSource
import org.meshtastic.core.model.DraftClear
import org.meshtastic.core.model.Message
import org.meshtastic.core.model.MessageStatus
import org.meshtastic.core.model.Node
import org.meshtastic.core.model.Reaction
import org.meshtastic.core.repository.OutgoingQueueStatusResult
import org.meshtastic.core.repository.OutgoingReactionQueueStatusResult
import org.meshtastic.core.repository.PacketRepository
import org.meshtastic.core.repository.PersistedPacket
import org.meshtastic.core.repository.PersistedPacketId
import org.meshtastic.core.repository.PersistedQueuedPacket
import org.meshtastic.core.repository.PersistedReaction
import org.meshtastic.core.repository.PersistedReactionId
import org.meshtastic.core.repository.QueuedClaim
import org.meshtastic.core.repository.QueuedSendAttempt
import org.meshtastic.core.repository.QueuedSettlementOutcome
import org.meshtastic.core.repository.UnreadAnchor
import org.meshtastic.proto.MeshPacket

/** Serves a scripted message history, contact list and unread count; every other query is not used by these tests. */
@Suppress("TooManyFunctions")
internal class ScriptedPacketRepository : PacketRepository {
    /** Newest first, as the repository orders it. */
    var history: List<Message> = emptyList()
    val contacts = MutableStateFlow<Map<String, DataPacket>>(emptyMap())
    val unreadTotal = MutableStateFlow(0)

    override fun getContacts(): Flow<Map<String, DataPacket>> = contacts

    override fun getUnreadCountTotal(): Flow<Int> = unreadTotal

    /** The limit of the last history query, null when it asked for the whole conversation. */
    var requestedLimit: Int? = null
        private set

    override fun getMessagesFrom(
        contact: String,
        limit: Int?,
        includeFiltered: Boolean,
        getNode: suspend (String?) -> Node,
    ): Flow<List<Message>> {
        requestedLimit = limit
        return flowOf(if (limit != null) history.take(limit) else history)
    }

    override fun getWaypoints(): Flow<List<DataPacket>> = error("not used")

    override fun getContactsPaged(): Flow<PagingData<Pair<String, DataPacket>>> = error("not used")

    override suspend fun getMessageCount(contact: String): Int = error("not used")

    override suspend fun getUnreadCount(contact: String): Int = error("not used")

    override suspend fun getUnreadCount(contact: String, source: DatabaseSource?): Int? = error("not used")

    override fun getUnreadCountFlow(contact: String): Flow<Int> = error("not used")

    override fun getFirstUnreadMessageAnchor(contact: String): Flow<UnreadAnchor> = error("not used")

    override fun hasUnreadMessages(contact: String): Flow<Boolean> = error("not used")

    override suspend fun clearUnreadCount(contact: String, timestamp: Long) = error("not used")

    override suspend fun clearAllUnreadCounts() = error("not used")

    override suspend fun updateLastReadMessage(contact: String, messageUuid: Long, lastReadTimestamp: Long) =
        error("not used")

    override suspend fun markConversationRead(
        contact: String,
        messageUuid: Long,
        lastReadTimestamp: Long,
        source: DatabaseSource?,
    ): Boolean = error("not used")

    override suspend fun activeSource(): DatabaseSource = error("not used")

    override suspend fun getQueuedPackets(): List<PersistedQueuedPacket> = error("not used")

    override suspend fun getEnroutePackets(): List<PersistedPacket> = error("not used")

    override suspend fun getActiveAttemptToken(id: PersistedPacketId): Long? = error("not used")

    override suspend fun isCurrentQueuedClaim(claim: QueuedClaim.Claimed): Boolean = error("not used")

    override suspend fun <T : Any> withCurrentQueuedClaim(claim: QueuedClaim.Claimed, block: () -> T): T? =
        error("not used")

    override suspend fun getEnrouteReactions(): List<PersistedReaction> = error("not used")

    override suspend fun timeOutEnroutePacket(
        id: PersistedPacketId,
        packetId: Int,
        routingError: Int,
        armedSource: DatabaseSource,
        expectedAttemptToken: Long?,
    ): Boolean = error("not used")

    override suspend fun timeOutEnrouteReaction(
        id: PersistedReactionId,
        packetId: Int,
        routingError: Int,
        armedSource: DatabaseSource,
    ): Boolean = error("not used")

    override suspend fun savePacket(
        myNodeNum: Int,
        contactKey: String,
        packet: DataPacket,
        receivedTime: Long,
        read: Boolean,
        filtered: Boolean,
    ): PersistedPacketId = error("not used")

    override suspend fun saveQueuedPacket(
        myNodeNum: Int,
        contactKey: String,
        packet: DataPacket,
        receivedTime: Long,
        read: Boolean,
        filtered: Boolean,
    ): PersistedQueuedPacket = error("not used")

    override suspend fun saveQueuedPacketAdmitted(
        myNodeNum: Int,
        contactKey: String,
        packet: DataPacket,
        receivedTime: Long,
        read: Boolean,
        filtered: Boolean,
        source: DatabaseSource,
        clearDraftMatching: DraftClear?,
    ): PersistedQueuedPacket? = error("not used")

    override fun getMessagesFromPaged(contact: String, getNode: suspend (String?) -> Node): Flow<PagingData<Message>> =
        error("not used")

    override fun getMessagesFromPaged(
        contactKey: String,
        showFiltered: Boolean,
        getNode: suspend (String?) -> Node,
    ): Flow<PagingData<Message>> = error("not used")

    override suspend fun updateMessageStatus(d: DataPacket, m: MessageStatus) = error("not used")

    override suspend fun updateMessageStatus(id: PersistedPacketId, status: MessageStatus) = error("not used")

    override suspend fun claimQueuedPacket(id: PersistedPacketId, expectedOwner: String?): QueuedClaim =
        error("not used")

    override suspend fun claimQueuedPacketByPacketIdIfUnique(packetId: Int, expectedOwner: String?): QueuedClaim =
        error("not used")

    override suspend fun rollbackEnroutePacket(
        claim: QueuedClaim.Claimed,
        refusedBeforeSend: Boolean,
    ): QueuedSettlementOutcome = error("not used")

    override suspend fun markQueuedPacketFailed(claim: QueuedClaim.Claimed): QueuedSettlementOutcome = error("not used")

    override suspend fun awaitQueuedSendRecovery(id: PersistedPacketId, ownerToken: String): Boolean = error("not used")

    override suspend fun updateOutgoingMessageStatus(packet: MeshPacket, status: MessageStatus): PersistedPacketId? =
        error("not used")

    override suspend fun resolveOutgoingPacket(packet: MeshPacket): PersistedPacket? = error("not used")

    override suspend fun applyOutgoingQueueStatus(
        packet: MeshPacket,
        status: MessageStatus,
        source: DatabaseSource,
        routingError: Int?,
        expectedAttempt: QueuedSendAttempt?,
    ): OutgoingQueueStatusResult = error("not used")

    override suspend fun applyOutgoingReactionQueueStatus(
        packetId: Int,
        status: MessageStatus,
        source: DatabaseSource,
        routingError: Int?,
    ): OutgoingReactionQueueStatusResult = error("not used")

    override suspend fun updateMessageId(d: DataPacket, id: Int) = error("not used")

    override suspend fun setMessageTranslation(uuid: Long, translatedText: String, source: DatabaseSource?) =
        error("not used")

    override suspend fun setShowTranslated(uuid: Long, showTranslated: Boolean, source: DatabaseSource?) =
        error("not used")

    override val currentMessageSource: Flow<DatabaseSource>
        get() = error("not used")

    override suspend fun deleteMessages(uuidList: List<Long>, source: DatabaseSource?) = error("not used")

    override suspend fun resendMessage(uuid: Long, packetId: Int, source: DatabaseSource?): PersistedQueuedPacket? =
        error("not used")

    override suspend fun deleteContacts(contactList: List<String>) = error("not used")

    override suspend fun deleteWaypoint(id: Int) = error("not used")

    override fun getContactSettings(): Flow<Map<String, ContactSettings>> = error("not used")

    override suspend fun getContactSettings(contact: String): ContactSettings = error("not used")

    override suspend fun setMuteUntil(contacts: List<String>, until: Long) = error("not used")

    override fun getFilteredCountFlow(contactKey: String): Flow<Int> = error("not used")

    override suspend fun getFilteredCount(contactKey: String): Int = error("not used")

    override suspend fun setContactFilteringDisabled(contactKey: String, disabled: Boolean) = error("not used")

    override suspend fun setDraft(contactKey: String, draft: String, source: DatabaseSource?): Boolean =
        error("not used")

    override suspend fun getDraft(contactKey: String, source: DatabaseSource?): String? = error("not used")

    override suspend fun setPinned(contactKeys: List<String>, pinned: Boolean) = error("not used")

    override suspend fun markContactUnread(contactKey: String) = error("not used")

    override suspend fun clearPacketDB() = error("not used")

    override suspend fun updateFilteredBySender(senderId: String, filtered: Boolean) = error("not used")

    override suspend fun getPacketByPacketId(packetId: Int): DataPacket? = error("not used")

    override suspend fun getPacketByPacketIdIfUnique(packetId: Int): DataPacket? = error("not used")

    override suspend fun getPacketByPersistedId(id: PersistedPacketId): DataPacket? = error("not used")

    override suspend fun getPacketById(id: Int): DataPacket? = error("not used")

    override suspend fun insert(
        packet: DataPacket,
        myNodeNum: Int,
        contactKey: String,
        receivedTime: Long,
        read: Boolean,
        filtered: Boolean,
    ) = error("not used")

    override suspend fun update(packet: DataPacket, routingError: Int) = error("not used")

    override suspend fun insertReaction(reaction: Reaction, myNodeNum: Int) = error("not used")

    override suspend fun insertLocalReaction(reaction: Reaction, myNodeNum: Int, source: DatabaseSource?) =
        error("not used")

    override suspend fun updateReaction(reaction: Reaction) = error("not used")

    override suspend fun getReactionByPacketId(packetId: Int): Reaction? = error("not used")

    override suspend fun findPacketsWithId(packetId: Int): List<DataPacket> = error("not used")

    override suspend fun findReactionsWithId(packetId: Int): List<Reaction> = error("not used")

    override suspend fun updateSFPPStatus(
        packetId: Int,
        from: Int,
        to: Int,
        hash: ByteArray,
        status: MessageStatus,
        rxTime: Long,
        myNodeNum: Int?,
    ) = error("not used")

    override suspend fun updateSFPPStatusByHash(hash: ByteArray, status: MessageStatus, rxTime: Long) =
        error("not used")

    override fun searchMessages(query: String, contactKey: String?, getNode: (String?) -> Node): Flow<List<Message>> =
        error("not used")
}
