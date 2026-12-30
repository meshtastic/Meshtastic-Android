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

import androidx.room3.immediateTransaction
import androidx.room3.useWriterConnection
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.meshtastic.core.database.DatabaseProvider
import org.meshtastic.core.database.MeshtasticDatabase
import org.meshtastic.core.database.dao.ClaimedQueuedPacket
import org.meshtastic.core.database.dao.PacketDao
import org.meshtastic.core.model.ContactKey
import org.meshtastic.core.model.DatabaseSource
import org.meshtastic.core.model.MessageStatus
import org.meshtastic.core.repository.DatabaseOwner
import org.meshtastic.core.repository.PersistedPacket
import org.meshtastic.core.repository.PersistedPacketId
import org.meshtastic.core.repository.PersistedQueuedPacket
import org.meshtastic.core.repository.QueuedClaim
import org.meshtastic.core.repository.QueuedSettlementOutcome
import org.meshtastic.proto.MeshPacket
import org.meshtastic.core.database.entity.Packet as RoomPacket

/**
 * Queued-send lifecycle against one repository's [QueuedSendOwnership] registry: enumeration, claims, timeout
 * settlement, outgoing status settlement, rollback of a refused send, failure settlement, and resends. Operations
 * against one live database pool serialize on that pool's own lock, so an abandoned callback holding a replaced pool's
 * lock cannot block replacement-pool work; database mutations re-check the admitted pool inside an immediate write
 * transaction so a late old completion cannot overwrite a replacement pool's settled rows. Each operation settles
 * pending recoveries and consults or rebinds ownership only while its database is still current.
 */
