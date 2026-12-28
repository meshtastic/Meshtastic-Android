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

import androidx.paging.PagingData
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.meshtastic.core.common.util.nowMillis
import org.meshtastic.core.database.dao.shouldApplyOutgoingQueueStatus
import org.meshtastic.core.model.ContactKey
import org.meshtastic.core.model.ContactSettings
import org.meshtastic.core.model.DataPacket
import org.meshtastic.core.model.DatabaseSource
import org.meshtastic.core.model.Message
import org.meshtastic.core.model.MessageStatus
import org.meshtastic.core.model.Node
import org.meshtastic.core.model.NodeAddress
import org.meshtastic.core.model.Reaction
import org.meshtastic.core.model.util.getShortDateTime
import org.meshtastic.core.repository.PacketRepository
import org.meshtastic.core.repository.PersistedPacket
import org.meshtastic.core.repository.PersistedPacketId
import org.meshtastic.core.repository.PersistedReaction
import org.meshtastic.core.repository.PersistedReactionId
import org.meshtastic.core.repository.UnreadAnchor
import org.meshtastic.core.testing.support.BaseFake
import org.meshtastic.proto.MeshPacket
import org.meshtastic.proto.PortNum

/**
 * In-memory [PacketRepository] for tests: reads reflect writes, and the calls the production code makes are recorded.
 *
 * Queries follow `PacketDao`: one node database (the `myNodeNum` scoping is not modeled), text conversations are
 * `port_num = 1` rows, and the outgoing-status atomics resolve a row by packet ID plus sender and destination. Not
 * modeled: Store-and-Forward status updates (recorded in [sfppStatusUpdates] and [sfppHashStatusUpdates] only), paging
 * (a single page) and full-text search ranking (a case-insensitive substring match).
 */
