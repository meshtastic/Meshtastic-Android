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
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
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
import org.meshtastic.core.model.DraftClear
import org.meshtastic.core.model.Message
import org.meshtastic.core.model.MessageStatus
import org.meshtastic.core.model.Node
import org.meshtastic.core.model.NodeAddress
import org.meshtastic.core.model.Reaction
import org.meshtastic.core.model.util.getShortDateTime
import org.meshtastic.core.repository.DatabaseOwner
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
@Suppress("TooManyFunctions", "LongParameterList", "LargeClass")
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

    /** Every [claimQueuedPacketByPacketIdIfUnique] packet id, in call order. */
    val claimQueuedPacketByPacketIdCalls = mutableListOf<Int>()

    /** Every [rollbackEnroutePacket] id, in call order. */
    val rollbackEnroutePacketCalls = mutableListOf<PersistedPacketId>()

    /** The generation token each [rollbackEnroutePacket] carried, aligned with [rollbackEnroutePacketCalls]. */
    val rollbackEnroutePacketSources = mutableListOf<DatabaseSource?>()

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

    /** Every [setDraft] call with the source it carried and whether the active database admitted it. */
    val draftWrites: List<DraftWrite>
        get() = draftWriteLog.value

    private val draftWriteLog = mutableStateFlow(emptyList<DraftWrite>())

    /** Every [updateLastReadMessage] call as the contact, message uuid and timestamp, in call order. */
    val lastReadUpdates: List<Triple<String, Long, Long>>
        get() = lastReadLog.value

    /** One recorded [PacketRepository.setDraft] call, with the source it carried and whether it was admitted. */
    data class DraftWrite(val contactKey: String, val draft: String, val source: DatabaseSource?, val applied: Boolean)

    /** Every [saveQueuedPacketAdmitted] call as the contact, captured source and draft-clear text, in order. */
    val admittedSaves: List<AdmittedSave>
        get() = admittedSaveLog.value

    private val admittedSaveLog = mutableStateFlow(emptyList<AdmittedSave>())

    /** One recorded [PacketRepository.saveQueuedPacketAdmitted] call, including a null (absent) draft clear. */
    data class AdmittedSave(
        val contactKey: String,
        val source: DatabaseSource,
        val clearDraftMatching: String?,
        val priorStoredDraft: String? = null,
    )

    /** Every [getDraft] request as the contact key and captured source token, in call order. */
    val draftReadRequests: List<DraftReadRequest>
        get() = draftReadRequestLog.value

    private val draftReadRequestLog = mutableStateFlow(emptyList<DraftReadRequest>())

    /** One recorded [PacketRepository.getDraft] request, before any scripted hold. */
    data class DraftReadRequest(val contactKey: String, val source: DatabaseSource?)

    /**
     * The stored drafts this fake admitted, keyed first by the opaque same-storage key of the source the write was
     * admitted under, so tests can hold two databases' drafts for the same contact key at once while a reopened pool
     * over the same storage sees the draft of its predecessor.
     */
    private val draftsByStorage = mutableMapOf<String, MutableMap<String, String>>()

    /**
     * When set, every [getDraft] captures its result and then suspends on it: a scripted window in which a test can
     * move the active database or write newer text under a load that is still in flight, while the released read still
     * returns the value captured before the hold. The held read records its captured value and publishing coroutine in
     * [heldDraftRead] before [startedDraftReads] advances.
     */
    var holdDraftReads: CompletableDeferred<Unit>? = null

    private val draftReadStartCount = mutableStateFlow(0)

    /** Number of [getDraft] reads that reached the scripted hold, so a test can await a read being in flight. */
    val startedDraftReads: Int
        get() = draftReadStartCount.value

    private val draftReadCount = mutableStateFlow(0)

    /** Number of [getDraft] reads that passed the scripted hold, so a test can await a held read's completion. */
    val completedDraftReads: Int
        get() = draftReadCount.value

    /**
     * The value captured by the most recent scripted held [getDraft] and the coroutine that resumes after the read to
     * publish its result: the parent of the `withContext` IO child that runs [getDraft] itself.
     */
    data class HeldDraftRead(val value: String?, val job: Job?)

    private val heldDraftReadState = mutableStateFlow<HeldDraftRead?>(null)

    /**
     * The captured value and publishing coroutine of the scripted held read, recorded before [startedDraftReads]
     * advances so observing the start gate implies both are current. Null until a read enters an uncompleted
     * [holdDraftReads].
     */
    val heldDraftRead: HeldDraftRead?
        get() = heldDraftReadState.value

    /**
     * When set, every [setDraft] suspends on it before writing: a scripted window in which a test can hold an outgoing
     * contact's handoff flush against a newer edit or a new contact load.
     */
    var holdDraftWrites: CompletableDeferred<Unit>? = null

    /**
     * A scripted barrier that runs inside an admitted queued save after its transaction entry won insert admission and
     * before it writes the row or resolves the draft clear, so a test can hold an actual admitted transaction while its
     * caller unwinds or edits the composer.
     */
    var onAdmittedSave: (suspend () -> Unit)? = null

    private val draftWriteStartCount = mutableStateFlow(0)

    /** Number of [setDraft] calls that reached the scripted hold, so a test can await a write being in flight. */
    val startedDraftWrites: Int
        get() = draftWriteStartCount.value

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
            holdDraftReads = null
            draftReadStartCount.value = 0
            draftReadCount.value = 0
            heldDraftReadState.value = null
            holdDraftWrites = null
            draftWriteStartCount.value = 0
            onAdmittedSave = null
            onDraftWriteAdmitted = null
            onReadAcknowledgmentAdmitted = null
            claimQueuedPacketCalls.clear()
            claimQueuedPacketByPacketIdCalls.clear()
            rollbackEnroutePacketCalls.clear()
            rollbackEnroutePacketSources.clear()
            applyOutgoingQueueStatusCalls.clear()
            sfppStatusUpdates.clear()
            sfppHashStatusUpdates.clear()
            clearedUnreadContacts.clear()
            translationWrites.clear()
            draftWriteLog.value = emptyList()
            admittedSaveLog.value = emptyList()
            draftReadRequestLog.value = emptyList()
            draftsByStorage.clear()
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
            storageOwners.clear()
            nextOwner = 1
            queuedSendOwners.value = emptyMap()
            queuedSendMeshOwners.value = emptyMap()
            queuedSendRecoveries.value = emptyMap()
            activeClaims.clear()
            nextRecoverySequence = 0L
            nextAttemptToken = 1L
            onResendMessageCommitted = {}
        }
    }

    /** Forgets the recorded [setDraft] calls. */
    fun clearDraftWrites() {
        draftWriteLog.value = emptyList()
    }

    /** Seeds the stored draft for [contactKey] under [source] without recording a [setDraft] call. */
    fun seedDraft(contactKey: String, draft: String, source: DatabaseSource = messageSourceState.value) {
        draftsByStorage.getOrPut(source.sameStorageKey) { mutableMapOf() }[contactKey] = draft
        if (source == messageSourceState.value) updateSettings(contactKey) { it.copy(draft = draft) }
    }

    /**
     * Reads the stored draft [contactKey] holds under [source], whatever source is published: a test can observe a
     * storage it does not currently publish, which the source-guarded [getDraft] never returns.
     */
    fun storedDraft(contactKey: String, source: DatabaseSource): String? =
        draftsByStorage[source.sameStorageKey]?.get(contactKey)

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

    /**
     * Replaces the stored payload of row [id] in place for a resend scenario, leaving its row identity, status and
     * queued ownership untouched.
     */
    fun replaceQueuedPacketContent(id: PersistedPacketId, packet: DataPacket) {
        updateRow(id) { stored -> stored.copy(packet = packet.copy(status = stored.packet.status)) }
    }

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

    /** Seeds the settings row for a conversation, including its draft under the active source. */
    fun seedContactSettings(contactSettings: ContactSettings) {
        settings.update { it + (contactSettings.contactKey to contactSettings) }
        val storageKey = messageSourceState.value.sameStorageKey
        draftsByStorage.getOrPut(storageKey) { mutableMapOf() }[contactSettings.contactKey] = contactSettings.draft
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

    private sealed interface FakeQueuedRecoveryOutcome {
        data object Requeue : FakeQueuedRecoveryOutcome

        data object Fail : FakeQueuedRecoveryOutcome
    }

    private data class FakeQueuedRecoveryKey(
        val id: PersistedPacketId,
        val owner: DatabaseOwner,
        val attemptPacketId: Int,
        val attemptToken: Long,
    )

    private data class FakePendingRecovery(val sequence: Long, val outcome: FakeQueuedRecoveryOutcome)

    private data class FakeRowOwner(val owner: DatabaseOwner, val packetId: Int)

    private data class FakeMeshOwner(val owner: DatabaseOwner, val rowId: PersistedPacketId)

    private data class FakeActiveClaimKey(val id: PersistedPacketId, val owner: DatabaseOwner)

    private data class FakeActiveClaim(val owner: DatabaseOwner, val packetId: Int, val token: Long)

    private enum class FakeRecoveryWait {
        Waiting,
        Ready,
        Settled,
    }

    private val storageOwners = mutableMapOf<String, DatabaseOwner>()
    private var nextOwner = 1
    private val queuedSendOwners = mutableStateFlow(emptyMap<PersistedPacketId, FakeRowOwner>())
    private val queuedSendMeshOwners = mutableStateFlow(emptyMap<Int, FakeMeshOwner>())
    private val queuedSendRecoveries = mutableStateFlow(emptyMap<FakeQueuedRecoveryKey, FakePendingRecovery>())
    private val activeClaims = mutableMapOf<FakeActiveClaimKey, FakeActiveClaim>()
    private var nextRecoverySequence = 0L
    private var nextAttemptToken = 1L

    private fun currentQueuedOwner(): DatabaseOwner =
        storageOwners.getOrPut(messageSourceState.value.sameStorageKey) { DatabaseOwner("fake-${nextOwner++}") }

    private fun activeMatches(key: FakeQueuedRecoveryKey): Boolean {
        val active = activeClaims[FakeActiveClaimKey(key.id, key.owner)] ?: return false
        return active.owner == key.owner && active.packetId == key.attemptPacketId && active.token == key.attemptToken
    }

    private fun pendingRecoveryFor(
        id: PersistedPacketId,
        owner: DatabaseOwner,
    ): Pair<FakeQueuedRecoveryKey, FakePendingRecovery>? = queuedSendRecoveries.value.entries
        .filter { (key, _) -> key.id == id && key.owner == owner && activeMatches(key) }
        .maxByOrNull { it.value.sequence }
        ?.let { it.key to it.value }

    private fun hasPendingForOwnerToken(id: PersistedPacketId?, packetId: Int?, ownerToken: String): Boolean =
        queuedSendRecoveries.value.keys.any { key ->
            val matchesRow = if (id != null) key.id == id else packetId != null && key.attemptPacketId == packetId
            matchesRow && key.owner.opaqueToken() == ownerToken && activeMatches(key)
        }

    private fun isCurrentAttempt(claim: QueuedClaim.Claimed): Boolean {
        val active = activeClaims[FakeActiveClaimKey(claim.id, claim.owner)] ?: return false
        return active.owner == claim.owner &&
            active.packetId == claim.packet.id &&
            active.token == claim.attemptToken &&
            claim.attemptToken != 0L
    }

    private fun acceptFakeClaim(id: PersistedPacketId, owner: DatabaseOwner, packetId: Int): Long {
        retireFakeAttemptOwnership(id, packetId, owner)
        val token = nextAttemptToken++
        activeClaims[FakeActiveClaimKey(id, owner)] = FakeActiveClaim(owner, packetId, token)
        queuedSendRecoveries.update { recoveries ->
            recoveries.filterNot { (key, _) -> key.id == id && key.owner == owner }
        }
        return token
    }

    @Suppress("ReturnCount") // Guard rejects mismatched attempts before clearing state.
    private fun settleFakeClaim(
        id: PersistedPacketId,
        owner: DatabaseOwner,
        packetId: Int,
        attemptToken: Long,
        clearRecoveries: Boolean = true,
    ): Boolean {
        val claimKey = FakeActiveClaimKey(id, owner)
        val active = activeClaims[claimKey] ?: return false
        if (
            active.owner != owner || active.packetId != packetId || attemptToken == 0L || active.token != attemptToken
        ) {
            return false
        }
        activeClaims.remove(claimKey)
        if (clearRecoveries) {
            queuedSendRecoveries.update { recoveries ->
                recoveries.filterNot { (key, _) -> key.id == id && key.owner == owner }
            }
        }
        return true
    }

    private fun clearClaimState(id: PersistedPacketId, owner: DatabaseOwner): Boolean {
        val claimKey = FakeActiveClaimKey(id, owner)
        val active = activeClaims[claimKey]
        val cleared = active?.owner == owner
        if (cleared) activeClaims.remove(claimKey)
        queuedSendRecoveries.update { recoveries ->
            recoveries.filterNot { (key, _) -> key.id == id && key.owner == owner }
        }
        return cleared
    }

    private fun clearAttemptClaimState(
        id: PersistedPacketId,
        owner: DatabaseOwner,
        attemptPacketId: Int,
        attemptToken: Long,
    ): Boolean {
        val claimKey = FakeActiveClaimKey(id, owner)
        val active = activeClaims[claimKey]
        val matches =
            active != null &&
                active.owner == owner &&
                active.packetId == attemptPacketId &&
                attemptToken != 0L &&
                active.token == attemptToken
        if (matches) activeClaims.remove(claimKey)
        queuedSendRecoveries.update { recoveries ->
            recoveries.filterNot { (key, _) ->
                key.id == id &&
                    key.owner == owner &&
                    key.attemptPacketId == attemptPacketId &&
                    key.attemptToken == attemptToken
            }
        }
        return matches
    }

    private fun forgetOwnedRows(rowIds: Set<PersistedPacketId>?) {
        val owner = currentQueuedOwner()
        queuedSendOwners.update { owners ->
            owners.filterNot { (id, binding) ->
                binding.owner == owner && (rowIds == null || id in rowIds)
            }
        }
        queuedSendMeshOwners.update { owners ->
            owners.filterNot { (_, binding) ->
                binding.owner == owner && (rowIds == null || binding.rowId in rowIds)
            }
        }
        queuedSendRecoveries.update { recoveries ->
            recoveries.filterNot { (key, _) ->
                key.owner == owner && (rowIds == null || key.id in rowIds)
            }
        }
        activeClaims.entries.removeAll { (claimKey, active) ->
            active.owner == owner && (rowIds == null || claimKey.id in rowIds)
        }
    }

    private fun recordPendingRecovery(key: FakeQueuedRecoveryKey, outcome: FakeQueuedRecoveryOutcome): Boolean {
        if (!activeMatches(key)) return false
        queuedSendRecoveries.update { recoveries ->
            if (recoveries[key]?.outcome == outcome) {
                recoveries
            } else {
                recoveries + (key to FakePendingRecovery(sequence = nextRecoverySequence++, outcome = outcome))
            }
        }
        retireFakeAttemptForPendingRestore(key.id, key.attemptPacketId, key.owner)
        return true
    }

    private fun recordQueuedSendOwner(id: PersistedPacketId, packetId: Int, owner: DatabaseOwner) {
        queuedSendOwners.update { owners -> owners + (id to FakeRowOwner(owner, packetId)) }
        if (packetId != 0) {
            queuedSendMeshOwners.update { owners -> owners + (packetId to FakeMeshOwner(owner, id)) }
        }
        activeClaims.remove(FakeActiveClaimKey(id, owner))
        queuedSendRecoveries.update { recoveries ->
            recoveries.filterNot { (key, _) -> key.id == id && key.owner == owner }
        }
    }

    private fun retireFakeAttemptOwnership(id: PersistedPacketId, attemptPacketId: Int, owner: DatabaseOwner) {
        val stillQueued =
            rows.value
                .firstOrNull { it.id == id }
                ?.let {
                    it.packet.status == MessageStatus.QUEUED && it.packet.id == attemptPacketId
                } ?: false
        if (stillQueued) return
        queuedSendOwners.update { owners ->
            val binding = owners[id]
            if (binding?.owner == owner && binding.packetId == attemptPacketId) owners - id else owners
        }
        if (attemptPacketId != 0) {
            queuedSendMeshOwners.update { owners ->
                val binding = owners[attemptPacketId]
                if (binding?.owner == owner && binding.rowId == id) owners - attemptPacketId else owners
            }
        }
    }

    private fun retireFakeAttemptForPendingRestore(id: PersistedPacketId, attemptPacketId: Int, owner: DatabaseOwner) {
        queuedSendOwners.update { owners ->
            val binding = owners[id]
            if (binding?.owner == owner && binding.packetId == attemptPacketId) owners - id else owners
        }
        if (attemptPacketId != 0) {
            queuedSendMeshOwners.update { owners ->
                val binding = owners[attemptPacketId]
                if (binding?.owner == owner && binding.rowId == id) owners - attemptPacketId else owners
            }
        }
    }

    private suspend fun applyPendingRecoveries() {
        val owner = currentQueuedOwner()
        val candidates = queuedSendRecoveries.value.filterKeys { it.owner == owner }
        val pending = candidates.filterKeys { activeMatches(it) }
        val staleKeys = candidates.keys - pending.keys
        if (staleKeys.isNotEmpty()) {
            queuedSendRecoveries.update { recoveries ->
                recoveries.filterKeys { key -> key !in staleKeys }
            }
        }
        if (pending.isEmpty()) return
        val recovered = mutableMapOf<PersistedPacketId, Int>()
        pending.forEach { (key, pendingRecovery) ->
            val row = rows.value.firstOrNull { it.id == key.id }
            when (pendingRecovery.outcome) {
                FakeQueuedRecoveryOutcome.Requeue -> {
                    if (row?.packet?.status == MessageStatus.ENROUTE && row.packet.id == key.attemptPacketId) {
                        updateRow(key.id) { it.copy(packet = it.packet.copy(status = MessageStatus.QUEUED)) }
                        recovered[key.id] = key.attemptPacketId
                    } else if (row?.packet?.status == MessageStatus.QUEUED && row.packet.id == key.attemptPacketId) {
                        recovered[key.id] = key.attemptPacketId
                    } else {
                        retireFakeAttemptOwnership(key.id, key.attemptPacketId, owner)
                    }
                }

                FakeQueuedRecoveryOutcome.Fail -> {
                    if (row?.packet?.status == MessageStatus.ENROUTE && row.packet.id == key.attemptPacketId) {
                        updateRow(key.id) { it.copy(packet = it.packet.copy(status = MessageStatus.ERROR)) }
                        retireFakeAttemptOwnership(key.id, key.attemptPacketId, owner)
                    } else if (row?.packet?.status == MessageStatus.QUEUED && row.packet.id == key.attemptPacketId) {
                        recovered[key.id] = key.attemptPacketId
                    } else {
                        retireFakeAttemptOwnership(key.id, key.attemptPacketId, owner)
                    }
                }
            }
        }
        queuedSendOwners.update { owners ->
            owners + recovered.mapValues { (_, packetId) -> FakeRowOwner(owner, packetId) }
        }
        queuedSendMeshOwners.update { owners ->
            owners +
                recovered
                    .filter { it.value != 0 }
                    .entries
                    .associate { (id, packetId) ->
                        packetId to FakeMeshOwner(owner, id)
                    }
        }
        // Ownership registers before the active claim drops, so a recovery waiter observing any intermediate
        // publication already sees the retryable row it would see after the full pass instead of settling early.
        // An eager waiter reclaiming in that window replaces the settled attempt's claim, so only a claim still
        // naming the settled attempt drops and a replacement claim keeps its new attempt token bound.
        pending.forEach { (key, _) ->
            val claimKey = FakeActiveClaimKey(key.id, key.owner)
            if (activeClaims[claimKey] == FakeActiveClaim(key.owner, key.attemptPacketId, key.attemptToken)) {
                activeClaims.remove(claimKey)
            }
        }
        queuedSendRecoveries.update { recoveries ->
            val appliedKeys = pending.filter { (key, recovery) -> recoveries[key]?.sequence == recovery.sequence }.keys
            recoveries - appliedKeys
        }
    }

    override suspend fun awaitQueuedSendRecovery(id: PersistedPacketId, ownerToken: String): Boolean {
        val outcome =
            combine(queuedSendRecoveries, queuedSendOwners, rows, messageSourceState) {
                    recoveries,
                    owners,
                    currentRows,
                    source,
                ->
                val pending =
                    recoveries.keys.any { key ->
                        key.id == id && key.owner.opaqueToken() == ownerToken && activeMatches(key)
                    }
                val row = currentRows.firstOrNull { it.id == id }
                // Owner-registered live queued work is retryable even after enumeration already applied its
                // obligation, as long as no active claim holds the row. The fake retires bindings only on claim and
                // enumeration transitions, so the binding is also checked against the row it names, the invariant
                // the
                // real ownership registry maintains by retiring bindings when a row leaves the queue.
                val registeredQueuedOwner =
                    owners[id]?.takeIf { binding ->
                        binding.owner.opaqueToken() == ownerToken &&
                            activeClaims[FakeActiveClaimKey(id, binding.owner)] == null &&
                            row?.packet?.status == MessageStatus.QUEUED &&
                            row.packet.id == binding.packetId
                    }
                when {
                    pending || registeredQueuedOwner != null ->
                        if (storageOwners[source.sameStorageKey]?.opaqueToken() == ownerToken) {
                            FakeRecoveryWait.Ready
                        } else {
                            FakeRecoveryWait.Waiting
                        }

                    else -> FakeRecoveryWait.Settled
                }
            }
                .first { it != FakeRecoveryWait.Waiting }
        return outcome == FakeRecoveryWait.Ready
    }

    override suspend fun getQueuedPackets(): List<PersistedQueuedPacket> {
        applyPendingRecoveries()
        val owner = currentQueuedOwner()
        val queued = rows.value.filter { it.packet.status == MessageStatus.QUEUED }.map { it.persisted }
        queuedSendOwners.update { owners ->
            owners + queued.associate { row -> row.id to FakeRowOwner(owner, row.packet.id) }
        }
        queuedSendMeshOwners.update { owners ->
            owners +
                queued.mapNotNull { row ->
                    row.packet.id.takeIf { id -> id != 0 }?.let { id -> id to FakeMeshOwner(owner, row.id) }
                }
        }
        val queuedIds = queued.map { it.id }.toSet()
        activeClaims.entries.removeAll { (claimKey, active) ->
            claimKey.id in queuedIds && active.owner == owner
        }
        queuedSendRecoveries.update { recoveries ->
            recoveries.filterNot { (key, _) -> key.owner == owner && key.id in queuedIds }
        }
        val token = owner.opaqueToken()
        return queued.map { PersistedQueuedPacket(it.id, token) }
    }

    override suspend fun getEnroutePackets(): List<PersistedPacket> {
        applyPendingRecoveries()
        val owner = currentQueuedOwner()
        return rows.value
            .filter { it.packet.status == MessageStatus.ENROUTE }
            .map { row ->
                row.persisted.copy(
                    attemptToken =
                    activeClaims[FakeActiveClaimKey(row.id, owner)]?.takeIf { it.owner == owner }?.token ?: 0L,
                )
            }
    }

    override suspend fun getActiveAttemptToken(id: PersistedPacketId): Long? {
        val owner = currentQueuedOwner()
        return activeClaims[FakeActiveClaimKey(id, owner)]?.takeIf { it.owner == owner }?.token
    }

    override suspend fun isCurrentQueuedClaim(claim: QueuedClaim.Claimed): Boolean =
        claim.source == messageSourceState.value && currentQueuedOwner() == claim.owner && isCurrentAttempt(claim)

    override suspend fun <T : Any> withCurrentQueuedClaim(claim: QueuedClaim.Claimed, block: () -> T): T? =
        if (isCurrentQueuedClaim(claim) && claim.packet.id != 0) block() else null

    override suspend fun getEnrouteReactions(): List<PersistedReaction> = reactions.value
        .filter { it.reaction.status == MessageStatus.ENROUTE }
        .map { PersistedReaction(it.id, it.reaction) }

    @Suppress("ReturnCount") // Guard rejects foreign storage, pending recovery, or stale attempts before the write.
    override suspend fun timeOutEnroutePacket(
        id: PersistedPacketId,
        packetId: Int,
        routingError: Int,
        armedSource: DatabaseSource,
        expectedAttemptToken: Long?,
    ): Boolean {
        if (armedSource.sameStorageKey != messageSourceState.value.sameStorageKey) return false
        val owner = currentQueuedOwner()
        if (pendingRecoveryFor(id, owner) != null) return false
        val expectedToken = expectedAttemptToken?.takeIf { it != 0L }
        val active = activeClaims[FakeActiveClaimKey(id, owner)]
        if (expectedToken == null) {
            if (active?.owner == owner) return false
        } else if (active?.owner != owner || active.packetId != packetId || active.token != expectedToken) {
            return false
        }
        val row = rows.value.firstOrNull { it.id == id }
        if (row?.packet?.status != MessageStatus.ENROUTE || row.packet.id != packetId) return false
        updateRow(id) { it.copy(packet = it.packet.copy(status = MessageStatus.ERROR), routingError = routingError) }
        if (expectedToken != null) settleFakeClaim(id, owner, packetId, expectedToken)
        return true
    }

    override suspend fun timeOutEnrouteReaction(
        id: PersistedReactionId,
        packetId: Int,
        routingError: Int,
        armedSource: DatabaseSource,
    ): Boolean {
        val row = reactions.value.firstOrNull { it.id == id }
        if (
            armedSource.sameStorageKey != messageSourceState.value.sameStorageKey ||
            row?.reaction?.status != MessageStatus.ENROUTE ||
            row.reaction.packetId != packetId
        ) {
            return false
        }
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
    ): PersistedPacketId =
        persistPacket(myNodeNum, contactKey, packet, receivedTime, read, filtered, currentQueuedOwner())

    /**
     * Stores the row and, when queued, registers its owner binding under the supplied [owner] — captured by the call
     * that admitted the save so a suspension or hook that publishes another database cannot rebind the row to a
     * different storage than the returned owner token names.
     */
    private fun persistPacket(
        myNodeNum: Int,
        contactKey: String,
        packet: DataPacket,
        receivedTime: Long,
        read: Boolean,
        filtered: Boolean,
        owner: DatabaseOwner,
    ): PersistedPacketId {
        savePacketFailure?.let { throw it }
        val id = PersistedPacketId(myNodeNum, nextUuid++)
        val row = StoredPacket(id, contactKey, packet.copy(), receivedTime, read, filtered)
        savedPackets += row
        rows.update { it + row }
        if (row.packet.status == MessageStatus.QUEUED) {
            recordQueuedSendOwner(id, row.packet.id, owner)
        }
        return id
    }

    override suspend fun saveQueuedPacket(
        myNodeNum: Int,
        contactKey: String,
        packet: DataPacket,
        receivedTime: Long,
        read: Boolean,
        filtered: Boolean,
    ): PersistedQueuedPacket {
        val owner = currentQueuedOwner()
        val id = persistPacket(myNodeNum, contactKey, packet, receivedTime, read, filtered, owner)
        return PersistedQueuedPacket(id, owner.opaqueToken())
    }

    // The generic catch records the token's definitive rollback for any transaction failure before rethrowing,
    // mirroring the real admitted save.
    @Suppress("TooGenericExceptionCaught")
    override suspend fun saveQueuedPacketAdmitted(
        myNodeNum: Int,
        contactKey: String,
        packet: DataPacket,
        receivedTime: Long,
        read: Boolean,
        filtered: Boolean,
        source: DatabaseSource,
        clearDraftMatching: DraftClear?,
    ): PersistedQueuedPacket? {
        // Mirrors the real admitted save's boundary: the entry refuses a caller that its cancellation check rejects,
        // and the token is marked only after that check, immediately before the transaction it authorizes — the unbound
        // saves never mark.
        currentCoroutineContext().ensureActive()
        clearDraftMatching?.markSaveStarted()
        admittedSaveLog.update {
            it +
                AdmittedSave(
                    contactKey,
                    source,
                    clearDraftMatching?.text,
                    clearDraftMatching?.priorStoredDraft,
                )
        }
        val admitted =
            source == messageSourceState.value && (clearDraftMatching == null || clearDraftMatching.admitInsert())
        if (!admitted) return null
        val owner = currentQueuedOwner()
        return try {
            onAdmittedSave?.invoke()
            val id = persistPacket(myNodeNum, contactKey, packet, receivedTime, read, filtered, owner)
            // Mirrors the real admitted save's bound draft clear: the stored draft is read and retired only when the
            // token is still live and its text matches the stored draft modulo surrounding whitespace, clearing the
            // exact stored bytes in the same write that accepted the row. The positive committed result is recorded
            // only after both the insert and this conditional clear have been admitted.
            clearDraftMatching?.let { clear ->
                val storedDrafts = draftsByStorage[source.sameStorageKey]
                val storedDraft = storedDrafts?.get(contactKey)
                if (storedDrafts != null && storedDraft != null && clear.matchesStoredDraft(storedDraft)) {
                    storedDrafts[contactKey] = ""
                    updateSettings(contactKey) { it.copy(draft = "") }
                    draftWriteLog.update { it + DraftWrite(contactKey, "", source, applied = true) }
                }
            }
            clearDraftMatching?.markSaveCommitted()
            PersistedQueuedPacket(id, owner.opaqueToken())
        } catch (failure: Exception) {
            clearDraftMatching?.markSaveFailed()
            throw failure
        }
    }

    override fun getMessagesFrom(
        contact: String,
        limit: Int?,
        includeFiltered: Boolean,
        getNode: suspend (String?) -> Node,
    ): Flow<List<Message>> = combine(rows, reactions, messageSourceState) { _, _, source ->
        // Every mapped row names the database this emission was mapped from, decorated reply parents included, like
        // the real repository's generations do; a publication alone re-maps the rows with the new source.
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
        getMessagesFrom(contact, getNode = getNode).map { rows -> PagingData.from(rows) }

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
            .flatMapLatest { (includeFiltered, _) ->
                getMessagesFrom(contactKey, includeFiltered = includeFiltered, getNode = getNode).map { rows ->
                    PagingData.from(rows)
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
        if (status != MessageStatus.ENROUTE) clearClaimState(id, currentQueuedOwner())
    }

    @Suppress("ReturnCount") // Each guard maps to one distinct claim outcome.
    override suspend fun claimQueuedPacket(id: PersistedPacketId, expectedOwner: String?): QueuedClaim {
        claimQueuedPacketCalls += id
        val owner = currentQueuedOwner()
        if (expectedOwner != null && owner.opaqueToken() != expectedOwner) {
            return if (hasPendingForOwnerToken(id, null, expectedOwner)) {
                QueuedClaim.Deferred
            } else {
                QueuedClaim.Unavailable
            }
        }
        val pending = pendingRecoveryFor(id, owner)
        if (pending != null) return claimPendingFake(id, owner, pending.first, pending.second)
        val row = rows.value.firstOrNull { it.id == id }?.takeUnless { ContactKey(it.contactKey).isRetired }
        val recorded = queuedSendOwners.value[id]?.owner
        return when {
            row == null || (recorded != null && recorded != owner) -> QueuedClaim.Unavailable

            row.packet.status != MessageStatus.QUEUED -> QueuedClaim.AlreadyHandled

            recorded == null -> QueuedClaim.PendingRegistration

            else -> {
                updateRow(id) { it.copy(packet = it.packet.copy(status = MessageStatus.ENROUTE)) }
                val token = acceptFakeClaim(id, owner, row.packet.id)
                QueuedClaim.Claimed(row.persisted.copy(source = messageSourceState.value, attemptToken = token), owner)
            }
        }
    }

    @Suppress("ReturnCount") // Each guard maps to one distinct claim outcome.
    override suspend fun claimQueuedPacketByPacketIdIfUnique(packetId: Int, expectedOwner: String?): QueuedClaim {
        claimQueuedPacketByPacketIdCalls += packetId
        val owner = currentQueuedOwner()
        if (expectedOwner != null && owner.opaqueToken() != expectedOwner) {
            return if (hasPendingForOwnerToken(null, packetId, expectedOwner)) {
                QueuedClaim.Deferred
            } else {
                QueuedClaim.Unavailable
            }
        }
        val row =
            rows.value.singleOrNull { it.packet.id == packetId }?.takeUnless { ContactKey(it.contactKey).isRetired }
        val pending = row?.let { pendingRecoveryFor(it.id, owner) }
        if (row != null && pending != null) {
            return claimPendingFake(row.id, owner, pending.first, pending.second, legacyPacketId = packetId)
        }
        val recorded = queuedSendMeshOwners.value[packetId]?.owner
        return when {
            row == null || (recorded != null && recorded != owner) -> QueuedClaim.Unavailable

            row.packet.status != MessageStatus.QUEUED -> QueuedClaim.AlreadyHandled

            recorded == null -> QueuedClaim.PendingRegistration

            else -> {
                updateRow(row.id) { it.copy(packet = it.packet.copy(status = MessageStatus.ENROUTE)) }
                val token = acceptFakeClaim(row.id, owner, row.packet.id)
                QueuedClaim.Claimed(row.persisted.copy(source = messageSourceState.value, attemptToken = token), owner)
            }
        }
    }

    @Suppress("ReturnCount") // Each guard maps to one distinct pending-claim outcome.
    private fun claimPendingFake(
        id: PersistedPacketId,
        owner: DatabaseOwner,
        key: FakeQueuedRecoveryKey,
        pending: FakePendingRecovery,
        legacyPacketId: Int? = null,
    ): QueuedClaim {
        if (!activeMatches(key)) {
            clearAttemptClaimState(id, key.owner, key.attemptPacketId, key.attemptToken)
            return QueuedClaim.Unavailable
        }
        val row = rows.value.firstOrNull { it.id == id }?.takeUnless { ContactKey(it.contactKey).isRetired }
        if (row == null) {
            clearAttemptClaimState(id, owner, key.attemptPacketId, key.attemptToken)
            return QueuedClaim.Unavailable
        }
        return when (pending.outcome) {
            FakeQueuedRecoveryOutcome.Requeue -> {
                if (row.packet.status == MessageStatus.ENROUTE && row.packet.id == key.attemptPacketId) {
                    updateRow(id) { it.copy(packet = it.packet.copy(status = MessageStatus.QUEUED)) }
                }
                val current =
                    rows.value.firstOrNull { it.id == id }
                        ?: run {
                            clearAttemptClaimState(id, owner, key.attemptPacketId, key.attemptToken)
                            return QueuedClaim.Unavailable
                        }
                if (current.packet.status != MessageStatus.QUEUED || current.packet.id != key.attemptPacketId) {
                    clearAttemptClaimState(id, owner, key.attemptPacketId, key.attemptToken)
                    return QueuedClaim.AlreadyHandled
                }
                if (legacyPacketId != null && rows.value.count { it.packet.id == legacyPacketId } != 1) {
                    clearAttemptClaimState(id, owner, key.attemptPacketId, key.attemptToken)
                    return QueuedClaim.Unavailable
                }
                updateRow(id) { it.copy(packet = it.packet.copy(status = MessageStatus.ENROUTE)) }
                val token = acceptFakeClaim(id, owner, current.packet.id)
                QueuedClaim.Claimed(
                    current.persisted.copy(source = messageSourceState.value, attemptToken = token),
                    owner,
                )
            }

            FakeQueuedRecoveryOutcome.Fail -> {
                if (row.packet.status == MessageStatus.ENROUTE && row.packet.id == key.attemptPacketId) {
                    updateRow(id) { it.copy(packet = it.packet.copy(status = MessageStatus.ERROR)) }
                    retireFakeAttemptOwnership(id, key.attemptPacketId, owner)
                }
                clearAttemptClaimState(id, owner, key.attemptPacketId, key.attemptToken)
                if (rows.value.none { it.id == id }) QueuedClaim.Unavailable else QueuedClaim.AlreadyHandled
            }
        }
    }

    @Suppress("ReturnCount") // Each guard maps to one distinct settlement outcome.
    override suspend fun rollbackEnroutePacket(
        claim: QueuedClaim.Claimed,
        refusedBeforeSend: Boolean,
    ): QueuedSettlementOutcome {
        currentCoroutineContext().ensureActive()
        val id = claim.id
        rollbackEnroutePacketCalls += id
        rollbackEnroutePacketSources += claim.source
        if (!refusedBeforeSend || !isCurrentAttempt(claim)) return QueuedSettlementOutcome.Rejected
        val owner = currentQueuedOwner()
        val direct = (claim.source != null && claim.source == messageSourceState.value) || owner == claim.owner
        if (!direct) {
            return if (
                recordPendingRecovery(
                    FakeQueuedRecoveryKey(id, claim.owner, claim.packet.id, claim.attemptToken),
                    FakeQueuedRecoveryOutcome.Requeue,
                )
            ) {
                QueuedSettlementOutcome.Deferred
            } else {
                QueuedSettlementOutcome.Rejected
            }
        }
        val restored = rollbackQueuedRow(claim)
        return if (restored) {
            settleFakeClaim(id, claim.owner, claim.packet.id, claim.attemptToken)
            recordQueuedSendOwner(claim.id, claim.packet.id, claim.owner)
            QueuedSettlementOutcome.Applied
        } else {
            settleFakeClaim(id, claim.owner, claim.packet.id, claim.attemptToken)
            QueuedSettlementOutcome.Rejected
        }
    }

    private fun rollbackQueuedRow(claim: QueuedClaim.Claimed): Boolean {
        val row = rows.value.firstOrNull { it.id == claim.id } ?: return false
        val canRollback = row.packet.status == MessageStatus.ENROUTE && row.packet.id == claim.packet.id
        if (canRollback) updateRow(claim.id) { it.copy(packet = it.packet.copy(status = MessageStatus.QUEUED)) }
        return canRollback
    }

    @Suppress("ReturnCount") // Each guard maps to one distinct settlement outcome.
    override suspend fun markQueuedPacketFailed(claim: QueuedClaim.Claimed): QueuedSettlementOutcome {
        currentCoroutineContext().ensureActive()
        if (!isCurrentAttempt(claim)) return QueuedSettlementOutcome.Rejected
        val owner = currentQueuedOwner()
        val direct = (claim.source != null && claim.source == messageSourceState.value) || owner == claim.owner
        if (!direct) {
            return if (
                recordPendingRecovery(
                    FakeQueuedRecoveryKey(claim.id, claim.owner, claim.packet.id, claim.attemptToken),
                    FakeQueuedRecoveryOutcome.Fail,
                )
            ) {
                QueuedSettlementOutcome.Deferred
            } else {
                QueuedSettlementOutcome.Rejected
            }
        }
        val failed = failQueuedRow(claim)
        settleFakeClaim(claim.id, claim.owner, claim.packet.id, claim.attemptToken)
        retireFakeAttemptOwnership(claim.id, claim.packet.id, owner)
        return if (failed) QueuedSettlementOutcome.Applied else QueuedSettlementOutcome.Rejected
    }

    private fun failQueuedRow(claim: QueuedClaim.Claimed): Boolean {
        val row = rows.value.firstOrNull { it.id == claim.id } ?: return false
        val canFail = row.packet.status == MessageStatus.ENROUTE && row.packet.id == claim.packet.id
        if (canFail) updateRow(claim.id) { it.copy(packet = it.packet.copy(status = MessageStatus.ERROR)) }
        return canFail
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
        if (status != MessageStatus.ENROUTE) clearClaimState(match.id, currentQueuedOwner())
        return match.id
    }

    override suspend fun resolveOutgoingPacket(packet: MeshPacket): PersistedPacket? =
        outgoingCandidates(packet).singleOrNull()?.persisted

    private fun isCurrentAttempt(
        id: PersistedPacketId,
        owner: DatabaseOwner,
        packetId: Int,
        attemptToken: Long,
    ): Boolean {
        val active = activeClaims[FakeActiveClaimKey(id, owner)] ?: return false
        return active.owner == owner &&
            active.packetId == packetId &&
            active.token == attemptToken &&
            attemptToken != 0L
    }

    @Suppress("ReturnCount") // Distinct stale, unresolved, and resolved outcomes short-circuit the status write.
    override suspend fun applyOutgoingQueueStatus(
        packet: MeshPacket,
        status: MessageStatus,
        source: DatabaseSource,
        routingError: Int?,
        expectedAttempt: QueuedSendAttempt?,
    ): OutgoingQueueStatusResult {
        applyOutgoingQueueStatusCalls += packet to status
        if (source.sameStorageKey != messageSourceState.value.sameStorageKey) {
            return OutgoingQueueStatusResult.ForeignStorage
        }
        val owner = currentQueuedOwner()
        if (
            expectedAttempt != null &&
            !isCurrentAttempt(expectedAttempt.id, owner, expectedAttempt.packetId, expectedAttempt.attemptToken)
        ) {
            return OutgoingQueueStatusResult.StaleAttempt
        }
        val match = outgoingCandidates(packet).singleOrNull() ?: return OutgoingQueueStatusResult.Unresolved
        if (
            expectedAttempt != null && (match.id != expectedAttempt.id || match.packet.id != expectedAttempt.packetId)
        ) {
            return OutgoingQueueStatusResult.Unresolved
        }
        if (shouldApplyOutgoingQueueStatus(match.packet.status, status)) {
            updateRow(match.id) {
                it.copy(packet = it.packet.copy(status = status), routingError = routingError ?: it.routingError)
            }
        }
        if (status != MessageStatus.ENROUTE) {
            if (expectedAttempt != null) {
                clearAttemptClaimState(match.id, owner, expectedAttempt.packetId, expectedAttempt.attemptToken)
            } else {
                clearClaimState(match.id, owner)
            }
        }
        return OutgoingQueueStatusResult.Resolved(match.persisted)
    }

    override suspend fun applyOutgoingReactionQueueStatus(
        packetId: Int,
        status: MessageStatus,
        source: DatabaseSource,
        routingError: Int?,
    ): OutgoingReactionQueueStatusResult {
        val foreign = source.sameStorageKey != messageSourceState.value.sameStorageKey
        val match =
            if (foreign) {
                null
            } else {
                reactions.value
                    .filter { it.reaction.packetId == packetId }
                    .singleOrNull { it.reaction.status != MessageStatus.RECEIVED }
            }
        return when {
            foreign -> OutgoingReactionQueueStatusResult.ForeignStorage

            match == null -> OutgoingReactionQueueStatusResult.Unresolved

            else -> {
                if (shouldApplyOutgoingQueueStatus(match.reaction.status, status)) {
                    reactions.update { list ->
                        list.map {
                            if (it.id != match.id) return@map it
                            val reaction = it.reaction
                            it.copy(
                                reaction =
                                reaction.copy(
                                    status = status,
                                    routingError = routingError ?: reaction.routingError,
                                ),
                            )
                        }
                    }
                }
                OutgoingReactionQueueStatusResult.Resolved(PersistedReaction(match.id, match.reaction))
            }
        }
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

    /** The token standing in for the currently active database. */
    val currentSource: DatabaseSource
        get() = messageSourceState.value

    /** Runs in [resendMessage] after the requeued row commits and before the origin is returned. */
    var onResendMessageCommitted: suspend (PersistedQueuedPacket) -> Unit = {}

    /** Simulates the active database moving: the previous token stops being admitted. */
    fun publishMessageSource(source: DatabaseSource) {
        messageSourceState.value = source
    }

    /** Simulates a pool reopen over the same backing storage, publishing a fresh token over that storage. */
    fun publishReopenedMessageSource(): DatabaseSource =
        DatabaseSource(messageSourceState.value.sameStorageKey).also { messageSourceState.value = it }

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
        val doomedRows = rows.value.filter { it.id.uuid in uuidList }
        val doomed = doomedRows.map { it.packet.id }.toSet()
        reactions.update { list -> list.filterNot { it.reaction.replyId in doomed } }
        rows.update { list -> list.filterNot { it.id.uuid in uuidList } }
        val doomedIds = doomedRows.map { it.id }.toSet()
        forgetOwnedRows(doomedIds)
    }

    override suspend fun resendMessage(uuid: Long, packetId: Int, source: DatabaseSource?): PersistedQueuedPacket? {
        val original =
            rows.value.firstOrNull { it.id.uuid == uuid }?.takeIf { source == messageSourceState.value } ?: return null
        val owner = currentQueuedOwner()
        val attempted =
            original.copy(
                packet = original.packet.copy(id = packetId, status = MessageStatus.QUEUED),
                routingError = -1,
            )
        updateRow(original.id) { attempted }
        recordQueuedSendOwner(original.id, packetId, owner)
        if (original.packet.id != packetId && original.packet.id != 0) {
            retireFakeAttemptOwnership(original.id, original.packet.id, owner)
        }
        val queued = PersistedQueuedPacket(original.id, owner.opaqueToken())
        onResendMessageCommitted(queued)
        return queued
    }

    override suspend fun deleteContacts(contactList: List<String>) {
        // Mirrors PacketDao.deleteContacts: packet rows only; contact settings and drafts survive.
        val doomed = rows.value.filter { it.contactKey in contactList }
        rows.update { list -> list.filterNot { it.contactKey in contactList } }
        forgetOwnedRows(doomed.map { it.id }.toSet())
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

    /**
     * A scripted barrier that runs inside an admitted draft write after its storage mutation commits and before the
     * call returns, so a test can publish a database into the window between the write's admission and the caller's
     * observation of it — deterministically, with no timing.
     */
    var onDraftWriteAdmitted: (suspend () -> Unit)? = null

    override suspend fun setDraft(contactKey: String, draft: String, source: DatabaseSource?): Boolean {
        draftWriteStartCount.update { it + 1 }
        holdDraftWrites?.await()
        val admitted = source == messageSourceState.value
        if (!admitted) {
            draftWriteLog.update { it + DraftWrite(contactKey, draft, source, admitted) }
            return false
        }
        draftsByStorage.getOrPut(source!!.sameStorageKey) { mutableMapOf() }[contactKey] = draft
        updateSettings(contactKey) { it.copy(draft = draft) }
        onDraftWriteAdmitted?.invoke()
        // The record is a completion signal, not an entry signal: it lands only after the settings mutation
        // committed, so a wait on draftWrites implies the pager's settings flow carries the new draft and
        // pager-stability assertions cannot run against a stale snapshot.
        draftWriteLog.update { it + DraftWrite(contactKey, draft, source, admitted) }
        return true
    }

    override suspend fun getDraft(contactKey: String, source: DatabaseSource?): String? {
        draftReadRequestLog.update { it + DraftReadRequest(contactKey, source) }
        val captured =
            if (source != null && source == messageSourceState.value) {
                draftsByStorage[source.sameStorageKey]?.get(contactKey).orEmpty()
            } else {
                null
            }
        val hold = holdDraftReads
        if (hold != null && !hold.isCompleted) {
            val readJob = currentCoroutineContext()[Job]
            // The IO read runs in a withContext child; its parent resumes to publish the guarded result.
            heldDraftReadState.value = HeldDraftRead(captured, readJob?.parent)
        }
        draftReadStartCount.update { it + 1 }
        hold?.await()
        draftReadCount.update { it + 1 }
        return captured
    }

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
        forgetOwnedRows(null)
        rows.value = emptyList()
        reactions.value = emptyList()
        settings.value = emptyMap()
        draftsByStorage.remove(messageSourceState.value.sameStorageKey)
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