@Suppress("TooManyFunctions") // One settlement entry point per PacketRepository queued-send operation.
internal class QueuedSendSettlement(
    private val dbManager: DatabaseProvider,
    private val ownership: QueuedSendOwnership,
) {
    private class PoolLock {
        var users: Int = 0
        val mutex = Mutex()
    }

    private val lockGuard = SynchronizedObject()
    private val databaseLocks = mutableMapOf<MeshtasticDatabase, PoolLock>()

    private suspend fun <T> withDatabaseLock(database: MeshtasticDatabase, block: suspend () -> T): T {
        val poolLock =
            synchronized(lockGuard) {
                val current = dbManager.currentDb.value
                val stale =
                    databaseLocks.keys.filter { key ->
                        key !== current && databaseLocks[key]?.users == 0
                    }
                stale.forEach { key -> databaseLocks.remove(key) }
                databaseLocks.getOrPut(database) { PoolLock() }.also { lock -> lock.users += 1 }
            }
        try {
            return poolLock.mutex.withLock { block() }
        } finally {
            synchronized(lockGuard) {
                poolLock.users -= 1
                if (
                    poolLock.users == 0 &&
                    dbManager.currentDb.value !== database &&
                    databaseLocks[database] === poolLock
                ) {
                    databaseLocks.remove(database)
                }
            }
        }
    }

    private sealed interface FencedResult<out T> {
        data class Applied<T>(val value: T) : FencedResult<T>

        data object Superseded : FencedResult<Nothing>
    }

    private suspend fun <T> MeshtasticDatabase.fencedWrite(block: suspend (PacketDao) -> T): FencedResult<T> {
        val database = this
        return database.useWriterConnection { transactor ->
            transactor.immediateTransaction {
                if (dbManager.currentDb.value !== database) {
                    FencedResult.Superseded
                } else {
                    FencedResult.Applied(block(database.packetDao()))
                }
            }
        }
    }

    private fun retireBindingsIfCurrent(
        database: MeshtasticDatabase,
        id: PersistedPacketId,
        attemptPacketId: Int,
        owner: DatabaseOwner,
        siblings: List<PersistedPacketId>,
    ) {
        if (dbManager.currentDb.value === database) {
            ownership.retireAttemptOwnershipBindings(id, attemptPacketId, owner, siblings)
        }
    }

    private fun deferRollback(claim: QueuedClaim.Claimed): QueuedSettlementOutcome = if (
        ownership.recordPendingRecovery(
            QueuedRecoveryKey(claim.id, claim.owner, claim.packet.id, claim.attemptToken),
            QueuedRecoveryOutcome.Requeue,
        )
    ) {
        QueuedSettlementOutcome.Deferred
    } else {
        QueuedSettlementOutcome.Rejected
    }

    private fun deferFailure(claim: QueuedClaim.Claimed): QueuedSettlementOutcome = if (
        ownership.recordPendingRecovery(
            QueuedRecoveryKey(claim.id, claim.owner, claim.packet.id, claim.attemptToken),
            QueuedRecoveryOutcome.Fail,
        )
    ) {
        QueuedSettlementOutcome.Deferred
    } else {
        QueuedSettlementOutcome.Rejected
    }

    /**
     * Runs one settled write against the admitted database pool. Admission, callback, and started-call timeout failures
     * retain the typed recovery obligation; cancellation records it and still propagates.
     */
    @Suppress("TooGenericExceptionCaught", "SwallowedException")
    private suspend fun runSettlement(
        onFailure: () -> QueuedSettlementOutcome,
        block: suspend (MeshtasticDatabase) -> QueuedSettlementOutcome,
    ): QueuedSettlementOutcome = try {
        dbManager.withDb { database ->
            withDatabaseLock(database) { runLockedSettlement(database, onFailure, block) }
        } ?: onFailure()
    } catch (cancellation: CancellationException) {
        onFailure()
        throw cancellation
    } catch (failure: Exception) {
        val outcome = onFailure()
        failure.cancellationCauseOrNull()?.let { throw it }
        outcome
    }

    private fun Throwable.cancellationCauseOrNull(): CancellationException? =
        generateSequence(this) { it.cause }.filterIsInstance<CancellationException>().firstOrNull()

    @Suppress("TooGenericExceptionCaught", "SwallowedException")
    private suspend fun runLockedSettlement(
        database: MeshtasticDatabase,
        onFailure: () -> QueuedSettlementOutcome,
        block: suspend (MeshtasticDatabase) -> QueuedSettlementOutcome,
    ): QueuedSettlementOutcome = try {
        block(database)
    } catch (cancellation: CancellationException) {
        onFailure()
        throw cancellation
    } catch (_: Exception) {
        onFailure()
    }

    /** A requeued resend row together with the sibling rows needed to retire its previous attempt binding. */
    private data class RequeuedResend(
        val original: RoomPacket,
        val id: PersistedPacketId,
        val retirement: List<PersistedPacketId>?,
    )

    /** Enumerates QUEUED rows of [database], settling recoveries first and recording the rows it read. */
    suspend fun queuedPackets(database: MeshtasticDatabase): List<PersistedQueuedPacket> = withDatabaseLock(database) {
        ownership.applyPendingRecoveries(database, database.queuedOwner)
        val rows = database.packetDao().getAllPersistedPackets().filter { it.data.status == MessageStatus.QUEUED }
        ownership.recordQueuedSendOwner(
            database,
            rows.associate { PersistedPacketId(it.myNodeNum, it.uuid) to it.data.id },
        )
        val token = database.queuedOwner.opaqueToken()
        rows.map { PersistedQueuedPacket(PersistedPacketId(it.myNodeNum, it.uuid), token) }
    }

    /** Enumerates ENROUTE rows of [database] after settling its pending recoveries. */
    suspend fun enroutePackets(database: MeshtasticDatabase): List<PersistedPacket> = withDatabaseLock(database) {
        ownership.applyPendingRecoveries(database, database.queuedOwner)
        val owner = database.queuedOwner
        database
            .packetDao()
            .getAllPersistedPackets()
            .filter { it.data.status == MessageStatus.ENROUTE }
            .map { row ->
                val id = PersistedPacketId(row.myNodeNum, row.uuid)
                PersistedPacket(
                    id = id,
                    packet = row.data,
                    attemptToken = ownership.activeClaimToken(id, owner) ?: 0L,
                )
            }
    }

    /** Times a claimed send out unless a pending recovery obligation already owns the row's settlement. */
    suspend fun timeOutEnroutePacket(
        database: MeshtasticDatabase,
        id: PersistedPacketId,
        packetId: Int,
        routingError: Int,
        expectedAttemptToken: Long?,
    ): Boolean = withDatabaseLock(database) {
        val owner = database.queuedOwner
        if (ownership.hasPendingRecovery(id, owner)) {
            return@withDatabaseLock false
        }
        val expectedToken = expectedAttemptToken?.takeIf { it != 0L }
        if (expectedToken == null) {
            if (ownership.activeClaimToken(id, owner) != null) return@withDatabaseLock false
        } else if (!ownership.isCurrentAttempt(id, owner, packetId, expectedToken)) {
            return@withDatabaseLock false
        }
        when (
            val result = database.fencedWrite { dao ->
                val timedOut = dao.timeOutEnroutePacket(id.myNodeNum, id.uuid, packetId, routingError)
                val retirement = ownership.retirementSiblingsIfRetire(dao, id, packetId)
                timedOut to retirement
            }
        ) {
            FencedResult.Superseded -> false

            is FencedResult.Applied -> {
                val (timedOut, retirement) = result.value
                if (timedOut && expectedToken != null) {
                    ownership.settleClaim(id, owner, packetId, expectedToken)
                }
                retirement?.let { siblings -> retireBindingsIfCurrent(database, id, packetId, owner, siblings) }
                timedOut
            }
        }
    }

    suspend fun claimQueuedPacket(
        database: MeshtasticDatabase,
        id: PersistedPacketId,
        expectedOwner: String?,
    ): QueuedClaim = withDatabaseLock(database) {
        val owner = database.queuedOwner
        if (expectedOwner != null && owner.opaqueToken() != expectedOwner) {
            return@withDatabaseLock if (ownership.hasPendingRecoveryForOwnerToken(id, null, expectedOwner)) {
                QueuedClaim.Deferred
            } else {
                QueuedClaim.Unavailable
            }
        }
        if (dbManager.currentDb.value !== database) {
            return@withDatabaseLock if (ownership.hasPendingRecovery(id, owner)) {
                QueuedClaim.Deferred
            } else {
                QueuedClaim.Unavailable
            }
        }
        val pending = ownership.pendingRecovery(id, owner)
        if (pending != null) {
            return@withDatabaseLock claimPendingRecovery(database, owner, id, pending)
        }
        val row =
            database.packetDao().getPacketByPersistedId(id.myNodeNum, id.uuid)?.takeUnless {
                ContactKey(it.contact_key).isRetired
            }
        ownership.settledClaim(database, owner, row, ownership.snapshot().rowOwner(id)) {
            when (val result = database.fencedWrite { dao -> dao.claimQueuedPacket(id.myNodeNum, id.uuid) }) {
                FencedResult.Superseded -> null
                is FencedResult.Applied -> result.value
            }
        }
    }

    suspend fun claimQueuedPacketByPacketIdIfUnique(
        database: MeshtasticDatabase,
        packetId: Int,
        expectedOwner: String?,
    ): QueuedClaim = withDatabaseLock(database) {
        val owner = database.queuedOwner
        if (expectedOwner != null && owner.opaqueToken() != expectedOwner) {
            return@withDatabaseLock if (ownership.hasPendingRecoveryForOwnerToken(null, packetId, expectedOwner)) {
                QueuedClaim.Deferred
            } else {
                QueuedClaim.Unavailable
            }
        }
        if (dbManager.currentDb.value !== database) {
            return@withDatabaseLock if (
                ownership.hasPendingRecoveryForOwnerToken(null, packetId, owner.opaqueToken())
            ) {
                QueuedClaim.Deferred
            } else {
                QueuedClaim.Unavailable
            }
        }
        val row =
            database.packetDao().findPacketsWithId(packetId).singleOrNull()?.takeUnless {
                ContactKey(it.contact_key).isRetired
            }
        val rowId = row?.let { PersistedPacketId(it.myNodeNum, it.uuid) }
        val pending = rowId?.let { ownership.pendingRecovery(it, owner) }
        if (row != null && rowId != null && pending != null) {
            return@withDatabaseLock claimPendingRecovery(database, owner, rowId, pending, legacyPacketId = packetId)
        }
        ownership.settledClaim(database, owner, row, ownership.snapshot().meshOwner(packetId)) {
            when (val result = database.fencedWrite { dao -> dao.claimQueuedPacketByPacketIdIfUnique(packetId) }) {
                FencedResult.Superseded -> null
                is FencedResult.Applied -> result.value
            }
        }
    }

    private sealed interface PendingClaimWrite {
        data class Claimed(val claimed: ClaimedQueuedPacket) : PendingClaimWrite

        data object Handled : PendingClaimWrite

        data object Missing : PendingClaimWrite
    }

    private suspend fun claimPendingRecovery(
        database: MeshtasticDatabase,
        owner: DatabaseOwner,
        id: PersistedPacketId,
        pending: QueuedRecoveryInfo,
        legacyPacketId: Int? = null,
    ): QueuedClaim {
        val key = pending.key
        if (!ownership.isCurrentAttempt(id, key.owner, key.attemptPacketId, key.attemptToken)) {
            ownership.clearAttemptClaimState(id, key.owner, key.attemptPacketId, key.attemptToken)
            return QueuedClaim.Unavailable
        }
        return when (pending.outcome) {
            QueuedRecoveryOutcome.Requeue -> claimPendingRequeue(database, owner, id, key, legacyPacketId)
            QueuedRecoveryOutcome.Fail -> claimPendingFail(database, owner, id, key)
        }
    }

    @Suppress("ReturnCount") // Transaction lambda rejects invalid queued transitions via early returns.
    private suspend fun claimPendingRequeue(
        database: MeshtasticDatabase,
        owner: DatabaseOwner,
        id: PersistedPacketId,
        key: QueuedRecoveryKey,
        legacyPacketId: Int?,
    ): QueuedClaim =
        when (
            val result = database.fencedWrite { dao ->
                val row =
                    dao.getPacketByPersistedId(id.myNodeNum, id.uuid)?.takeUnless {
                        ContactKey(it.contact_key).isRetired
                    } ?: return@fencedWrite PendingClaimWrite.Missing
                if (row.data.status == MessageStatus.ENROUTE && row.packetId == key.attemptPacketId) {
                    if (!dao.rollbackEnroutePacket(id.myNodeNum, id.uuid, key.attemptPacketId)) {
                        return@fencedWrite PendingClaimWrite.Handled
                    }
                }
                val current =
                    dao.getPacketByPersistedId(id.myNodeNum, id.uuid) ?: return@fencedWrite PendingClaimWrite.Missing
                if (current.data.status != MessageStatus.QUEUED || current.packetId != key.attemptPacketId) {
                    return@fencedWrite PendingClaimWrite.Handled
                }
                val claimed =
                    if (legacyPacketId != null) {
                        dao.claimQueuedPacketByPacketIdIfUnique(legacyPacketId)?.takeIf {
                            it.packet.myNodeNum == id.myNodeNum && it.packet.uuid == id.uuid
                        } ?: return@fencedWrite PendingClaimWrite.Missing
                    } else {
                        dao.claimQueuedPacket(id.myNodeNum, id.uuid) ?: return@fencedWrite PendingClaimWrite.Missing
                    }
                if (claimed.packet.data.status == MessageStatus.QUEUED) {
                    PendingClaimWrite.Claimed(claimed)
                } else {
                    PendingClaimWrite.Handled
                }
            }
        ) {
            FencedResult.Superseded -> QueuedClaim.Deferred

            is FencedResult.Applied ->
                when (val write = result.value) {
                    is PendingClaimWrite.Claimed -> {
                        val packet = write.claimed.packet
                        val siblings =
                            write.claimed.queuedSiblings.map { sibling ->
                                PersistedPacketId(sibling.myNodeNum, sibling.uuid)
                            }
                        val attemptToken = ownership.acceptClaim(id, owner, packet.data.id, siblings)
                        QueuedClaim.Claimed(
                            persisted = PersistedPacket(id, packet.data, database.source, attemptToken = attemptToken),
                            owner = owner,
                        )
                    }

                    PendingClaimWrite.Handled -> {
                        ownership.clearAttemptClaimState(id, owner, key.attemptPacketId, key.attemptToken)
                        QueuedClaim.AlreadyHandled
                    }

                    PendingClaimWrite.Missing -> {
                        ownership.clearAttemptClaimState(id, owner, key.attemptPacketId, key.attemptToken)
                        QueuedClaim.Unavailable
                    }
                }
        }

    @Suppress("ReturnCount") // Transaction lambda rejects invalid queued transitions via early returns.
    private suspend fun claimPendingFail(
        database: MeshtasticDatabase,
        owner: DatabaseOwner,
        id: PersistedPacketId,
        key: QueuedRecoveryKey,
    ): QueuedClaim =
        when (
            val result = database.fencedWrite { dao ->
                val row =
                    dao.getPacketByPersistedId(id.myNodeNum, id.uuid)?.takeUnless {
                        ContactKey(it.contact_key).isRetired
                    } ?: return@fencedWrite null
                if (row.data.status == MessageStatus.ENROUTE && row.packetId == key.attemptPacketId) {
                    dao.failEnroutePacket(id.myNodeNum, id.uuid, key.attemptPacketId)
                }
                dao.getPacketByPersistedId(id.myNodeNum, id.uuid)
            }
        ) {
            FencedResult.Superseded -> QueuedClaim.Deferred

            is FencedResult.Applied -> {
                ownership.clearAttemptClaimState(id, owner, key.attemptPacketId, key.attemptToken)
                if (result.value == null) QueuedClaim.Unavailable else QueuedClaim.AlreadyHandled
            }
        }

    suspend fun awaitQueuedSendRecovery(id: PersistedPacketId, ownerToken: String): Boolean =
        ownership.awaitRecoveryOwner(id, ownerToken)

    suspend fun rollbackEnroutePacket(
        claim: QueuedClaim.Claimed,
        refusedBeforeSend: Boolean,
    ): QueuedSettlementOutcome {
        if (
            !refusedBeforeSend ||
            !ownership.isCurrentAttempt(claim.id, claim.owner, claim.packet.id, claim.attemptToken)
        ) {
            return QueuedSettlementOutcome.Rejected
        }
        return runSettlement(onFailure = { deferRollback(claim) }) { database ->
            settleRollback(database, claim)
        }
    }

    private suspend fun settleRollback(
        database: MeshtasticDatabase,
        claim: QueuedClaim.Claimed,
    ): QueuedSettlementOutcome {
        val id = claim.id
        val owner = database.queuedOwner
        val attemptPacketId = claim.packet.id
        if (!ownership.isCurrentAttempt(id, claim.owner, attemptPacketId, claim.attemptToken)) {
            return QueuedSettlementOutcome.Rejected
        }
        val direct = (claim.source != null && database.source == claim.source) || owner == claim.owner
        return if (!direct) {
            // A definite pre-send refusal from a database that is not current: keep its row identity, attempt,
            // and stable storage owner, never writing to the current database. The obligation is applied when
            // that storage is next current or reopened.
            deferRollback(claim)
        } else {
            when (
                val result = database.fencedWrite { dao ->
                    val restored = dao.rollbackEnroutePacket(id.myNodeNum, id.uuid, attemptPacketId)
                    val retirement =
                        if (restored) {
                            null
                        } else {
                            ownership.retirementSiblingsIfRetire(dao, id, attemptPacketId)
                        }
                    restored to retirement
                }
            ) {
                FencedResult.Superseded -> deferRollback(claim)

                is FencedResult.Applied -> {
                    val (restored, retirement) = result.value
                    if (restored) {
                        ownership.settleClaim(id, owner, attemptPacketId, claim.attemptToken)
                        ownership.recordQueuedSendOwner(database, mapOf(id to attemptPacketId))
                        QueuedSettlementOutcome.Applied
                    } else {
                        retirement?.let { siblings ->
                            retireBindingsIfCurrent(database, id, attemptPacketId, owner, siblings)
                        }
                        ownership.settleClaim(id, owner, attemptPacketId, claim.attemptToken)
                        QueuedSettlementOutcome.Rejected
                    }
                }
            }
        }
    }

    suspend fun markQueuedPacketFailed(claim: QueuedClaim.Claimed): QueuedSettlementOutcome {
        if (!ownership.isCurrentAttempt(claim.id, claim.owner, claim.packet.id, claim.attemptToken)) {
            return QueuedSettlementOutcome.Rejected
        }
        return runSettlement(onFailure = { deferFailure(claim) }) { database ->
            settleFailure(database, claim)
        }
    }

    private suspend fun settleFailure(
        database: MeshtasticDatabase,
        claim: QueuedClaim.Claimed,
    ): QueuedSettlementOutcome {
        val id = claim.id
        val owner = database.queuedOwner
        val attemptPacketId = claim.packet.id
        if (!ownership.isCurrentAttempt(id, claim.owner, attemptPacketId, claim.attemptToken)) {
            return QueuedSettlementOutcome.Rejected
        }
        val direct = (claim.source != null && database.source == claim.source) || owner == claim.owner
        return if (!direct) {
            deferFailure(claim)
        } else {
            when (
                val result = database.fencedWrite { dao ->
                    val failed = dao.failEnroutePacket(id.myNodeNum, id.uuid, attemptPacketId)
                    val retirement = ownership.retirementSiblingsIfRetire(dao, id, attemptPacketId)
                    failed to retirement
                }
            ) {
                FencedResult.Superseded -> deferFailure(claim)

                is FencedResult.Applied -> {
                    val (failed, retirement) = result.value
                    retirement?.let { siblings ->
                        retireBindingsIfCurrent(database, id, attemptPacketId, owner, siblings)
                    }
                    ownership.settleClaim(id, owner, attemptPacketId, claim.attemptToken)
                    if (failed) QueuedSettlementOutcome.Applied else QueuedSettlementOutcome.Rejected
                }
            }
        }
    }

    /** Admits an outgoing ACK/status write and retires the row's attempt ownership when it lands. */
    suspend fun updateOutgoingMessageStatus(
        database: MeshtasticDatabase,
        packet: MeshPacket,
        status: MessageStatus,
    ): RoomPacket? = withDatabaseLock(database) {
        when (
            val result = database.fencedWrite { dao ->
                val stored = dao.updateOutgoingMessageStatus(packet, status)
                val retirement = stored?.let { row ->
                    ownership.retirementSiblingsIfRetire(
                        dao,
                        PersistedPacketId(row.myNodeNum, row.uuid),
                        row.data.id,
                    )
                }
                stored to retirement
            }
        ) {
            FencedResult.Superseded -> null

            is FencedResult.Applied -> {
                val (stored, retirement) = result.value
                if (stored != null) {
                    val id = PersistedPacketId(stored.myNodeNum, stored.uuid)
                    if (retirement != null) {
                        retireBindingsIfCurrent(database, id, stored.data.id, database.queuedOwner, retirement)
                    }
                    if (status != MessageStatus.ENROUTE) {
                        ownership.clearClaimState(id, database.queuedOwner)
                    }
                }
                stored
            }
        }
    }

    /** Admits an outgoing queue-status write and retires the row's attempt ownership when it lands. */
    suspend fun applyOutgoingQueueStatus(
        database: MeshtasticDatabase,
        packet: MeshPacket,
        status: MessageStatus,
        routingError: Int?,
    ): RoomPacket? = withDatabaseLock(database) {
        when (
            val result = database.fencedWrite { dao ->
                val stored = dao.applyOutgoingQueueStatus(packet, status, routingError)
                val retirement = stored?.let { row ->
                    ownership.retirementSiblingsIfRetire(
                        dao,
                        PersistedPacketId(row.myNodeNum, row.uuid),
                        row.data.id,
                    )
                }
                stored to retirement
            }
        ) {
            FencedResult.Superseded -> null

            is FencedResult.Applied -> {
                val (stored, retirement) = result.value
                if (stored != null) {
                    val id = PersistedPacketId(stored.myNodeNum, stored.uuid)
                    if (retirement != null) {
                        retireBindingsIfCurrent(database, id, stored.data.id, database.queuedOwner, retirement)
                    }
                    if (status != MessageStatus.ENROUTE) {
                        ownership.clearClaimState(id, database.queuedOwner)
                    }
                }
                stored
            }
        }
    }

    /**
     * Requeues [uuid] in its owning storage and registers the resend, returning the immutable row identity and owner
     * token for the caller to hand to its queue. Missing rows, stale sources, and superseded writes return null;
     * pre-commit failures propagate.
     */
    suspend fun resendMessage(uuid: Long, packetId: Int, source: DatabaseSource?): PersistedQueuedPacket? =
        dbManager.withDb { database ->
            // The token is checked at the admitted write: a switch that completed before this resolved the uuid
            // against whatever is current now, and requeueing it would resend a replacement row that reused the uuid.
            if (database.source != source) return@withDb null
            withDatabaseLock(database) {
                requeueForResend(database, uuid, packetId, database.queuedOwner)
            }
        }

    private suspend fun requeueForResend(
        database: MeshtasticDatabase,
        uuid: Long,
        packetId: Int,
        owner: DatabaseOwner,
    ): PersistedQueuedPacket? {
        return when (
            val result = database.fencedWrite { dao ->
                val original = dao.requeueMessage(uuid, packetId) ?: return@fencedWrite null
                val id = PersistedPacketId(myNodeNum = original.myNodeNum, uuid = uuid)
                val retirement =
                    if (original.data.id != packetId && original.data.id != 0) {
                        ownership.retirementSiblingsIfRetire(dao, id, original.data.id)
                    } else {
                        null
                    }
                RequeuedResend(original, id, retirement)
            }
        ) {
            FencedResult.Superseded -> null

            is FencedResult.Applied ->
                result.value?.let { requeued -> registerResent(database, requeued, packetId, owner) }
        }
    }

    private fun registerResent(
        database: MeshtasticDatabase,
        requeued: RequeuedResend,
        packetId: Int,
        owner: DatabaseOwner,
    ): PersistedQueuedPacket {
        val original = requeued.original
        val id = requeued.id
        ownership.recordQueuedSendOwner(database, mapOf(id to packetId))
        if (original.data.id != packetId && original.data.id != 0) {
            requeued.retirement?.let { siblings ->
                retireBindingsIfCurrent(database, id, original.data.id, owner, siblings)
            }
        }
        return PersistedQueuedPacket(id, owner.opaqueToken())
    }
}
