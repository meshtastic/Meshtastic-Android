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
package org.meshtastic.core.data.repository

import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.paging.PagingSource
import androidx.paging.map
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.withContext
import okio.ByteString.Companion.toByteString
import org.meshtastic.core.database.DatabaseProvider
import org.meshtastic.core.database.dao.NodeInfoDao
import org.meshtastic.core.database.dao.PacketDao
import org.meshtastic.core.database.entity.PacketEntity
import org.meshtastic.core.database.entity.toReaction
import org.meshtastic.core.database.retryOnDbPoolFailure
import org.meshtastic.core.di.CoroutineDispatchers
import org.meshtastic.core.model.ContactSettings
import org.meshtastic.core.model.DataPacket
import org.meshtastic.core.model.Message
import org.meshtastic.core.model.MessageStatus
import org.meshtastic.core.model.Node
import org.meshtastic.core.model.NodeAddress
import org.meshtastic.core.model.Reaction
import org.meshtastic.core.repository.PersistedPacket
import org.meshtastic.core.repository.PersistedPacketId
import org.meshtastic.core.repository.PersistedReaction
import org.meshtastic.core.repository.PersistedReactionId
import org.meshtastic.proto.MeshPacket
import org.meshtastic.proto.PortNum
import org.meshtastic.core.database.entity.ContactSettings as ContactSettingsEntity
import org.meshtastic.core.database.entity.Packet as RoomPacket
import org.meshtastic.core.database.entity.ReactionEntity as RoomReaction
import org.meshtastic.core.repository.PacketRepository as SharedPacketRepository