@Suppress("TooManyFunctions", "LongParameterList")
class FakePacketRepository :
    BaseFake(),
    PacketRepository {

    /** One persisted packet row. */
    data class StoredPacket(
        val id: PersistedPacketId,
        val contactKey: String,
        val packet: DataPacket,
        val receivedTime: Long,
        val read: Boolean,
        val filtered: Boolean,
        val routingError: Int = -1,
        val translatedText: String? = null,
        val showTranslated: Boolean = false,
    ) {
        val persisted: PersistedPacket
            get() = PersistedPacket(id, packet.copy().also { it.errorMessage = packet.errorMessage })
    }

    private data class StoredReaction(val myNodeNum: Int, val reaction: Reaction) {
        val id: PersistedReactionId
            get() = PersistedReactionId(myNodeNum, reaction.replyId, reaction.user.id, reaction.emoji)
    }

    private val rows = mutableStateFlow<List<StoredPacket>>(emptyList())
    private val reactions = mutableStateFlow<List<StoredReaction>>(emptyList())
    private val settings = mutableStateFlow<Map<String, ContactSettings>>(emptyMap())
    private var nextUuid = 1L

    /** Every packet row, oldest insert first. */
    val storedPackets: List<StoredPacket>
        get() = rows.value

    /** Every [savePacket] and [insert], in call order. */
    val savedPackets = mutableListOf<StoredPacket>()

    /** Thrown by [savePacket] before anything is stored, when set. */
    var savePacketFailure: Throwable? = null

    /** Every [claimQueuedPacket] id, in call order. */
    val claimQueuedPacketCalls = mutableListOf<PersistedPacketId>()

    /** Every [rollbackEnroutePacket] id, in call order. */
    val rollbackEnroutePacketCalls = mutableListOf<PersistedPacketId>()

    /** Every [applyOutgoingQueueStatus] packet with its status, in call order. */
    val applyOutgoingQueueStatusCalls = mutableListOf<Pair<MeshPacket, MessageStatus>>()

    /** One [updateSFPPStatus] call. */
    data class SfppStatusUpdate(
        val packetId: Int,
        val from: Int,
        val to: Int,
        val hash: List<Byte>,
        val status: MessageStatus,
        val rxTime: Long,
        val myNodeNum: Int?,
    )

    /** One [updateSFPPStatusByHash] call. */
    data class SfppHashStatusUpdate(val hash: List<Byte>, val status: MessageStatus, val rxTime: Long)

    /** Every [updateSFPPStatus] call, in order. */
    val sfppStatusUpdates = mutableListOf<SfppStatusUpdate>()

    /** Every [updateSFPPStatusByHash] call, in order. */
    val sfppHashStatusUpdates = mutableListOf<SfppHashStatusUpdate>()

    /** Every completed [setDraft] write as the contact key and draft, recorded after the settings update lands. */
    val draftWrites: List<Pair<String, String>>
        get() = draftWriteLog.value

    private val draftWriteLog = mutableStateFlow(emptyList<Pair<String, String>>())

    /** Every [updateLastReadMessage] call as the contact, message uuid and timestamp, in call order. */
    val lastReadUpdates: List<Triple<String, Long, Long>>
        get() = lastReadLog.value

    /** Every [getMessagesFromPaged] request as the contact key and screen toggle, in request order. */
    val pagedMessageRequests: List<Pair<String, Boolean>>
        get() = pagedRequestLog.value

    private val pagedRequestLog = mutableStateFlow(emptyList<Pair<String, Boolean>>())

    private val lastReadLog = mutableStateFlow(emptyList<Triple<String, Long, Long>>())

    /** Every [setMessageTranslation] call as the uuid and translated text, in call order. */
    val translationWrites = mutableListOf<Pair<Long, String>>()

    /** Every [setShowTranslated] call as the uuid and flag, in call order. */
    val showTranslatedWrites = mutableListOf<Pair<Long, Boolean>>()

    /** Every [deleteMessages] call as the uuid list and the source token it carried, in call order. */
    val deleteMessagesCalls: List<DeleteMessagesCall>
        get() = deleteLog.value

    private val deleteLog = mutableStateFlow(emptyList<DeleteMessagesCall>())

    /** Every [clearUnreadCount] call as the contact and timestamp, in call order. */
    val clearUnreadCountCalls: List<Pair<String, Long>>
        get() = clearUnreadLog.value

    private val clearUnreadLog = mutableStateFlow(emptyList<Pair<String, Long>>())

    /** Every [clearUnreadCount] contact, in call order. */
    val clearedUnreadContacts = mutableListOf<String>()

    private val pinWritesState = mutableStateFlow<List<Boolean>>(emptyList())

    /** Every [setPinned] call as its pinned flag, in call order; a thread-safe snapshot. */
    val pinWrites: List<Boolean>
        get() = pinWritesState.value

    /** Every [markContactUnread] contact, in call order. */
    val markedUnreadContacts = mutableListOf<String>()

    init {
        registerResetAction {
            nextUuid = 1L
            savedPackets.clear()
            savePacketFailure = null
            claimQueuedPacketCalls.clear()
            rollbackEnroutePacketCalls.clear()
            applyOutgoingQueueStatusCalls.clear()
            sfppStatusUpdates.clear()
            sfppHashStatusUpdates.clear()
            clearedUnreadContacts.clear()
            translationWrites.clear()
            draftWriteLog.value = emptyList()
            lastReadLog.value = emptyList()
            pagedRequestLog.value = emptyList()
            showTranslatedWrites.clear()
            deleteLog.value = emptyList()
            clearUnreadLog.value = emptyList()
            markedUnreadContacts.clear()
            readAcknowledgmentLog.value = emptyList()
            reactions.value = emptyList()
            filteredBySenderUpdates.clear()
            insertedReactions.clear()
            updatedPackets.clear()
            findPacketsWithIdCalls.clear()
            findReactionsWithIdCalls.clear()
            updatedReactions.clear()
            waypointsOverride = null
            settings.value = emptyMap()
        }
    }

    /** Forgets the recorded [setDraft] calls. */
    fun clearDraftWrites() {
        draftWriteLog.value = emptyList()
    }

    /** Seeds a row under a chosen [id], so a test can name the identity a production call must carry. */
    fun seedPacket(
        id: PersistedPacketId,
        contactKey: String,
        packet: DataPacket,
        receivedTime: Long = packet.time,
        read: Boolean = true,
        filtered: Boolean = false,
    ) {
        nextUuid = maxOf(nextUuid, id.uuid + 1)
        rows.update { it + StoredPacket(id, contactKey, packet.copy(), receivedTime, read, filtered) }
    }

    /** The routing error stored on row [id], or null when there is no such row. */
    fun storedRoutingError(id: PersistedPacketId): Int? = rows.value.firstOrNull { it.id == id }?.routingError

    /** Seeds several rows in one update, so a collector sees them arrive together. */
    fun seedPackets(packets: List<Triple<PersistedPacketId, String, DataPacket>>) {
        packets.forEach { (id, _, _) -> nextUuid = maxOf(nextUuid, id.uuid + 1) }
        rows.update { current ->
            current +
                packets.map { (id, key, packet) -> StoredPacket(id, key, packet.copy(), packet.time, true, false) }
        }
    }

    /** Seeds a reaction row. */
    fun seedReaction(reaction: Reaction, myNodeNum: Int = 0) {
        reactions.update { it + StoredReaction(myNodeNum, reaction) }
    }

    /** Seeds the settings row for a conversation. */
    fun seedContactSettings(contactSettings: ContactSettings) {
        settings.update { it + (contactSettings.contactKey to contactSettings) }
    }

    private fun textRows() = rows.value.filter { it.packet.dataType == TEXT_PORT }

    private fun unreadRows(contact: String) = textRows().filter { it.contactKey == contact && !it.read && !it.filtered }

    private fun updateRow(id: PersistedPacketId, transform: (StoredPacket) -> StoredPacket) {
        rows.update { list -> list.map { if (it.id == id) transform(it) else it } }
    }

    private fun updateRowsWithId(packet: DataPacket, transform: (StoredPacket) -> StoredPacket) {
        rows.update { list ->
            list.map { row ->
                if (row.packet.matchesKey(packet)) transform(row) else row
            }
        }
    }

    private fun updateFirstRowWithKey(packet: DataPacket, transform: (StoredPacket) -> StoredPacket) {
        rows.update { list ->
            val index = list.indexOfFirst { it.packet.matchesKey(packet) }
            if (index < 0) list else list.toMutableList().also { it[index] = transform(it[index]) }
        }
    }

    private fun DataPacket.matchesKey(other: DataPacket) = id == other.id && from == other.from && to == other.to

    private fun outgoingCandidates(packet: MeshPacket): List<StoredPacket> {
        val portNum = packet.decoded?.portnum?.value
        return rows.value.filter {
            it.packet.id == packet.id &&
                it.packet.from.matchesNodeNum(packet.from, packet.from) &&
                it.packet.to.matchesNodeNum(packet.to, packet.from) &&
                (portNum == null || it.packet.dataType == portNum)
        }
    }

    private fun String?.matchesNodeNum(nodeNum: Int, localNodeNum: Int): Boolean =
        when (val address = NodeAddress.fromString(this)) {
            NodeAddress.Broadcast -> nodeNum == NodeAddress.NODENUM_BROADCAST
            NodeAddress.Local -> nodeNum == localNodeNum
            is NodeAddress.ByNum -> address.num == nodeNum
            is NodeAddress.ById -> false
        }

    private fun StoredPacket.toMessage(getNode: (String?) -> Node): Message {
        val node = getNode(packet.from)
        val fromLocal = node.user.id == NodeAddress.ID_LOCAL || (id.myNodeNum != 0 && node.num == id.myNodeNum)
        return toMessage(node, fromLocal)
    }

    private fun StoredPacket.toMessage(node: Node, fromLocal: Boolean) = Message(
        uuid = id.uuid,
        receivedTime = receivedTime,
        node = node,
        text = packet.text.orEmpty(),
        fromLocal = fromLocal,
        time = getShortDateTime(packet.time.takeIf { it > 0 } ?: receivedTime),
        meshTime = packet.time,
        read = read,
        status = packet.status,
        routingError = routingError,
        packetId = packet.id,
        emojis = reactions.value.filter { it.reaction.replyId == packet.id }.map { it.reaction },
        snr = packet.snr,
        rssi = packet.rssi,
        hopsAway = packet.hopsAway,
        replyId = packet.replyId,
        viaMqtt = packet.viaMqtt,
        relayNode = packet.relayNode,
        relays = packet.relays,
        filtered = filtered,
        transportMechanism = packet.transportMechanism,
        xeddsaSigned = packet.xeddsaSigned,
        channelKeyEncrypted =
        !fromLocal &&
            ContactKey(contactKey).channelOrNull == NodeAddress.PKC_CHANNEL_INDEX &&
            packet.channel != NodeAddress.PKC_CHANNEL_INDEX,
        ackProofStatus = packet.ackProofStatus,
        translatedText = translatedText,
        showTranslated = showTranslated,
    )

    override fun getWaypoints(): Flow<List<DataPacket>> = waypointsOverride
        ?: rows.map { list ->
            list.filter { it.packet.dataType == PortNum.WAYPOINT_APP.value }.map { it.packet.copy() }
        }

    override fun getContacts(): Flow<Map<String, DataPacket>> = rows.map { latestPerContact().toMap() }

    private fun latestPerContact(): List<Pair<String, DataPacket>> = textRows()
        .filterNot { it.filtered }
        .sortedByDescending { it.receivedTime }
        .distinctBy { it.contactKey }
        .map { it.contactKey to it.packet.copy() }

    override fun getContactsPaged(): Flow<PagingData<Pair<String, DataPacket>>> = rows.map {
        PagingData.from(latestPerContact())
    }

    override suspend fun getMessageCount(contact: String): Int = textRows().count { it.contactKey == contact }

    override suspend fun getUnreadCount(contact: String): Int = unreadRows(contact).size

    override suspend fun getUnreadCount(contact: String, source: DatabaseSource?): Int? {
        if (source != messageSourceState.value) return null
        return unreadRows(contact).size
    }

    override fun getUnreadCountFlow(contact: String): Flow<Int> = rows.map { unreadRows(contact).size }

    override fun getFirstUnreadMessageAnchor(contact: String): Flow<UnreadAnchor> =
        combine(rows, messageSourceState, pinnedAnchorSource) { _, published, pinned ->
            UnreadAnchor(pinned ?: published, unreadRows(contact).minByOrNull { it.receivedTime }?.id?.uuid)
        }

    override fun hasUnreadMessages(contact: String): Flow<Boolean> = rows.map { unreadRows(contact).isNotEmpty() }

    override fun getUnreadCountTotal(): Flow<Int> = rows.map { textRows().count { row -> !row.read && !row.filtered } }

    override suspend fun clearUnreadCount(contact: String, timestamp: Long) {
        clearUnreadLog.update { it + (contact to timestamp) }
        clearedUnreadContacts += contact
        rows.update { list ->
            list.map {
                val unread = it.packet.dataType == TEXT_PORT && it.contactKey == contact && !it.read && !it.filtered
                if (unread && it.receivedTime <= timestamp) it.copy(read = true) else it
            }
        }
    }

    override suspend fun clearAllUnreadCounts() {
        rows.update { list ->
            list.map { if (it.packet.dataType == TEXT_PORT && !it.filtered) it.copy(read = true) else it }
        }
    }

    override suspend fun updateLastReadMessage(contact: String, messageUuid: Long, lastReadTimestamp: Long) {
        lastReadLog.update { it + Triple(contact, messageUuid, lastReadTimestamp) }
        val current = settings.value[contact]
        val newer = current?.lastReadMessageTimestamp.let { it == null || it < lastReadTimestamp }
        if (newer) {
            updateSettings(contact) {
                it.copy(lastReadMessageUuid = messageUuid, lastReadMessageTimestamp = lastReadTimestamp)
            }
        }
    }

    override suspend fun getQueuedPackets(): List<PersistedPacket> =
        rows.value.filter { it.packet.status == MessageStatus.QUEUED }.map { it.persisted }

    override suspend fun getEnroutePackets(): List<PersistedPacket> =
        rows.value.filter { it.packet.status == MessageStatus.ENROUTE }.map { it.persisted }

    override suspend fun getEnrouteReactions(): List<PersistedReaction> = reactions.value
        .filter { it.reaction.status == MessageStatus.ENROUTE }
        .map { PersistedReaction(it.id, it.reaction) }

    override suspend fun timeOutEnroutePacket(id: PersistedPacketId, packetId: Int, routingError: Int): Boolean {
        val row = rows.value.firstOrNull { it.id == id }
        if (row?.packet?.status != MessageStatus.ENROUTE || row.packet.id != packetId) return false
        updateRow(id) { it.copy(packet = it.packet.copy(status = MessageStatus.ERROR), routingError = routingError) }
        return true
    }

    override suspend fun timeOutEnrouteReaction(id: PersistedReactionId, packetId: Int, routingError: Int): Boolean {
        val row = reactions.value.firstOrNull { it.id == id }
        if (row?.reaction?.status != MessageStatus.ENROUTE || row.reaction.packetId != packetId) return false
        reactions.update { list ->
            list.map {
                if (it.id == id) {
                    it.copy(reaction = it.reaction.copy(status = MessageStatus.ERROR, routingError = routingError))
                } else {
                    it
                }
            }
        }
        return true
    }

    override suspend fun savePacket(
        myNodeNum: Int,
        contactKey: String,
        packet: DataPacket,
        receivedTime: Long,
        read: Boolean,
        filtered: Boolean,
    ): PersistedPacketId {
        savePacketFailure?.let { throw it }
        val id = PersistedPacketId(myNodeNum, nextUuid++)
        val row = StoredPacket(id, contactKey, packet.copy(), receivedTime, read, filtered)
        savedPackets += row
        rows.update { it + row }
        return id
    }

    override fun getMessagesFrom(
        contact: String,
        limit: Int?,
        includeFiltered: Boolean,
        getNode: suspend (String?) -> Node,
    ): Flow<List<Message>> = combine(rows, reactions) { _, _ ->
        // Every mapped row names the database this emission was mapped from, decorated reply parents included, like
        // the real repository's generations do.
        val source = messageSourceState.value
        val matching =
            textRows()
                .filter { it.contactKey == contact && (includeFiltered || !it.filtered) }
                .sortedByDescending { it.receivedTime }
                .let { if (limit != null) it.take(limit) else it }
        matching.map { row ->
            val node = getNode(row.packet.from)
            val fromLocal =
                node.user.id == NodeAddress.ID_LOCAL || (row.id.myNodeNum != 0 && node.num == row.id.myNodeNum)
            val message = row.toMessage(node, fromLocal).stampedWith(source)
            val parent =
                row.packet.replyId
                    ?.takeIf { it != 0 }
                    ?.let { replyId ->
                        rows.value.singleOrNull { it.contactKey == contact && it.packet.id == replyId }
                    }
            if (parent == null) {
                message
            } else {
                val parentNode = getNode(parent.packet.from)
                val parentLocal =
                    parentNode.user.id == NodeAddress.ID_LOCAL ||
                        (parent.id.myNodeNum != 0 && parentNode.num == parent.id.myNodeNum)
                message.copy(originalMessage = parent.toMessage(parentNode, parentLocal).stampedWith(source))
            }
        }
    }

    override fun getMessagesFromPaged(contact: String, getNode: suspend (String?) -> Node): Flow<PagingData<Message>> =
        messageSourceState.flatMapLatest { source ->
            getMessagesFrom(contact, getNode = getNode).map { rows ->
                PagingData.from(rows.map { it.stampedWith(source) })
            }
        }

    override fun getMessagesFromPaged(
        contactKey: String,
        showFiltered: Boolean,
        getNode: suspend (String?) -> Node,
    ): Flow<PagingData<Message>> {
        pagedRequestLog.update { it + (contactKey to showFiltered) }
        return combine(
            getContactSettings().map { settings ->
                showFiltered || (settings[contactKey]?.filteringDisabled ?: false)
            },
            messageSourceState,
        ) { includeFiltered, source ->
            includeFiltered to source
        }
            .distinctUntilChanged()
            .flatMapLatest { (includeFiltered, source) ->
                getMessagesFrom(contactKey, includeFiltered = includeFiltered, getNode = getNode).map { rows ->
                    PagingData.from(rows.map { it.stampedWith(source) })
                }
            }
    }

    private fun Message.stampedWith(source: DatabaseSource): Message =
        copy(source = source, originalMessage = originalMessage?.copy(source = source))

    override suspend fun updateMessageStatus(d: DataPacket, m: MessageStatus) {
        updateFirstRowWithKey(d) { it.copy(packet = d.copy(status = m)) }
    }

    override suspend fun updateMessageStatus(id: PersistedPacketId, status: MessageStatus) {
        updateRow(id) { it.copy(packet = it.packet.copy(status = status)) }
    }

    override suspend fun claimQueuedPacket(id: PersistedPacketId): PersistedPacket? {
        claimQueuedPacketCalls += id
        val row = rows.value.firstOrNull { it.id == id }?.takeUnless { ContactKey(it.contactKey).isRetired }
        if (row?.packet?.status == MessageStatus.QUEUED) {
            updateRow(id) { it.copy(packet = it.packet.copy(status = MessageStatus.ENROUTE)) }
        }
        return row?.persisted?.copy(source = messageSourceState.value)
    }

    override suspend fun claimQueuedPacketByPacketIdIfUnique(packetId: Int): PersistedPacket? {
        val row =
            rows.value
                .singleOrNull { it.packet.id == packetId }
                ?.takeUnless {
                    ContactKey(it.contactKey).isRetired
                }
        if (row?.packet?.status == MessageStatus.QUEUED) {
            updateRow(row.id) { it.copy(packet = it.packet.copy(status = MessageStatus.ENROUTE)) }
        }
        return row?.persisted?.copy(source = messageSourceState.value)
    }

    override suspend fun rollbackEnroutePacket(id: PersistedPacketId): Boolean {
        rollbackEnroutePacketCalls += id
        val canRollback = rows.value.firstOrNull { it.id == id }?.packet?.status == MessageStatus.ENROUTE
        if (canRollback) updateRow(id) { it.copy(packet = it.packet.copy(status = MessageStatus.QUEUED)) }
        return canRollback
    }

    override suspend fun updateOutgoingMessageStatus(packet: MeshPacket, status: MessageStatus): PersistedPacketId? {
        val matches = outgoingCandidates(packet)
        val alreadyAtStatus = matches.filter { it.packet.status == status }
        val match =
            when {
                alreadyAtStatus.size == 1 -> alreadyAtStatus.single()
                alreadyAtStatus.isNotEmpty() -> null
                else -> matches.singleOrNull()
            } ?: return null
        if (match.packet.status != status) updateRow(match.id) { it.copy(packet = it.packet.copy(status = status)) }
        return match.id
    }

    override suspend fun resolveOutgoingPacket(packet: MeshPacket): PersistedPacket? =
        outgoingCandidates(packet).singleOrNull()?.persisted

    override suspend fun applyOutgoingQueueStatus(
        packet: MeshPacket,
        status: MessageStatus,
        routingError: Int?,
    ): PersistedPacket? {
        applyOutgoingQueueStatusCalls += packet to status
        val match = outgoingCandidates(packet).singleOrNull() ?: return null
        if (shouldApplyOutgoingQueueStatus(match.packet.status, status)) {
            updateRow(match.id) {
                it.copy(packet = it.packet.copy(status = status), routingError = routingError ?: it.routingError)
            }
        }
        return match.persisted
    }

    override suspend fun applyOutgoingReactionQueueStatus(
        packetId: Int,
        status: MessageStatus,
        routingError: Int?,
    ): PersistedReaction? {
        val match =
            reactions.value
                .filter { it.reaction.packetId == packetId }
                .singleOrNull { it.reaction.status != MessageStatus.RECEIVED } ?: return null
        if (shouldApplyOutgoingQueueStatus(match.reaction.status, status)) {
            reactions.update { list ->
                list.map {
                    if (it.id != match.id) return@map it
                    val reaction = it.reaction
                    it.copy(
                        reaction = reaction.copy(status = status, routingError = routingError ?: reaction.routingError),
                    )
                }
            }
        }
        return PersistedReaction(match.id, match.reaction)
    }

    override suspend fun updateMessageId(d: DataPacket, id: Int) {
        updateFirstRowWithKey(d) { it.copy(packet = d.copy(id = id)) }
    }

    override suspend fun setMessageTranslation(uuid: Long, translatedText: String, source: DatabaseSource?) {
        // Like the real repository, the write is admitted only against the published token.
        if (source != messageSourceState.value) return
        translationWrites += uuid to translatedText
        rows.update { list ->
            list.map {
                if (it.id.uuid == uuid) it.copy(translatedText = translatedText, showTranslated = true) else it
            }
        }
    }

    override suspend fun setShowTranslated(uuid: Long, showTranslated: Boolean, source: DatabaseSource?) {
        if (source != messageSourceState.value) return
        showTranslatedWrites += uuid to showTranslated
        rows.update { list -> list.map { if (it.id.uuid == uuid) it.copy(showTranslated = showTranslated) else it } }
    }

    /** Every [markConversationRead] call with the response it returned, in arrival order. */
    val readAcknowledgments: List<ReadAcknowledgment>
        get() = readAcknowledgmentLog.value

    private val readAcknowledgmentLog = mutableStateFlow(emptyList<ReadAcknowledgment>())
    private val readAckMutex = Mutex()

    /**
     * A scripted barrier that runs inside an admitted [markConversationRead] just before it returns, so a test can move
     * the active database into the suspension window between the acknowledgment and the decisions taken after it —
     * deterministically, with no timing.
     */
    var onReadAcknowledgmentAdmitted: (suspend () -> Unit)? = null

    override suspend fun markConversationRead(
        contact: String,
        messageUuid: Long,
        lastReadTimestamp: Long,
        source: DatabaseSource?,
    ): Boolean = readAckMutex.withLock {
        val admitted = markConversationReadInternal(contact, messageUuid, lastReadTimestamp, source)
        val record = ReadAcknowledgment(contact, messageUuid, lastReadTimestamp, source, admitted)
        readAcknowledgmentLog.update { it + record }
        admitted
    }

    private suspend fun markConversationReadInternal(
        contact: String,
        messageUuid: Long,
        lastReadTimestamp: Long,
        source: DatabaseSource?,
    ): Boolean {
        // Like the real repository: true is reserved for an acknowledgment that advanced the watermark.
        val advancing =
            source == messageSourceState.value &&
                lastReadTimestamp > (settings.value[contact]?.lastReadMessageTimestamp ?: Long.MIN_VALUE)
        if (!advancing) return false
        clearUnreadCount(contact, lastReadTimestamp)
        updateLastReadMessage(contact, messageUuid, lastReadTimestamp)
        onReadAcknowledgmentAdmitted?.invoke()
        return true
    }

    /**
     * The token standing in for the active database. Like the real repository, [deleteMessages] admits only this one; a
     * null or superseded token deletes nothing.
     */
    private val messageSourceState = mutableStateFlow(DatabaseSource())

    override val currentMessageSource: Flow<DatabaseSource> = messageSourceState

    /** Simulates the active database moving: the previous token stops being admitted. */
    fun publishMessageSource(source: DatabaseSource) {
        messageSourceState.value = source
    }

    /**
     * The token the unread anchor is tagged with. Defaults to null, so the anchor follows the published source like the
     * real repository's re-resolved flow; a test pins it to hold an anchor that still carries a superseded database's
     * tag after the published token has moved.
     */
    private val pinnedAnchorSource = mutableStateFlow<DatabaseSource?>(null)

    /** Pins or releases the unread anchor's token, simulating an emission that lags a database switch. */
    fun pinUnreadAnchorSource(source: DatabaseSource?) {
        pinnedAnchorSource.value = source
    }

    override suspend fun deleteMessages(uuidList: List<Long>, source: DatabaseSource?) {
        deleteLog.update { it + DeleteMessagesCall(uuidList, source) }
        if (source != messageSourceState.value) return
        val doomed = rows.value.filter { it.id.uuid in uuidList }.map { it.packet.id }.toSet()
        reactions.update { list -> list.filterNot { it.reaction.replyId in doomed } }
        rows.update { list -> list.filterNot { it.id.uuid in uuidList } }
    }

    override suspend fun resendMessage(
        uuid: Long,
        packetId: Int,
        source: DatabaseSource?,
        enqueue: suspend (PersistedPacketId) -> Unit,
    ): PersistedPacketId? {
        val original =
            rows.value.firstOrNull { it.id.uuid == uuid }?.takeIf { source == messageSourceState.value } ?: return null
        updateRow(original.id) {
            it.copy(
                packet = it.packet.copy(id = packetId, status = MessageStatus.QUEUED),
                routingError = -1,
            )
        }
        var enqueued = false
        try {
            enqueue(original.id)
            enqueued = true
        } finally {
            if (!enqueued) updateRow(original.id) { original }
        }
        return original.id
    }

    override suspend fun deleteContacts(contactList: List<String>) {
        val doomed = rows.value.filter { it.contactKey in contactList }
        reactions.update { list -> list.filterNot { r -> doomed.any { it.packet.id == r.reaction.replyId } } }
        rows.update { list -> list.filterNot { it.contactKey in contactList } }
        settings.update { it - contactList.toSet() }
    }

    override suspend fun deleteWaypoint(id: Int) {
        val uuids =
            rows.value
                .filter { it.packet.dataType == PortNum.WAYPOINT_APP.value && it.packet.waypoint?.id == id }
                .map { it.id.uuid }
        deleteMessages(uuids, messageSourceState.value)
    }

    override fun getContactSettings(): Flow<Map<String, ContactSettings>> = settings.map { map ->
        map.mapValues { it.value.withCurrentMute() }
    }

    override suspend fun getContactSettings(contact: String): ContactSettings =
        (settings.value[contact] ?: ContactSettings(contact)).withCurrentMute()

    private fun ContactSettings.withCurrentMute() = copy(isMuted = nowMillis <= muteUntil)

    private fun updateSettings(contact: String, transform: (ContactSettings) -> ContactSettings) {
        settings.update { it + (contact to transform(it[contact] ?: ContactSettings(contact))) }
    }

    override suspend fun setMuteUntil(contacts: List<String>, until: Long) {
        val absolute =
            when (until) {
                Long.MAX_VALUE -> Long.MAX_VALUE
                0L -> 0L
                else -> nowMillis + until
            }
        contacts.forEach { updateSettings(it) { s -> s.copy(muteUntil = absolute) } }
    }

    override fun getFilteredCountFlow(contactKey: String): Flow<Int> = rows.map { filteredCount(contactKey) }

    override suspend fun getFilteredCount(contactKey: String): Int = filteredCount(contactKey)

    private fun filteredCount(contactKey: String) = textRows().count { it.contactKey == contactKey && it.filtered }

    override suspend fun setContactFilteringDisabled(contactKey: String, disabled: Boolean) {
        updateSettings(contactKey) { it.copy(filteringDisabled = disabled) }
    }

    override suspend fun setDraft(contactKey: String, draft: String) {
        updateSettings(contactKey) { it.copy(draft = draft) }
        draftWriteLog.update { it + (contactKey to draft) }
    }

    override suspend fun getDraft(contactKey: String): String = settings.value[contactKey]?.draft.orEmpty()

    override suspend fun setPinned(contactKeys: List<String>, pinned: Boolean) {
        pinWritesState.update { it + pinned }
        contactKeys.forEach { updateSettings(it) { s -> s.copy(pinned = pinned) } }
    }

    override suspend fun markContactUnread(contactKey: String) {
        markedUnreadContacts += contactKey
        val newest =
            textRows().filter { it.contactKey == contactKey && !it.filtered }.maxByOrNull { it.receivedTime } ?: return
        updateRow(newest.id) { it.copy(read = false) }
        updateSettings(contactKey) { it.copy(lastReadMessageUuid = null, lastReadMessageTimestamp = null) }
    }

    override suspend fun clearPacketDB() {
        rows.value = emptyList()
        reactions.value = emptyList()
        settings.value = emptyMap()
    }

    /** Every [updateFilteredBySender] call as the sender and flag, in call order. */
    val filteredBySenderUpdates = mutableListOf<Pair<String, Boolean>>()

    /** Every [insertReaction] call as the reaction and node number, in call order. */
    val insertedReactions = mutableListOf<Pair<Reaction, Int>>()

    override suspend fun updateFilteredBySender(senderId: String, filtered: Boolean) {
        filteredBySenderUpdates += senderId to filtered
        rows.update { list -> list.map { if (it.packet.from == senderId) it.copy(filtered = filtered) else it } }
    }

    override suspend fun getPacketByPacketId(packetId: Int): DataPacket? =
        rows.value.firstOrNull { it.packet.id == packetId }?.packet?.copy()

    override suspend fun getPacketByPacketIdIfUnique(packetId: Int): DataPacket? =
        rows.value.singleOrNull { it.packet.id == packetId }?.packet?.copy()

    override suspend fun getPacketByPersistedId(id: PersistedPacketId): DataPacket? =
        rows.value.firstOrNull { it.id == id }?.packet?.copy()

    override suspend fun getPacketById(id: Int): DataPacket? =
        rows.value.firstOrNull { it.id.uuid == id.toLong() }?.packet?.copy()

    override suspend fun insert(
        packet: DataPacket,
        myNodeNum: Int,
        contactKey: String,
        receivedTime: Long,
        read: Boolean,
        filtered: Boolean,
    ) {
        savePacket(myNodeNum, contactKey, packet, receivedTime, read, filtered)
    }

    /** Every [update] call as the packet and routing error, in call order. */
    val updatedPackets = mutableListOf<Pair<DataPacket, Int>>()

    /** Every [updateReaction] call, in call order. */
    val updatedReactions = mutableListOf<Reaction>()

    /** Replaces what [getWaypoints] emits when set, e.g. a flow that completes without a value. */
    var waypointsOverride: Flow<List<DataPacket>>? = null

    override suspend fun update(packet: DataPacket, routingError: Int) {
        updatedPackets += packet to routingError
        updateRowsWithId(packet) {
            it.copy(packet = packet.copy(), routingError = if (routingError >= 0) routingError else it.routingError)
        }
    }

    override suspend fun insertReaction(reaction: Reaction, myNodeNum: Int) {
        insertedReactions += reaction to myNodeNum
        val stored = StoredReaction(myNodeNum, reaction)
        reactions.update { list -> list.filterNot { it.id == stored.id } + stored }
    }

    override suspend fun activeSource(): DatabaseSource = messageSourceState.value

    override suspend fun insertLocalReaction(reaction: Reaction, myNodeNum: Int, source: DatabaseSource?) {
        // Like the real repository: admitted only under the active token.
        if (source != messageSourceState.value) return
        insertReaction(reaction, myNodeNum)
    }

    override suspend fun updateReaction(reaction: Reaction) {
        updatedReactions += reaction
        reactions.update { list ->
            list.map {
                val sameKey =
                    it.reaction.packetId == reaction.packetId &&
                        it.reaction.user.id == reaction.user.id &&
                        it.reaction.emoji == reaction.emoji &&
                        it.reaction.replyId == reaction.replyId
                if (sameKey) it.copy(reaction = reaction) else it
            }
        }
    }

    override suspend fun getReactionByPacketId(packetId: Int): Reaction? =
        reactions.value.firstOrNull { it.reaction.packetId == packetId }?.reaction

    /** Every [findPacketsWithId] packet id, in call order. */
    val findPacketsWithIdCalls = mutableListOf<Int>()

    /** Every [findReactionsWithId] packet id, in call order. */
    val findReactionsWithIdCalls = mutableListOf<Int>()

    /** Runs at the start of every [findPacketsWithId], to hold one lookup up. */
    var onFindPacketsWithId: suspend (Int) -> Unit = {}

    override suspend fun findPacketsWithId(packetId: Int): List<DataPacket> {
        findPacketsWithIdCalls += packetId
        onFindPacketsWithId(packetId)
        return rows.value.filter { it.packet.id == packetId }.map { it.packet.copy() }
    }

    override suspend fun findReactionsWithId(packetId: Int): List<Reaction> {
        findReactionsWithIdCalls += packetId
        return reactions.value.filter { it.reaction.packetId == packetId }.map { it.reaction }
    }

    override suspend fun updateSFPPStatus(
        packetId: Int,
        from: Int,
        to: Int,
        hash: ByteArray,
        status: MessageStatus,
        rxTime: Long,
        myNodeNum: Int?,
    ) {
        sfppStatusUpdates += SfppStatusUpdate(packetId, from, to, hash.toList(), status, rxTime, myNodeNum)
    }

    override suspend fun updateSFPPStatusByHash(hash: ByteArray, status: MessageStatus, rxTime: Long) {
        sfppHashStatusUpdates += SfppHashStatusUpdate(hash.toList(), status, rxTime)
    }

    override fun searchMessages(query: String, contactKey: String?, getNode: (String?) -> Node): Flow<List<Message>> {
        if (query.isBlank()) return flowOf(emptyList())
        return combine(rows, reactions, messageSourceState) { _, _, source ->
            textRows()
                .filter { (contactKey == null || it.contactKey == contactKey) }
                .filter { it.packet.text.orEmpty().contains(query.trim(), ignoreCase = true) }
                .map { it.toMessage(getNode).copy(source = source) }
        }
    }

    private companion object {
        const val TEXT_PORT = 1
    }
}

/** One recorded [PacketRepository.markConversationRead] call and whether it was applied. */
data class ReadAcknowledgment(
    val contact: String,
    val messageUuid: Long,
    val lastReadTimestamp: Long,
    val source: DatabaseSource?,
    val applied: Boolean,
)

/** One recorded [PacketRepository.deleteMessages] call. */
data class DeleteMessagesCall(val uuidList: List<Long>, val source: DatabaseSource?)
