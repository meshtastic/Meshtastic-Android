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
import androidx.sqlite.SQLiteException
import co.touchlab.kermit.Logger
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okio.ByteString.Companion.toByteString
import okio.IOException
import org.meshtastic.core.database.DatabaseProvider
import org.meshtastic.core.database.MeshtasticDatabase
import org.meshtastic.core.database.dao.NodeInfoDao
import org.meshtastic.core.database.dao.PacketDao
import org.meshtastic.core.database.entity.PacketEntity
import org.meshtastic.core.database.entity.toReaction
import org.meshtastic.core.database.retryOnDbPoolFailure
import org.meshtastic.core.di.CoroutineDispatchers
import org.meshtastic.core.model.ContactSettings
import org.meshtastic.core.model.DataPacket
import org.meshtastic.core.model.DatabaseSource
import org.meshtastic.core.model.DraftClear
import org.meshtastic.core.model.Message
import org.meshtastic.core.model.MessageStatus
import org.meshtastic.core.model.Node
import org.meshtastic.core.model.NodeAddress
import org.meshtastic.core.model.Reaction
import org.meshtastic.core.repository.OutgoingQueueStatusResult
import org.meshtastic.core.repository.OutgoingReactionQueueStatusResult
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

    override suspend fun getUnreadCount(contact: String, source: DatabaseSource?): Int? = dbManager.withReadDb {
        if (it.source == source) it.packetDao().getUnreadCount(contact) else null
    }

    override fun getUnreadCountFlow(contact: String): Flow<Int> =
        dbManager.observeCurrentDb("PacketRepository.getUnreadCountFlow") { db ->
            db.packetDao().getUnreadCountFlow(contact)
        }

    override fun getFirstUnreadMessageAnchor(contact: String): Flow<UnreadAnchor> =
        dbManager.observeCurrentDb("PacketRepository.getFirstUnreadMessageAnchor") { db ->
            // Each emission names the database whose query produced it, so a lagging emission from a superseded
            // database stays identifiable after the published token has moved to a replacement.
            db.packetDao().getFirstUnreadMessageUuid(contact).map { uuid -> UnreadAnchor(db.source, uuid) }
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

    override suspend fun markConversationRead(
        contact: String,
        messageUuid: Long,
        lastReadTimestamp: Long,
        source: DatabaseSource?,
    ): Boolean {
        var applied = false
        withContext(dispatchers.io + NonCancellable) {
            dbManager.withDb { database ->
                if (database.source == source) {
                    // The watermark guard reads the admitted database's own settings, not a flow snapshot that may
                    // belong to either side of a switch, and both writes land inside this one admission. True is
                    // reserved for an acknowledgment that advanced the watermark: an equal or older timestamp must
                    // neither re-apply the writes nor let the caller cancel a notification on their behalf.
                    // The advance and the unread clear are one transaction on the admitted handle: a covered or
                    // stale acknowledgment clears nothing and claims nothing, and a cancellation or crash rolls
                    // both writes back together, so a retry re-admits from the untouched watermark instead of
                    // finding it advanced over unread rows. A missing contact-settings row is created first, so
                    // the first acknowledgment advances from the floor exactly as before.
                    if (!database.packetDao().admitReadAcknowledgment(contact, messageUuid, lastReadTimestamp)) {
                        return@withDb
                    }
                    applied = true
                }
            }
        }
        return applied
    }

    /** Owns queued-send storage bindings, pending settlement obligations, and their recovery application. */
    private val queuedOwnership = QueuedSendOwnership(dbManager)

    /** Runs the queued-send lifecycle against the ownership registry, serialized per admitted database pool. */
    private val queuedSettlement = QueuedSendSettlement(dbManager, queuedOwnership)

    override suspend fun getQueuedPackets(): List<PersistedQueuedPacket> =
        dbManager.withDb { db -> queuedSettlement.queuedPackets(db) } ?: emptyList()

    override suspend fun getEnroutePackets(): List<PersistedPacket> =
        dbManager.withDb { db -> queuedSettlement.enroutePackets(db) } ?: emptyList()

    override suspend fun getActiveAttemptToken(id: PersistedPacketId): Long? =
        queuedOwnership.activeClaimToken(id, dbManager.currentDb.value.queuedOwner)

    override suspend fun isCurrentQueuedClaim(claim: QueuedClaim.Claimed): Boolean {
        val database = dbManager.currentDb.value
        return claim.source != null &&
            database.source == claim.source &&
            database.queuedOwner == claim.owner &&
            queuedOwnership.isCurrentAttempt(claim.id, claim.owner, claim.packet.id, claim.attemptToken)
    }

    override suspend fun <T : Any> withCurrentQueuedClaim(claim: QueuedClaim.Claimed, block: () -> T): T? {
        val database = dbManager.currentDb.value
        return if (claim.source == null || database.source != claim.source || database.queuedOwner != claim.owner) {
            null
        } else {
            queuedSettlement.withCurrentQueuedClaim(database, claim, block)
        }
    }

    override suspend fun getEnrouteReactions(): List<PersistedReaction> = dbManager.withReadDb { db ->
        db.packetDao().getReactionsByStatus(MessageStatus.ENROUTE).map { entity ->
            PersistedReaction(
                id = PersistedReactionId(entity.myNodeNum, entity.replyId, entity.userId, entity.emoji),
                reaction = entity.toReaction { null },
            )
        }
    }

    // A null from withDb means no database was available, so nothing was timed out. Each timeout checks the admitted
    // database's own source, so a switch after the caller's checks cannot redirect the write to a replacement storage;
    // sameStorageKey admits a reopened pool over the same backing storage incarnation.
    override suspend fun timeOutEnroutePacket(
        id: PersistedPacketId,
        packetId: Int,
        routingError: Int,
        armedSource: DatabaseSource,
        expectedAttemptToken: Long?,
    ): Boolean = withContext(dispatchers.io + NonCancellable) {
        dbManager.withDb { database ->
            if (database.source.sameStorageKey != armedSource.sameStorageKey) {
                false
            } else {
                queuedSettlement.timeOutEnroutePacket(database, id, packetId, routingError, expectedAttemptToken)
            }
        } ?: false
    }

    override suspend fun timeOutEnrouteReaction(
        id: PersistedReactionId,
        packetId: Int,
        routingError: Int,
        armedSource: DatabaseSource,
    ): Boolean = withContext(dispatchers.io + NonCancellable) {
        dbManager.withDb { database ->
            if (database.source.sameStorageKey != armedSource.sameStorageKey) {
                false
            } else {
                database
                    .packetDao()
                    .timeOutEnrouteReaction(
                        myNodeNum = id.myNodeNum,
                        replyId = id.replyId,
                        userId = id.userId,
                        emoji = id.emoji,
                        packetId = packetId,
                        routingError = routingError,
                    )
            }
        } ?: false
    }

    private suspend fun insertRoomPacketWithDatabase(packet: RoomPacket): Pair<Long, MeshtasticDatabase> =
        withContext(dispatchers.io + NonCancellable) {
            checkNotNull(dbManager.withDb { database -> database.packetDao().insertAndGetId(packet) to database })
        }

    suspend fun insertRoomPacket(packet: RoomPacket): Long = insertRoomPacketWithDatabase(packet).first

    private suspend fun insertQueuedPacketRow(
        myNodeNum: Int,
        contactKey: String,
        packet: DataPacket,
        receivedTime: Long,
        read: Boolean,
        filtered: Boolean,
    ): Pair<PersistedPacketId, MeshtasticDatabase> = checkNotNull(
        tryInsertQueuedPacketRow(
            myNodeNum = myNodeNum,
            contactKey = contactKey,
            packet = packet,
            receivedTime = receivedTime,
            read = read,
            filtered = filtered,
            admittedSource = null,
        ),
    )

    // The generic catch records the draft-clear token's definitive rollback for any transaction failure before
    // rethrowing; a narrower catch would leave the token unresolved for wrapped Room or pool errors.
    @Suppress("TooGenericExceptionCaught")
    private suspend fun tryInsertQueuedPacketRow(
        myNodeNum: Int,
        contactKey: String,
        packet: DataPacket,
        receivedTime: Long,
        read: Boolean,
        filtered: Boolean,
        admittedSource: DatabaseSource?,
        clearDraftMatching: DraftClear? = null,
    ): Pair<PersistedPacketId, MeshtasticDatabase>? {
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
        return withContext(dispatchers.io + NonCancellable) {
            dbManager.withDb { database ->
                if (admittedSource != null && database.source != admittedSource) return@withDb null
                // The conditional clear rides the same admitted database as the insert, before the caller schedules
                // anything: a database switch after this point cannot leave the sent draft stored. The transaction
                // entry atomically wins insert admission on the token, and this callback records the transaction's
                // definitive success or rollback even when the caller was already abandoned by its wait timeout.
                val uuid =
                    if (clearDraftMatching == null) {
                        database.packetDao().insertAndGetId(packetToSave)
                    } else {
                        val inserted =
                            try {
                                database
                                    .packetDao()
                                    .insertQueuedAndClearMatchingDraft(packetToSave, contactKey, clearDraftMatching)
                            } catch (failure: Exception) {
                                clearDraftMatching.markSaveFailed()
                                throw failure
                            }
                        if (inserted == null) return@withDb null
                        inserted
                    }
                // The insert and conditional draft clear committed together in the admitted database transaction.
                // Recording the positive result here, inside the noncancellable write callback before any ownership
                // registration or caller resumption, lets an interrupted caller distinguish a committed save from a
                // superseded or timed-out one that committed nothing.
                if (clearDraftMatching != null) {
                    clearDraftMatching.markSaveCommitted()
                }
                val id = PersistedPacketId(myNodeNum = myNodeNum, uuid = uuid)
                if (packet.status == MessageStatus.QUEUED) {
                    // A late callback may resume after enumeration, a claim, or a resend already owns this row; an
                    // initial insert must not displace that attempt or replace its fresh binding token.
                    queuedOwnership.recordQueuedSendOwner(
                        database,
                        mapOf(id to packet.id),
                        QueuedOwnerRegistration.PreserveExisting,
                    )
                }
                id to database
            }
        }
    }

    override suspend fun savePacket(
        myNodeNum: Int,
        contactKey: String,
        packet: DataPacket,
        receivedTime: Long,
        read: Boolean,
        filtered: Boolean,
    ): PersistedPacketId = insertQueuedPacketRow(myNodeNum, contactKey, packet, receivedTime, read, filtered).first

    override suspend fun saveQueuedPacket(
        myNodeNum: Int,
        contactKey: String,
        packet: DataPacket,
        receivedTime: Long,
        read: Boolean,
        filtered: Boolean,
    ): PersistedQueuedPacket {
        val (id, database) = insertQueuedPacketRow(myNodeNum, contactKey, packet, receivedTime, read, filtered)
        return PersistedQueuedPacket(id, database.queuedOwner.opaqueToken())
    }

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
        // The durable write inside runs NonCancellable, so a caller that reached this entry already cancelled — its
        // last preflight returned without a cancellation checkpoint — would otherwise commit its row and draft clear
        // into a send that can never schedule. The composer use case checks its caller before this entry; this check
        // repeats the refusal for callers that reach the admitted entry directly.
        currentCoroutineContext().ensureActive()
        // Marked only here, after the entry's cancellation check and with no suspension between the mark and the
        // noncancellable commit below: a cancellation before the mark stays pre-save — nothing durable happened and
        // the token's caller may re-arm the draft — while a cancellation from the mark on is indistinguishable from
        // a committed save until the transaction itself records [DraftClear.saveCommitted] on commit. Unbound paths
        // never mark: only this admitted composer entry owns the boundary.
        clearDraftMatching?.markSaveStarted()
        val (id, database) =
            tryInsertQueuedPacketRow(
                myNodeNum = myNodeNum,
                contactKey = contactKey,
                packet = packet,
                receivedTime = receivedTime,
                read = read,
                filtered = filtered,
                admittedSource = source,
                clearDraftMatching = clearDraftMatching,
            ) ?: return null
        return PersistedQueuedPacket(id, database.queuedOwner.opaqueToken())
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
            // The latch carries raw rows only; decoration below stays outside its first-emission watchdog. The
            // generation's own database handle rides along, so every mapped row names its supplying database and
            // the
            // reply-parent reads stay admitted to the exact database the rows came from.
            packetsFlow.map { packets -> Triple(db, packets, db.source) }
        }
        .mapLatest { (database, packets, dbSource) ->
            val cachedGetNode = memoize(getNode)
            val replyIds = packets.mapNotNull { it.packet.data.replyId?.takeIf { id -> id != 0 } }.distinct()
            // Reply parents come from the same database as the emission they decorate, even mid-switch.
            val replyMap = batchGetReplyParents(database, replyIds, contact)
            packets.map { packet ->
                val message = packet.toMessage(cachedGetNode, dbSource)
                val replyId = message.replyId?.takeIf { it != 0 }
                val originalMessage = replyId?.let { replyMap[it] }?.toMessage(cachedGetNode, dbSource)
                if (originalMessage != null) message.copy(originalMessage = originalMessage) else message
            }
        }

    override fun getMessagesFromPaged(contact: String, getNode: suspend (String?) -> Node): Flow<PagingData<Message>> =
        pagedMessages(contact, getNode) { dao -> dao.getMessagesFromPaged(contact) }

    override fun getMessagesFromPaged(
        contactKey: String,
        showFiltered: Boolean,
        getNode: suspend (String?) -> Node,
    ): Flow<PagingData<Message>> = filteredPagedMessages(contactKey, showFiltered, getNode) { dao, includeFiltered ->
        dao.getMessagesFromPaged(contactKey, includeFiltered)
    }

    /**
     * Pages the generations of the active database: every [currentDb] emission runs [generation], and every generation
     * presents a static empty [PagingData] before its own page pipeline starts, so rows already on screen — the
     * previous database's rows on a switch, or the replaced collection's rows when a contact or show-filtered switch
     * restarts the collection — leave the screen immediately, even when the generation's first page is still loading,
     * never arrives at all, or its settings prerequisite ends without a value. A collection starts against an empty
     * screen, so its clearing page is the presentation the screen already shows, not a visible flicker.
     */
    private fun pagedMessageGenerations(
        generation: (MeshtasticDatabase) -> Flow<PagingData<Message>>,
    ): Flow<PagingData<Message>> = flow {
        emitAll(
            dbManager.currentDb.flatMapLatest { database ->
                flow<PagingData<Message>> {
                    emit(PagingData.empty())
                    emitAll(generation(database))
                }
            },
        )
    }

    private fun pagedMessages(
        contactKey: String,
        getNode: suspend (String?) -> Node,
        pagingSource: (PacketDao) -> PagingSource<Int, PacketEntity>,
    ): Flow<PagingData<Message>> = pagedMessageGenerations { database ->
        // Capture the database; never poll currentDb.value here, or the pager stays latched on the
        // database that was active when the flow was first collected.
        val dao = database.packetDao()
        Pager(
            config =
            PagingConfig(
                pageSize = MESSAGES_PAGE_SIZE,
                enablePlaceholders = false,
                initialLoadSize = MESSAGES_PAGE_SIZE,
            ),
            pagingSourceFactory = { pagingSource(dao) },
        )
            // Decoration lives inside the generation so reply parents come from the same database as
            // the emission they decorate, even when an in-flight generation is still presenting
            // after the active database has switched.
            .flow
            .map { pagingData -> decorateReplyParents(pagingData, database, getNode, contactKey) }
    }

    private fun filteredPagedMessages(
        contactKey: String,
        showFiltered: Boolean,
        getNode: suspend (String?) -> Node,
        pagingSource: (PacketDao, Boolean) -> PagingSource<Int, PacketEntity>,
    ): Flow<PagingData<Message>> {
        // The screen toggle decides what the query includes on its own, so it never reads the
        // conversation's settings: a stalled, failing or unreadable settings flow can neither delay
        // nor stop this pager, and each generation still starts on its own database's rows.
        if (showFiltered) return pagedMessages(contactKey, getNode) { dao -> pagingSource(dao, true) }

        return flow {
            coroutineScope {
                val settings = PagedSettingsHub()
                val settingsJob = launch(start = CoroutineStart.LAZY) { observePagedSettings(contactKey, settings) }
                var started = false
                try {
                    emitAll(
                        dbManager.currentDb.flatMapLatest { database ->
                            flow<PagingData<Message>> {
                                val firstGeneration = !started
                                if (firstGeneration) started = true
                                val visit = settings.beginGeneration(database)
                                emit(PagingData.empty())
                                if (firstGeneration) settingsJob.start()
                                emitAll(
                                    settingsDrivenPagedMessages(
                                        visit,
                                        settings,
                                        contactKey,
                                        getNode,
                                        pagingSource,
                                    ),
                                )
                            }
                        },
                    )
                } finally {
                    settingsJob.cancel()
                }
            }
        }
    }

    /**
     * The single settings observation of one filtered paging request. It owns the provider's per-collection pool
     * recovery budget across database switches and in-place replacements, so a replacement pool cannot reset the
     * consecutive no-value limit. Values are tagged with their database identity and a latch that stays live while the
     * provider collects that query; [PagedSettingsHub] accepts a live latch, a latch whose query completed normally
     * after publishing its last value, or the current terminal failure, while a new latch supersedes any retained
     * completion. A canceled visit therefore cannot replay settings when its database returns while a still-live latch
     * survives a conflated switch rollback. A terminal failure belonging to a database that is no longer current is
     * ignored rather than failing the new database. A current database's recoverable failure reports one failure and
     * retries observation of the same database after a short bounded delay for a limited number of attempts; a failure
     * that stays current after the retry budget or a non-recoverable failure waits for a database publication after
     * that observation started before observing again, so the failed database is not retried indefinitely. Every
     * publication advances the provider's monotonic revision, so a rapid switch away and back still re-observes the
     * current database even when the intermediate database was conflated before this observer resumed. Each pager
     * generation begins a unique visit token; the inner observation restarts a fresh settings read for each visit to
     * its database, so a returning database is read afresh even when the outer observation conflated an intermediate
     * database, while the request's recovery budget keeps running untouched.
     */
    @Suppress("TooGenericExceptionCaught")
    private suspend fun observePagedSettings(contactKey: String, settings: PagedSettingsHub) {
        val requestJob = currentCoroutineContext()[Job]
        var retryDatabase: MeshtasticDatabase? = null
        var retryAttempts = 0
        while (true) {
            var observedDatabase: MeshtasticDatabase? = null
            var observationRevision = dbManager.currentDbRevision.value
            try {
                dbManager
                    .observeCurrentDb("PacketRepository.filteredPagedMessages") { db ->
                        // Bind the publication revision before starting this database's settings read so a
                        // publication that lands while the read unwinds still ends a terminal failure wait.
                        observationRevision = dbManager.currentDbRevision.value
                        observedDatabase = db
                        observeSettingsOnDatabase(db, contactKey, settings, requestJob)
                    }
                    .collect {}
                // Ordinary completion keeps the last presented page valid; only a different database
                // publication asks for a fresh observation.
                retryDatabase = null
                retryAttempts = 0
                val current = dbManager.currentDb.value
                if (observedDatabase == null || observedDatabase === current) {
                    dbManager.currentDb.first { database -> database !== current }
                }
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (error: Exception) {
                val observed = observedDatabase
                val current = dbManager.currentDb.value
                if (observed != null && observed !== current) {
                    // The failed latch belonged to a database that is no longer current. Do not fail the
                    // newly published database; observe it from this same request.
                    retryDatabase = null
                    retryAttempts = 0
                    continue
                }
                val failedDatabase = observed ?: current
                if (retryDatabase !== failedDatabase) {
                    retryDatabase = failedDatabase
                    retryAttempts = 0
                }
                if (settings.hasPublishedSettings(failedDatabase)) {
                    retryAttempts = 0
                }
                Logger.w(error) { "Paged settings observation failed for the current database" }
                // Publish the failure as a null filter so the generation presents its empty page
                // instead of inheriting the last successful filter. A recoverable failure retries the same
                // database after a short bounded delay, aborting immediately if another database is published.
                settings.fail(failedDatabase)
                if (isTransientSettingsFailure(error) && retryAttempts < MAX_SETTINGS_RETRY_ATTEMPTS) {
                    retryAttempts += 1
                    if (awaitSettingsRetryOrReplacement(failedDatabase)) {
                        retryDatabase = null
                        retryAttempts = 0
                        settings.clearFailure(failedDatabase)
                    }
                } else {
                    // After the retry budget or for a non-recoverable failure, wait for a database publication after
                    // this observation started before observing again so the failed database is not retried here.
                    // The monotonic revision preserves a switch away and back that currentDb's conflated value would
                    // hide and treats a publication that already landed during the failing read as a reason to
                    // reobserve immediately.
                    dbManager.currentDbRevision.first { revision -> revision > observationRevision }
                    retryDatabase = null
                    retryAttempts = 0
                    settings.clearFailure(failedDatabase)
                }
            }
        }
    }

    /** Waits for the bounded settings retry delay unless another database replaces [failedDatabase] first. */
    private suspend fun awaitSettingsRetryOrReplacement(failedDatabase: MeshtasticDatabase): Boolean =
        withTimeoutOrNull(SETTINGS_RETRY_DELAY_MS) {
            dbManager.currentDb.first { database -> database !== failedDatabase }
        } != null

    /**
     * Observes one database's contact settings for each visit to that database, retaining its latch until the flow
     * completes or the collector ends. Visits to other databases leave this database's read live for a conflated
     * rollback; a visit token captured when its read starts tags every value, so a read for a superseded visit cannot
     * stand in for the returning visit. Bound the first read of each visit, not just the first read of this
     * observation, so a stalled return uses the same recovery budget even if a switch was conflated.
     */
    private fun observeSettingsOnDatabase(
        database: MeshtasticDatabase,
        contactKey: String,
        settings: PagedSettingsHub,
        requestJob: Job?,
    ): Flow<ContactSettingsEntity?> = settings.visit
        .filterNotNull()
        .filter { visit -> visit.database === database }
        .flatMapLatest { visit ->
            flow {
                val latch = settings.startLatch(database)
                var retained = false
                var published = false
                try {
                    emitAll(
                        dbManager
                            .observeFirstEmissionOn(database, "PacketRepository.filteredPagedSettings") { db ->
                                db.packetDao().getContactSettingsFlow(contactKey)
                            }
                            .onEach { value ->
                                published = true
                                settings.publish(
                                    PagedSettingsRead(
                                        database = database,
                                        latchId = latch,
                                        includeFiltered = value?.filteringDisabled ?: false,
                                        visit = visit,
                                    ),
                                )
                            },
                    )
                    retained = true
                } catch (cancellation: CancellationException) {
                    // A downstream take(1) aborts this read while the request is live and this visit still
                    // current; treat it as normal completion after its value. A superseded visit, a cancelled
                    // request, or a read that never published must drop its latch instead.
                    if (requestJob?.isActive != true || !settings.isCurrentVisit(visit) || !published) {
                        throw cancellation
                    }
                    retained = true
                } finally {
                    if (retained) {
                        settings.completeLatch(database, latch)
                    } else {
                        settings.endLatch(database, latch)
                    }
                }
            }
        }

    /** Recoverable settings-read failures are transient SQLite or file I/O errors; stalls and corruption are not. */
    private fun isTransientSettingsFailure(error: Throwable): Boolean =
        generateSequence(error) { it.cause }.any { cause -> cause is SQLiteException || cause is IOException }

    private data class PagedSettingsRead(
        val database: MeshtasticDatabase,
        val latchId: Long,
        val includeFiltered: Boolean?,
        val visit: PagedSettingsVisit? = null,
    )

    /** A pager generation's visit to one database; identity makes a returning visit distinct from earlier ones. */
    private class PagedSettingsVisit(val database: MeshtasticDatabase)

    private class PagedSettingsHub {
        private val lock = SynchronizedObject()
        private val liveLatches = mutableListOf<Pair<MeshtasticDatabase, Long>>()
        private var completedLatch: Pair<MeshtasticDatabase, Long>? = null
        private var failure: PagedSettingsRead? = null
        private var nextLatch = 0L
        private val _visit = MutableStateFlow<PagedSettingsVisit?>(null)
        val visit: StateFlow<PagedSettingsVisit?> = _visit
        private val _latest = MutableStateFlow<PagedSettingsRead?>(null)
        val latest: StateFlow<PagedSettingsRead?> = _latest

        fun beginGeneration(database: MeshtasticDatabase): PagedSettingsVisit {
            val visit = PagedSettingsVisit(database)
            synchronized(lock) {
                val failed = failure
                if (failed != null && failed.database !== database) failure = null
            }
            _visit.value = visit
            return visit
        }

        fun startLatch(database: MeshtasticDatabase): Long = synchronized(lock) {
            completedLatch = null
            val latch = ++nextLatch
            liveLatches += database to latch
            latch
        }

        fun completeLatch(database: MeshtasticDatabase, latch: Long) {
            synchronized(lock) {
                liveLatches.removeAll { it.first === database && it.second == latch }
                completedLatch = database to latch
            }
        }

        fun endLatch(database: MeshtasticDatabase, latch: Long) {
            synchronized(lock) { liveLatches.removeAll { it.first === database && it.second == latch } }
        }

        fun publish(read: PagedSettingsRead) {
            val live =
                synchronized(lock) {
                    liveLatches.any { it.first === read.database && it.second == read.latchId }
                }
            if (live) _latest.value = read
        }

        fun accepts(read: PagedSettingsRead, visit: PagedSettingsVisit): Boolean = synchronized(lock) {
            when {
                read.database !== visit.database -> false

                read.includeFiltered == null -> failure?.latchId == read.latchId

                else ->
                    read.visit === visit &&
                        (
                            liveLatches.any { it.first === read.database && it.second == read.latchId } ||
                                completedLatch?.let { it.first === read.database && it.second == read.latchId } == true
                            )
            }
        }

        /** Whether [visit] is still the pager generation's active visit. */
        fun isCurrentVisit(visit: PagedSettingsVisit): Boolean = _visit.value === visit

        fun fail(database: MeshtasticDatabase) {
            val read =
                synchronized(lock) {
                    liveLatches.removeAll { it.first === database }
                    if (completedLatch?.first === database) completedLatch = null
                    PagedSettingsRead(database, ++nextLatch, includeFiltered = null).also { failure = it }
                }
            _latest.value = read
        }

        fun clearFailure(database: MeshtasticDatabase) {
            synchronized(lock) {
                if (failure?.database === database) failure = null
            }
        }

        /** Whether the hub's latest accepted read is a successful settings value for [database]. */
        fun hasPublishedSettings(database: MeshtasticDatabase): Boolean {
            val read = _latest.value ?: return false
            return read.database === database && read.includeFiltered != null
        }
    }

    /**
     * One database generation of the settings-driven filtered pager. The shared observation already owns the provider's
     * pool recovery policy, while this generation presents its clearing shell and consumes only settings tagged with
     * its own visit or the current failure tagged with its own database identity. A generation re-presenting a database
     * waits for the fresh read started for its visit instead of accepting a retained earlier value. A null filter is a
     * terminal settings failure and presents the empty page; ordinary completion leaves the last value accepted in
     * [PagedSettingsHub], retaining the live pager.
     */
    private fun settingsDrivenPagedMessages(
        visit: PagedSettingsVisit,
        settings: PagedSettingsHub,
        contactKey: String,
        getNode: suspend (String?) -> Node,
        pagingSource: (PacketDao, Boolean) -> PagingSource<Int, PacketEntity>,
    ): Flow<PagingData<Message>> {
        val database = visit.database
        val dao = database.packetDao()
        return settings.latest
            .filterNotNull()
            .filter { read -> settings.accepts(read, visit) }
            .map { read -> read.includeFiltered }
            .distinctUntilChanged()
            .flatMapLatest { includeFiltered ->
                if (includeFiltered == null) {
                    flowOf(PagingData.empty<Message>())
                } else {
                    Pager(
                        config =
                        PagingConfig(
                            pageSize = MESSAGES_PAGE_SIZE,
                            enablePlaceholders = false,
                            initialLoadSize = MESSAGES_PAGE_SIZE,
                        ),
                        pagingSourceFactory = { pagingSource(dao, includeFiltered) },
                    )
                        // Decoration lives inside the generation so reply parents come from the same
                        // database as the emission they decorate, even when an in-flight generation
                        // is still presenting after the active database has switched.
                        .flow
                        .map { pagingData -> decorateReplyParents(pagingData, database, getNode, contactKey) }
                }
            }
    }

    private fun decorateReplyParents(
        pagingData: PagingData<PacketEntity>,
        database: MeshtasticDatabase,
        getNode: suspend (String?) -> Node,
        contactKey: String,
    ): PagingData<Message> {
        val cachedGetNode = memoize(getNode)
        val replyCache = mutableMapOf<Int, PacketEntity?>()
        return pagingData.map { packet ->
            // The token comes from the generation's own captured database, never from currentDb: an in-flight
            // generation can still be presenting while another database is already published.
            val message = packet.toMessage(cachedGetNode, database.source)
            val replyId = message.replyId?.takeIf { it != 0 }
            val originalMessage =
                replyId
                    ?.let { id -> replyCache.getOrPut(id) { getReplyParent(database, id, contactKey) } }
                    ?.toMessage(cachedGetNode, database.source)
            if (originalMessage != null) message.copy(originalMessage = originalMessage) else message
        }
    }

    override suspend fun updateMessageStatus(d: DataPacket, m: MessageStatus) {
        withContext(dispatchers.io) {
            dbManager.withDb { database -> queuedSettlement.updateMessageStatusByKey(database, d, m) }
        }
    }

    override suspend fun updateMessageStatus(id: PersistedPacketId, status: MessageStatus) {
        withContext(dispatchers.io) {
            dbManager.withDb { database -> queuedSettlement.updateMessageStatusByPersistedId(database, id, status) }
        }
    }

    override suspend fun claimQueuedPacket(id: PersistedPacketId, expectedOwner: String?): QueuedClaim =
        withContext(dispatchers.io + NonCancellable) {
            dbManager.withDb { queuedSettlement.claimQueuedPacket(it, id, expectedOwner) } ?: QueuedClaim.Unavailable
        }

    override suspend fun claimQueuedPacketByPacketIdIfUnique(packetId: Int, expectedOwner: String?): QueuedClaim =
        withContext(dispatchers.io + NonCancellable) {
            dbManager.withDb {
                queuedSettlement.claimQueuedPacketByPacketIdIfUnique(it, packetId, expectedOwner)
            } ?: QueuedClaim.Unavailable
        }

    override suspend fun rollbackEnroutePacket(
        claim: QueuedClaim.Claimed,
        refusedBeforeSend: Boolean,
    ): QueuedSettlementOutcome = withContext(dispatchers.io + NonCancellable) {
        queuedSettlement.rollbackEnroutePacket(claim, refusedBeforeSend)
    }

    override suspend fun markQueuedPacketFailed(claim: QueuedClaim.Claimed): QueuedSettlementOutcome =
        withContext(dispatchers.io + NonCancellable) { queuedSettlement.markQueuedPacketFailed(claim) }

    override suspend fun awaitQueuedSendRecovery(id: PersistedPacketId, ownerToken: String): Boolean =
        queuedSettlement.awaitQueuedSendRecovery(id, ownerToken)

    override suspend fun updateOutgoingMessageStatus(packet: MeshPacket, status: MessageStatus): PersistedPacketId? =
        withContext(dispatchers.io) {
            dbManager
                .withDb { database -> queuedSettlement.updateOutgoingMessageStatus(database, packet, status) }
                ?.let { PersistedPacketId(it.myNodeNum, it.uuid) }
        }

    override suspend fun resolveOutgoingPacket(packet: MeshPacket): PersistedPacket? = dbManager
        .withReadDb { it.packetDao().resolveOutgoingPacket(packet) }
        ?.let { stored -> PersistedPacket(PersistedPacketId(stored.myNodeNum, stored.uuid), stored.data) }

    override suspend fun applyOutgoingQueueStatus(
        packet: MeshPacket,
        status: MessageStatus,
        source: DatabaseSource,
        routingError: Int?,
        expectedAttempt: QueuedSendAttempt?,
    ): OutgoingQueueStatusResult = withContext(dispatchers.io + NonCancellable) {
        dbManager.withDb { database ->
            if (database.source.sameStorageKey != source.sameStorageKey) {
                return@withDb OutgoingQueueStatusResult.ForeignStorage
            }
            when (
                val outcome =
                    queuedSettlement.applyOutgoingQueueStatus(
                        database,
                        packet,
                        status,
                        routingError,
                        expectedAttempt,
                    )
            ) {
                is QueuedStatusOutcome.Resolved ->
                    OutgoingQueueStatusResult.Resolved(
                        PersistedPacket(
                            PersistedPacketId(outcome.stored.myNodeNum, outcome.stored.uuid),
                            outcome.stored.data,
                        ),
                    )

                QueuedStatusOutcome.Stale -> OutgoingQueueStatusResult.StaleAttempt

                QueuedStatusOutcome.Unresolved -> OutgoingQueueStatusResult.Unresolved
            }
        } ?: OutgoingQueueStatusResult.Unresolved
    }

    override suspend fun applyOutgoingReactionQueueStatus(
        packetId: Int,
        status: MessageStatus,
        source: DatabaseSource,
        routingError: Int?,
    ): OutgoingReactionQueueStatusResult = withContext(dispatchers.io + NonCancellable) {
        dbManager.withDb { database ->
            if (database.source.sameStorageKey != source.sameStorageKey) {
                return@withDb OutgoingReactionQueueStatusResult.ForeignStorage
            }
            database.packetDao().applyOutgoingReactionQueueStatus(packetId, status, routingError)?.let { entity ->
                OutgoingReactionQueueStatusResult.Resolved(
                    PersistedReaction(
                        id = PersistedReactionId(entity.myNodeNum, entity.replyId, entity.userId, entity.emoji),
                        reaction = entity.toReaction { null },
                    ),
                )
            } ?: OutgoingReactionQueueStatusResult.Unresolved
        } ?: OutgoingReactionQueueStatusResult.Unresolved
    }

    override suspend fun updateMessageId(d: DataPacket, id: Int) {
        withContext(dispatchers.io) { dbManager.withDb { it.packetDao().updateMessageId(d, id) } }
    }

    override suspend fun setMessageTranslation(uuid: Long, translatedText: String, source: DatabaseSource?) {
        withContext(dispatchers.io) {
            dbManager.withDb { database ->
                if (database.source == source) database.packetDao().setTranslation(uuid, translatedText)
            }
        }
    }

    override suspend fun setShowTranslated(uuid: Long, showTranslated: Boolean, source: DatabaseSource?) {
        withContext(dispatchers.io) {
            dbManager.withDb { database ->
                if (database.source == source) database.packetDao().setShowTranslated(uuid, showTranslated)
            }
        }
    }

    override suspend fun getPacketById(id: Int): DataPacket? =
        dbManager.withReadDb { it.packetDao().getPacketById(id) }?.data

    override suspend fun getPacketByPacketId(packetId: Int): DataPacket? =
        dbManager.withReadDb { it.packetDao().getPacketByPacketId(packetId) }?.packet?.data

    override suspend fun getPacketByPacketIdIfUnique(packetId: Int): DataPacket? =
        dbManager.withReadDb { it.packetDao().findPacketsWithId(packetId) }.singleOrNull()?.data

    override suspend fun getPacketByPersistedId(id: PersistedPacketId): DataPacket? =
        dbManager.withReadDb { it.packetDao().getPacketByPersistedId(id.myNodeNum, id.uuid) }?.data

    private suspend fun getReplyParent(
        database: MeshtasticDatabase,
        packetId: Int,
        contactKey: String,
    ): PacketEntity? = dbManager.withReadDb { active ->
        // A retained generation whose read target has moved on is retired: omit its preview rather
        // than attaching a colliding parent from the newly active radio or touching a closed pool.
        if (active !== database) return@withReadDb null
        withContext(dispatchers.io) {
            active.packetDao().getPacketsByPacketIdAndContact(packetId, contactKey).singleOrNull()
        }
    }

    private suspend fun batchGetReplyParents(
        database: MeshtasticDatabase,
        ids: List<Int>,
        contactKey: String,
    ): Map<Int, PacketEntity> = if (ids.isEmpty()) {
        emptyMap()
    } else {
        // Same retirement rule as the paged preview: a retained generation whose read target has moved on omits
        // its
        // reply parents rather than attaching rows from the newly active radio or touching a closed pool. The
        // read
        // stays batched — one admitted pass over all chunked ids per emission, never per-row.
        dbManager.withReadDb { active ->
            if (active !== database) return@withReadDb null
            withContext(dispatchers.io) {
                ids.chunked(NodeInfoDao.MAX_BIND_PARAMS)
                    .flatMap { active.packetDao().getPacketsByPacketIdsAndContact(it, contactKey) }
                    .groupBy { it.packet.packetId }
                    .mapNotNull { (packetId, candidates) -> candidates.singleOrNull()?.let { packetId to it } }
                    .toMap()
            }
        }
    }
        .orEmpty()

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

    override suspend fun update(packet: DataPacket, routingError: Int): Unit = withContext(dispatchers.io) {
        dbManager.withDb { database -> queuedSettlement.updatePacketByKey(database, packet, routingError) }
    }

    override suspend fun insertReaction(reaction: Reaction, myNodeNum: Int) {
        withContext(dispatchers.io) { dbManager.withDb { it.packetDao().insert(reaction.toEntity(myNodeNum)) } }
    }

    override suspend fun insertLocalReaction(reaction: Reaction, myNodeNum: Int, source: DatabaseSource?) {
        withContext(dispatchers.io) {
            // Identity is re-verified against the database the insert is admitted to, so a reaction captured on one
            // database can never land on a replacement database's row that reused its packet id.
            dbManager.withDb { database ->
                if (database.source == source) database.packetDao().insert(reaction.toEntity(myNodeNum))
            }
        }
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

    override val currentMessageSource: Flow<DatabaseSource> = dbManager.currentDb.map { it.source }

    override suspend fun activeSource(): DatabaseSource =
        // Admission authority for pre-send refusals: a plain read, never held past the call.
        dbManager.withReadDb { it.source }

    override suspend fun deleteMessages(uuidList: List<Long>, source: DatabaseSource?) {
        withContext(dispatchers.io) {
            // Identity is re-verified against the database the write is admitted to, so a token captured under the
            // database that supplied the rows can never delete another database's rows reusing the same uuid.
            dbManager.withDb { database ->
                if (database.source == source) {
                    queuedSettlement.withDatabaseLock(database) {
                        database.packetDao().deleteMessagesAtomic(uuidList)
                        val deleted = uuidList.toSet()
                        queuedOwnership.forgetOwnedRows(database.queuedOwner) { it.uuid in deleted }
                    }
                }
            }
        }
    }

    override suspend fun resendMessage(uuid: Long, packetId: Int, source: DatabaseSource?): PersistedQueuedPacket? =
        withContext(dispatchers.io + NonCancellable) {
            queuedSettlement.resendMessage(uuid, packetId, source)
        }

    override suspend fun deleteContacts(contactList: List<String>) {
        if (contactList.isEmpty()) return
        withContext(dispatchers.io) {
            dbManager.withDb { database ->
                queuedSettlement.withDatabaseLock(database) {
                    val deletedRows = database.packetDao().deleteContacts(contactList)
                    if (deletedRows.isNotEmpty()) {
                        val deletedIds = deletedRows.map { PersistedPacketId(it.myNodeNum, it.uuid) }.toSet()
                        queuedOwnership.forgetOwnedRows(database.queuedOwner) { it in deletedIds }
                    }
                }
            }
        }
    }

    override suspend fun deleteWaypoint(id: Int) {
        withContext(dispatchers.io) { dbManager.withDb { it.packetDao().deleteWaypoint(id) } }
    }

    suspend fun delete(packet: RoomPacket) {
        withContext(dispatchers.io) {
            dbManager.withDb { database ->
                queuedSettlement.withDatabaseLock(database) {
                    database.packetDao().delete(packet)
                    val id = PersistedPacketId(packet.myNodeNum, packet.uuid)
                    queuedOwnership.forgetOwnedRows(database.queuedOwner) { it == id }
                }
            }
        }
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

    override suspend fun setDraft(contactKey: String, draft: String, source: DatabaseSource?): Boolean {
        var admitted = false
        withContext(dispatchers.io) {
            // The token is re-verified inside the admitted handle: a debounced flush captured under one database can
            // never enter the replacement database that answers the same contact key, whichever db is current when
            // the delay elapses or the write resumes.
            dbManager.withDb { database ->
                if (database.source == source) {
                    database.packetDao().setDraft(contactKey, draft)
                    admitted = true
                }
            }
        }
        return admitted
    }

    override suspend fun getDraft(contactKey: String, source: DatabaseSource?): String? = dbManager.withReadDb {
        if (it.source == source) it.packetDao().getDraft(contactKey) ?: "" else null
    }

    override suspend fun setPinned(contactKeys: List<String>, pinned: Boolean) {
        withContext(dispatchers.io) { dbManager.withDb { it.packetDao().setPinned(contactKeys, pinned) } }
    }

    override suspend fun markContactUnread(contactKey: String) {
        withContext(dispatchers.io) { dbManager.withDb { it.packetDao().markContactUnread(contactKey) } }
    }

    override suspend fun clearPacketDB() {
        withContext(dispatchers.io) {
            dbManager.withDb { database ->
                queuedSettlement.withDatabaseLock(database) {
                    val deletedRows = database.packetDao().deleteAll()
                    if (deletedRows.isNotEmpty()) {
                        val deletedIds = deletedRows.map { PersistedPacketId(it.myNodeNum, it.uuid) }.toSet()
                        queuedOwnership.forgetOwnedRows(database.queuedOwner) { it in deletedIds }
                    }
                }
            }
        }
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
                            // The token of the database this emission was mapped from, so a captured search result
                            // can never navigate to a replacement row that reused its uuid.
                            source = db.source,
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

        /** Short delay between retries of a transient settings observation failure. */
        private const val SETTINGS_RETRY_DELAY_MS = 500L

        /** Consecutive transient settings observation retries allowed for one database before waiting for a switch. */
        private const val MAX_SETTINGS_RETRY_ATTEMPTS = 3
    }
}