@Suppress("TooManyFunctions", "LongParameterList")
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class PacketRepositoryImpl(private val dbManager: DatabaseProvider, private val dispatchers: CoroutineDispatchers) :
    SharedPacketRepository {

    override fun getWaypoints(): Flow<List<DataPacket>> = dbManager
        .observeCurrentDb("PacketRepository.getWaypoints") { db -> db.packetDao().getAllWaypointsFlow() }
        .map { list -> list.map { it.data } }

    override fun getContacts(): Flow<Map<String, DataPacket>> = dbManager
        .observeCurrentDb("PacketRepository.getContacts") { db -> db.packetDao().getContactKeys() }
        .retryOnDbPoolFailure("PacketRepository.getContacts")
        .map { map -> map.mapValues { it.value.data } }

    override fun getContactsPaged(): Flow<PagingData<Pair<String, DataPacket>>> = Pager(
        config =
        PagingConfig(
            pageSize = CONTACTS_PAGE_SIZE,
            enablePlaceholders = false,
            initialLoadSize = CONTACTS_PAGE_SIZE,
        ),
        pagingSourceFactory = { dbManager.currentDb.value.packetDao().getContactKeysPaged() },
    )
        .flow
        .map { pagingData -> pagingData.map { it.contact_key to it.data } }

    override suspend fun getMessageCount(contact: String): Int = dbManager.withReadDb {
        it.packetDao().getMessageCount(contact)
    }

    override suspend fun getUnreadCount(contact: String): Int = dbManager.withReadDb {
        it.packetDao().getUnreadCount(contact)
    }

    override fun getUnreadCountFlow(contact: String): Flow<Int> =
        dbManager.observeCurrentDb("PacketRepository.getUnreadCountFlow") { db ->
            db.packetDao().getUnreadCountFlow(contact)
        }

    override fun getFirstUnreadMessageUuid(contact: String): Flow<Long?> =
        dbManager.observeCurrentDb("PacketRepository.getFirstUnreadMessageUuid") { db ->
            db.packetDao().getFirstUnreadMessageUuid(contact)
        }

    override fun hasUnreadMessages(contact: String): Flow<Boolean> =
        dbManager.observeCurrentDb("PacketRepository.hasUnreadMessages") { db ->
            db.packetDao().hasUnreadMessages(contact)
        }

    override fun getUnreadCountTotal(): Flow<Int> = dbManager
        .observeCurrentDb("PacketRepository.getUnreadCountTotal") { db -> db.packetDao().getUnreadCountTotal() }
        .retryOnDbPoolFailure("PacketRepository.getUnreadCountTotal")

    // One-shot writes go through withDb so they register with the cross-transport merge drain barrier. The callback
    // is never replayed after it starts; callers needing retries must make that policy explicit where idempotency is
    // known. One-shot reads use withReadDb, long-lived flows observeCurrentDb; only Paging factories read currentDb.

    override suspend fun clearUnreadCount(contact: String, timestamp: Long) {
        withContext(dispatchers.io + NonCancellable) {
            dbManager.withDb { it.packetDao().clearUnreadCount(contact, timestamp) }
        }
    }

    override suspend fun clearAllUnreadCounts() {
        withContext(dispatchers.io + NonCancellable) { dbManager.withDb { it.packetDao().clearAllUnreadCounts() } }
    }

    override suspend fun updateLastReadMessage(contact: String, messageUuid: Long, lastReadTimestamp: Long) {
        withContext(dispatchers.io + NonCancellable) {
            dbManager.withDb { it.packetDao().updateLastReadMessage(contact, messageUuid, lastReadTimestamp) }
        }
    }

    override suspend fun getQueuedPackets(): List<PersistedPacket> = dbManager.withReadDb { db ->
        db.packetDao()
            .getAllPersistedPackets()
            .filter { it.data.status == MessageStatus.QUEUED }
            .map { PersistedPacket(id = PersistedPacketId(it.myNodeNum, it.uuid), packet = it.data) }
    }

    override suspend fun getEnroutePackets(): List<PersistedPacket> = dbManager.withReadDb { db ->
        db.packetDao()
            .getAllPersistedPackets()
            .filter { it.data.status == MessageStatus.ENROUTE }
            .map { PersistedPacket(id = PersistedPacketId(it.myNodeNum, it.uuid), packet = it.data) }
    }

    override suspend fun getEnrouteReactions(): List<PersistedReaction> = dbManager.withReadDb { db ->
        db.packetDao().getReactionsByStatus(MessageStatus.ENROUTE).map { entity ->
            PersistedReaction(
                id = PersistedReactionId(entity.myNodeNum, entity.replyId, entity.userId, entity.emoji),
                reaction = entity.toReaction { null },
            )
        }
    }

    // A null from withDb means no database was available, so nothing was timed out.
    override suspend fun timeOutEnroutePacket(id: PersistedPacketId, packetId: Int, routingError: Int): Boolean =
        withContext(dispatchers.io + NonCancellable) {
            dbManager.withDb { it.packetDao().timeOutEnroutePacket(id.myNodeNum, id.uuid, packetId, routingError) }
                ?: false
        }

    // A null from withDb means no database was available, so nothing was timed out.
    override suspend fun timeOutEnrouteReaction(id: PersistedReactionId, packetId: Int, routingError: Int): Boolean =
        withContext(dispatchers.io + NonCancellable) {
            dbManager.withDb {
                it.packetDao()
                    .timeOutEnrouteReaction(
                        myNodeNum = id.myNodeNum,
                        replyId = id.replyId,
                        userId = id.userId,
                        emoji = id.emoji,
                        packetId = packetId,
                        routingError = routingError,
                    )
            } ?: false
        }

    suspend fun insertRoomPacket(packet: RoomPacket): Long = withContext(dispatchers.io + NonCancellable) {
        checkNotNull(dbManager.withDb { it.packetDao().insertAndGetId(packet) })
    }

    override suspend fun savePacket(
        myNodeNum: Int,
        contactKey: String,
        packet: DataPacket,
        receivedTime: Long,
        read: Boolean,
        filtered: Boolean,
    ): PersistedPacketId {
        val packetToSave =
            RoomPacket(
                uuid = 0L,
                myNodeNum = myNodeNum,
                packetId = packet.id,
                port_num = packet.dataType,
                contact_key = contactKey,
                received_time = receivedTime,
                read = read,
                data = packet,
                snr = packet.snr,
                rssi = packet.rssi,
                hopsAway = packet.hopsAway,
                filtered = filtered,
                messageText = packet.text.orEmpty(),
            )
        val uuid = insertRoomPacket(packetToSave)
        return PersistedPacketId(myNodeNum = myNodeNum, uuid = uuid)
    }

    override fun getMessagesFrom(
        contact: String,
        limit: Int?,
        includeFiltered: Boolean,
        getNode: suspend (String?) -> Node,
    ): Flow<List<Message>> = dbManager
        .observeCurrentDb("PacketRepository.getMessagesFrom") { db ->
            val dao = db.packetDao()
            val packetsFlow =
                when {
                    limit != null -> dao.getMessagesFrom(contact, includeFiltered, limit)
                    !includeFiltered -> dao.getMessagesFrom(contact, includeFiltered = false)
                    else -> dao.getMessagesFrom(contact)
                }
            // The latch carries raw rows only; decoration below stays outside its first-emission watchdog.
            packetsFlow.map { packets -> dao to packets }
        }
        .mapLatest { (dao, packets) ->
            val cachedGetNode = memoize(getNode)
            val replyIds = packets.mapNotNull { it.packet.data.replyId?.takeIf { id -> id != 0 } }.distinct()
            // Reply parents come from the same database as the emission they decorate, even mid-switch.
            val replyMap = batchGetReplyParents(dao, replyIds, contact)
            packets.map { packet ->
                val message = packet.toMessage(cachedGetNode)
                val replyId = message.replyId?.takeIf { it != 0 }
                val originalMessage = replyId?.let { replyMap[it] }?.toMessage(cachedGetNode)
                if (originalMessage != null) message.copy(originalMessage = originalMessage) else message
            }
        }

    override fun getMessagesFromPaged(contact: String, getNode: suspend (String?) -> Node): Flow<PagingData<Message>> =
        pagedMessages(contact, getNode) { dao -> dao.getMessagesFromPaged(contact) }

    override fun getMessagesFromPaged(
        contactKey: String,
        includeFiltered: Boolean,
        getNode: suspend (String?) -> Node,
    ): Flow<PagingData<Message>> =
        pagedMessages(contactKey, getNode) { dao -> dao.getMessagesFromPaged(contactKey, includeFiltered) }

    private fun pagedMessages(
        contactKey: String,
        getNode: suspend (String?) -> Node,
        pagingSource: (PacketDao) -> PagingSource<Int, PacketEntity>,
    ): Flow<PagingData<Message>> = Pager(
        config =
        PagingConfig(
            pageSize = MESSAGES_PAGE_SIZE,
            enablePlaceholders = false,
            initialLoadSize = MESSAGES_PAGE_SIZE,
        ),
        pagingSourceFactory = { pagingSource(dbManager.currentDb.value.packetDao()) },
    )
        .flow
        .map { pagingData ->
            val cachedGetNode = memoize(getNode)
            val replyCache = mutableMapOf<Int, PacketEntity?>()
            pagingData.map { packet ->
                val message = packet.toMessage(cachedGetNode)
                val replyId = message.replyId?.takeIf { it != 0 }
                val originalMessage =
                    replyId
                        ?.let { id -> replyCache.getOrPut(id) { getReplyParent(id, contactKey) } }
                        ?.toMessage(cachedGetNode)
                if (originalMessage != null) message.copy(originalMessage = originalMessage) else message
            }
        }

    override suspend fun updateMessageStatus(d: DataPacket, m: MessageStatus) {
        withContext(dispatchers.io) { dbManager.withDb { it.packetDao().updateMessageStatus(d, m) } }
    }

    override suspend fun updateMessageStatus(id: PersistedPacketId, status: MessageStatus) {
        withContext(dispatchers.io) {
            dbManager.withDb { it.packetDao().updateMessageStatusByPersistedId(id.myNodeNum, id.uuid, status) }
        }
    }

    override suspend fun claimQueuedPacket(id: PersistedPacketId): PersistedPacket? =
        withContext(dispatchers.io + NonCancellable) {
            dbManager
                .withDb { it.packetDao().claimQueuedPacket(id.myNodeNum, id.uuid) }
                ?.let { packet -> PersistedPacket(PersistedPacketId(packet.myNodeNum, packet.uuid), packet.data) }
        }

    override suspend fun claimQueuedPacketByPacketIdIfUnique(packetId: Int): PersistedPacket? =
        withContext(dispatchers.io + NonCancellable) {
            dbManager
                .withDb { it.packetDao().claimQueuedPacketByPacketIdIfUnique(packetId) }
                ?.let { packet -> PersistedPacket(PersistedPacketId(packet.myNodeNum, packet.uuid), packet.data) }
        }

    override suspend fun rollbackEnroutePacket(id: PersistedPacketId): Boolean =
        withContext(dispatchers.io + NonCancellable) {
            dbManager.withDb { it.packetDao().rollbackEnroutePacket(id.myNodeNum, id.uuid) } ?: false
        }

    override suspend fun updateOutgoingMessageStatus(packet: MeshPacket, status: MessageStatus): PersistedPacketId? =
        withContext(dispatchers.io) {
            dbManager
                .withDb { it.packetDao().updateOutgoingMessageStatus(packet, status) }
                ?.let { PersistedPacketId(it.myNodeNum, it.uuid) }
        }

    override suspend fun resolveOutgoingPacket(packet: MeshPacket): PersistedPacket? = dbManager
        .withReadDb { it.packetDao().resolveOutgoingPacket(packet) }
        ?.let { stored -> PersistedPacket(PersistedPacketId(stored.myNodeNum, stored.uuid), stored.data) }

    override suspend fun applyOutgoingQueueStatus(
        packet: MeshPacket,
        status: MessageStatus,
        routingError: Int?,
    ): PersistedPacket? = withContext(dispatchers.io + NonCancellable) {
        dbManager
            .withDb { it.packetDao().applyOutgoingQueueStatus(packet, status, routingError) }
            ?.let { stored -> PersistedPacket(PersistedPacketId(stored.myNodeNum, stored.uuid), stored.data) }
    }

    override suspend fun applyOutgoingReactionQueueStatus(
        packetId: Int,
        status: MessageStatus,
        routingError: Int?,
    ): PersistedReaction? = withContext(dispatchers.io + NonCancellable) {
        dbManager
            .withDb { it.packetDao().applyOutgoingReactionQueueStatus(packetId, status, routingError) }
            ?.let { entity ->
                PersistedReaction(
                    id = PersistedReactionId(entity.myNodeNum, entity.replyId, entity.userId, entity.emoji),
                    reaction = entity.toReaction { null },
                )
            }
    }

    override suspend fun updateMessageId(d: DataPacket, id: Int) {
        withContext(dispatchers.io) { dbManager.withDb { it.packetDao().updateMessageId(d, id) } }
    }

    override suspend fun setMessageTranslation(uuid: Long, translatedText: String) {
        withContext(dispatchers.io) { dbManager.withDb { it.packetDao().setTranslation(uuid, translatedText) } }
    }

    override suspend fun setShowTranslated(uuid: Long, showTranslated: Boolean) {
        withContext(dispatchers.io) { dbManager.withDb { it.packetDao().setShowTranslated(uuid, showTranslated) } }
    }

    override suspend fun getPacketById(id: Int): DataPacket? =
        dbManager.withReadDb { it.packetDao().getPacketById(id) }?.data

    override suspend fun getPacketByPacketId(packetId: Int): DataPacket? =
        dbManager.withReadDb { it.packetDao().getPacketByPacketId(packetId) }?.packet?.data

    override suspend fun getPacketByPacketIdIfUnique(packetId: Int): DataPacket? =
        dbManager.withReadDb { it.packetDao().findPacketsWithId(packetId) }.singleOrNull()?.data

    override suspend fun getPacketByPersistedId(id: PersistedPacketId): DataPacket? =
        dbManager.withReadDb { it.packetDao().getPacketByPersistedId(id.myNodeNum, id.uuid) }?.data

    private suspend fun getReplyParent(packetId: Int, contactKey: String) =
        dbManager.withReadDb { it.packetDao().getPacketsByPacketIdAndContact(packetId, contactKey) }.singleOrNull()

    private suspend fun batchGetReplyParents(
        dao: PacketDao,
        ids: List<Int>,
        contactKey: String,
    ): Map<Int, PacketEntity> = if (ids.isEmpty()) {
        emptyMap()
    } else {
        withContext(dispatchers.io) {
            ids.chunked(NodeInfoDao.MAX_BIND_PARAMS)
                .flatMap { dao.getPacketsByPacketIdsAndContact(it, contactKey) }
                .groupBy { it.packet.packetId }
                .mapNotNull { (packetId, candidates) -> candidates.singleOrNull()?.let { packetId to it } }
                .toMap()
        }
    }

    private fun memoize(getNode: suspend (String?) -> Node): suspend (String?) -> Node {
        val cache = mutableMapOf<String?, Node>()
        return { id -> cache.getOrPut(id) { getNode(id) } }
    }

    override suspend fun insert(
        packet: DataPacket,
        myNodeNum: Int,
        contactKey: String,
        receivedTime: Long,
        read: Boolean,
        filtered: Boolean,
    ) {
        savePacket(
            myNodeNum = myNodeNum,
            contactKey = contactKey,
            packet = packet,
            receivedTime = receivedTime,
            read = read,
            filtered = filtered,
        )
    }

    override suspend fun update(packet: DataPacket, routingError: Int): Unit =
        withContext(dispatchers.io) { dbManager.withDb { it.packetDao().updatePacketByKey(packet, routingError) } }

    override suspend fun insertReaction(reaction: Reaction, myNodeNum: Int) {
        withContext(dispatchers.io) { dbManager.withDb { it.packetDao().insert(reaction.toEntity(myNodeNum)) } }
    }

    override suspend fun updateReaction(reaction: Reaction) {
        withContext(dispatchers.io) { dbManager.withDb { it.packetDao().updateReactionByKey(reaction.toEntity(0)) } }
    }

    override suspend fun getReactionByPacketId(packetId: Int): Reaction? =
        dbManager.withReadDb { it.packetDao().getReactionByPacketId(packetId) }?.toReaction { null }

    override suspend fun findPacketsWithId(packetId: Int): List<DataPacket> =
        dbManager.withReadDb { it.packetDao().findPacketsWithId(packetId) }.map { it.data }

    override suspend fun findReactionsWithId(packetId: Int): List<Reaction> =
        dbManager.withReadDb { it.packetDao().findReactionsWithId(packetId) }.toReaction { null }

    override suspend fun updateSFPPStatus(
        packetId: Int,
        from: Int,
        to: Int,
        hash: ByteArray,
        status: MessageStatus,
        rxTime: Long,
        myNodeNum: Int?,
    ) {
        withContext(dispatchers.io) {
            dbManager.withDb {
                it.packetDao().applySFPPStatus(packetId, from, to, hash.toByteString(), status, rxTime, myNodeNum)
            }
        }
    }

    override suspend fun updateSFPPStatusByHash(hash: ByteArray, status: MessageStatus, rxTime: Long) {
        withContext(dispatchers.io) {
            dbManager.withDb { it.packetDao().applySFPPStatusByHash(hash.toByteString(), status, rxTime) }
        }
    }

    override suspend fun deleteMessages(uuidList: List<Long>) {
        withContext(dispatchers.io) { dbManager.withDb { it.packetDao().deleteMessagesAtomic(uuidList) } }
    }

    override suspend fun resendMessage(
        uuid: Long,
        packetId: Int,
        enqueue: suspend (PersistedPacketId) -> Unit,
    ): PersistedPacketId? {
        val active = dbManager.withReadDb { it }
        val original =
            withContext(dispatchers.io + NonCancellable) {
                dbManager.withDb { db -> if (db === active) db.packetDao().requeueMessage(uuid, packetId) else null }
            } ?: return null
        val id = PersistedPacketId(myNodeNum = original.myNodeNum, uuid = uuid)
        var enqueued = false
        try {
            enqueue(id)
            enqueued = true
        } finally {
            if (!enqueued) {
                withContext(dispatchers.io + NonCancellable) {
                    dbManager.withDb { db -> if (db === active) db.packetDao().update(original) }
                }
            }
        }
        return id
    }

    override suspend fun deleteContacts(contactList: List<String>) {
        withContext(dispatchers.io) { dbManager.withDb { it.packetDao().deleteContacts(contactList) } }
    }

    override suspend fun deleteWaypoint(id: Int) {
        withContext(dispatchers.io) { dbManager.withDb { it.packetDao().deleteWaypoint(id) } }
    }

    suspend fun delete(packet: RoomPacket) {
        withContext(dispatchers.io) { dbManager.withDb { it.packetDao().delete(packet) } }
    }

    suspend fun update(packet: RoomPacket) {
        withContext(dispatchers.io) { dbManager.withDb { it.packetDao().update(packet) } }
    }

    override fun getContactSettings(): Flow<Map<String, ContactSettings>> = dbManager
        .observeCurrentDb("PacketRepository.getContactSettings") { db -> db.packetDao().getContactSettings() }
        .map { map -> map.mapValues { it.value.toShared() } }

    override suspend fun getContactSettings(contact: String): ContactSettings =
        dbManager.withReadDb { it.packetDao().getContactSettings(contact) }?.toShared() ?: ContactSettings(contact)

    override suspend fun setMuteUntil(contacts: List<String>, until: Long) {
        withContext(dispatchers.io) { dbManager.withDb { it.packetDao().setMuteUntil(contacts, until) } }
    }

    suspend fun insertReaction(reaction: RoomReaction) {
        withContext(dispatchers.io) { dbManager.withDb { it.packetDao().insert(reaction) } }
    }

    suspend fun updateReaction(reaction: RoomReaction) {
        withContext(dispatchers.io) { dbManager.withDb { it.packetDao().update(reaction) } }
    }

    override fun getFilteredCountFlow(contactKey: String): Flow<Int> =
        dbManager.observeCurrentDb("PacketRepository.getFilteredCountFlow") { db ->
            db.packetDao().getFilteredCountFlow(contactKey)
        }

    override suspend fun getFilteredCount(contactKey: String): Int = dbManager.withReadDb {
        it.packetDao().getFilteredCount(contactKey)
    }

    override suspend fun setContactFilteringDisabled(contactKey: String, disabled: Boolean) {
        withContext(dispatchers.io) {
            dbManager.withDb { it.packetDao().setContactFilteringDisabled(contactKey, disabled) }
        }
    }

    override suspend fun setDraft(contactKey: String, draft: String) {
        withContext(dispatchers.io) { dbManager.withDb { it.packetDao().setDraft(contactKey, draft) } }
    }

    override suspend fun getDraft(contactKey: String): String =
        dbManager.withReadDb { it.packetDao().getDraft(contactKey) }.orEmpty()

    override suspend fun setPinned(contactKeys: List<String>, pinned: Boolean) {
        withContext(dispatchers.io) { dbManager.withDb { it.packetDao().setPinned(contactKeys, pinned) } }
    }

    override suspend fun markContactUnread(contactKey: String) {
        withContext(dispatchers.io) { dbManager.withDb { it.packetDao().markContactUnread(contactKey) } }
    }

    override suspend fun clearPacketDB() {
        withContext(dispatchers.io) { dbManager.withDb { it.packetDao().deleteAll() } }
    }

    override suspend fun updateFilteredBySender(senderId: String, filtered: Boolean) {
        val pattern = "%\"from\":\"${senderId}\"%"
        withContext(dispatchers.io) { dbManager.withDb { it.packetDao().updateFilteredBySender(pattern, filtered) } }
    }

    private fun PacketDao.getAllWaypointsFlow(): Flow<List<RoomPacket>> = getAllPackets(PortNum.WAYPOINT_APP.value)

    private fun ContactSettingsEntity.toShared() = ContactSettings(
        contactKey = contact_key,
        muteUntil = muteUntil,
        lastReadMessageUuid = lastReadMessageUuid,
        lastReadMessageTimestamp = lastReadMessageTimestamp,
        filteringDisabled = filteringDisabled,
        isMuted = isMuted,
        draft = draft,
        pinned = pinned,
        displayName = displayName,
    )

    private fun Reaction.toEntity(myNodeNum: Int) = RoomReaction(
        myNodeNum = myNodeNum,
        replyId = replyId,
        userId = user.id,
        emoji = emoji,
        timestamp = timestamp,
        snr = snr,
        rssi = rssi,
        hopsAway = hopsAway,
        packetId = packetId,
        status = status,
        routingError = routingError,
        relays = relays,
        relayNode = relayNode,
        to = to,
        channel = channel,
        sfpp_hash = sfppHash,
        xeddsaSigned = xeddsaSigned,
        ackProofStatus = ackProofStatus,
        viaMqtt = viaMqtt,
        transportMechanism = transportMechanism,
    )

    override fun searchMessages(query: String, contactKey: String?, getNode: (String?) -> Node): Flow<List<Message>> {
        val sanitized = sanitizeFtsQuery(query)
        if (sanitized.isBlank()) return flowOf(emptyList())
        return dbManager.observeCurrentDb("PacketRepository.searchMessages") { db ->
            kotlinx.coroutines.flow.flow {
                val dao = db.packetDao()
                val packets =
                    if (contactKey != null) {
                        dao.searchMessagesInConversation(sanitized, contactKey)
                    } else {
                        dao.searchMessages(sanitized)
                    }
                emit(
                    packets.map { packet ->
                        val node = getNode(packet.data.from)
                        val isFromLocal =
                            node.user.id == NodeAddress.ID_LOCAL ||
                                (packet.myNodeNum != 0 && node.num == packet.myNodeNum)
                        Message(
                            uuid = packet.uuid,
                            receivedTime = packet.received_time,
                            node = node,
                            text = packet.data.text.orEmpty(),
                            fromLocal = isFromLocal,
                            meshTime = packet.data.time,
                            time =
                            org.meshtastic.core.model.util.getShortDateTime(
                                packet.data.time.takeIf { it > 0 } ?: packet.received_time,
                            ),
                            snr = packet.snr,
                            rssi = packet.rssi,
                            hopsAway = packet.hopsAway,
                            read = packet.read,
                            status = packet.data.status,
                            routingError = packet.routingError,
                            packetId = packet.packetId,
                            emojis = emptyList(),
                            replyId = packet.data.replyId,
                        )
                    },
                )
            }
        }
    }

    /**
     * Sanitizes a user query for FTS5 by wrapping each token in double quotes. This escapes FTS5 special characters (*,
     * -, NEAR, etc.) while still allowing multi-word searches as implicit AND queries.
     */
    private fun sanitizeFtsQuery(query: String): String =
        query.split("\\s+".toRegex()).filter { it.isNotBlank() }.joinToString(" ") { "\"${it.replace("\"", "")}\"" }

    companion object {
        private const val CONTACTS_PAGE_SIZE = 30
        private const val MESSAGES_PAGE_SIZE = 50
    }
}
