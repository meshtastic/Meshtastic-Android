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
import co.touchlab.kermit.Logger
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.meshtastic.core.database.DatabaseProvider
import org.meshtastic.core.database.MeshtasticDatabase
import org.meshtastic.core.database.dao.ClaimedQueuedPacket
import org.meshtastic.core.database.dao.PacketDao
import org.meshtastic.core.database.dao.shouldApplyOutgoingQueueStatus
import org.meshtastic.core.model.ContactKey
import org.meshtastic.core.model.DataPacket
import org.meshtastic.core.model.DatabaseSource
import org.meshtastic.core.model.MessageStatus
import org.meshtastic.core.repository.DatabaseOwner
import org.meshtastic.core.repository.PersistedPacket
import org.meshtastic.core.repository.PersistedPacketId
import org.meshtastic.core.repository.PersistedQueuedPacket
import org.meshtastic.core.repository.QueuedClaim
import org.meshtastic.core.repository.QueuedSendAttempt
import org.meshtastic.core.repository.QueuedSettlementOutcome
import org.meshtastic.proto.MeshPacket
import org.meshtastic.core.database.entity.Packet as RoomPacket

/** Outcome of applying a queue-stage status through one repository settlement path. */
internal sealed interface QueuedStatusOutcome {
    data class Resolved(val stored: RoomPacket) : QueuedStatusOutcome

    data object Stale : QueuedStatusOutcome

    data object Unresolved : QueuedStatusOutcome
}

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

    /**
     * Runs [block] serialized on [database]'s pool admission lock. Claim validation and synchronous submit, queue
     * settlements and resends, and row-retiring deletions share this lock so none interleave on the same pool; work
     * against another database pool uses its own lock.
     */
    internal suspend fun <T> withDatabaseLock(database: MeshtasticDatabase, block: suspend () -> T): T {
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
                if (dbManager.currentDb.value !== database || !ownership.isOwnerLive(database.queuedOwner)) {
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
        attemptToken: Long,
    ) {
        if (dbManager.currentDb.value === database) {
            ownership.retireAttemptOwnershipBindings(id, attemptPacketId, owner, siblings, attemptToken)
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
     * Runs one settled write against the admitted database pool, converting every failed settlement write into
     * [onFailure]'s typed outcome instead of an exception. A failed write logs once at warning level with its
     * [operation], the claim's row UUID, and the failure type — never the exception message, attempt token, node
     * number, or payload — while the deferred or rejected obligation is recorded exactly once. Cancellation records the
     * obligation and still propagates, including when it arrives wrapped in the failure.
     */
    @Suppress("TooGenericExceptionCaught")
    private suspend fun runSettlement(
        claim: QueuedClaim.Claimed,
        operation: String,
        onFailure: () -> QueuedSettlementOutcome,
        block: suspend (MeshtasticDatabase) -> QueuedSettlementOutcome,
    ): QueuedSettlementOutcome = try {
        dbManager.withDb { database ->
            withDatabaseLock(database) { runLockedSettlement(database, claim, operation, onFailure, block) }
        } ?: onFailure()
    } catch (cancellation: CancellationException) {
        onFailure()
        throw cancellation
    } catch (failure: Exception) {
        val outcome = onFailure()
        failure.cancellationCauseOrNull()?.let { throw it }
        logSettlementFailure(claim, operation, failure)
        outcome
    }

    private fun Throwable.cancellationCauseOrNull(): CancellationException? =
        generateSequence(this) { it.cause }.filterIsInstance<CancellationException>().firstOrNull()

    /** Surfaces one failed settlement write by operation and row UUID, never tokens, node numbers, or payload text. */
    private fun logSettlementFailure(claim: QueuedClaim.Claimed, operation: String, failure: Exception) {
        Logger.w {
            "Queued send $operation for row ${claim.id.uuid} " +
                "settled without its database write after ${failure::class.simpleName}"
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private suspend fun runLockedSettlement(
        database: MeshtasticDatabase,
        claim: QueuedClaim.Claimed,
        operation: String,
        onFailure: () -> QueuedSettlementOutcome,
        block: suspend (MeshtasticDatabase) -> QueuedSettlementOutcome,
    ): QueuedSettlementOutcome = try {
        block(database)
    } catch (cancellation: CancellationException) {
        // Recorded once by runSettlement as the cancellation propagates out of the pool lock.
        throw cancellation
    } catch (failure: Exception) {
        // A cancellation wrapped in the write's failure propagates for runSettlement to record once; it is
        // never logged or settled inside the pool lock.
        failure.cancellationCauseOrNull()?.let { throw it }
        logSettlementFailure(claim, operation, failure)
        onFailure()
    }

    /** A requeued resend row together with the sibling rows needed to retire its previous attempt binding. */
    private data class RequeuedResend(
        val original: RoomPacket,
        val id: PersistedPacketId,
        val retirement: List<PersistedPacketId>?,
    )

    private data class OutgoingStatusApplication(
        val stored: RoomPacket?,
        val attempt: QueuedAttemptIdentity?,
        val retirement: List<PersistedPacketId>?,
        val stale: Boolean = false,
    )

    /**
     * Runs non-suspending [block] while [claim] still owns the active queued-send attempt in [database]'s storage and
     * [database] is still the published current database, serialized on that pool's admission lock. A requeue, reclaim,
     * or settlement on the same pool therefore cannot interleave between the validation and the synchronous submit in
     * [block]. Returns [block]'s result, or null when any identity component is stale.
     */
    suspend fun <T : Any> withCurrentQueuedClaim(
        database: MeshtasticDatabase,
        claim: QueuedClaim.Claimed,
        block: () -> T,
    ): T? = withDatabaseLock(database) {
        if (dbManager.currentDb.value !== database || claim.source == null || database.source != claim.source) {
            return@withDatabaseLock null
        }
        if (database.queuedOwner != claim.owner || claim.packet.id == 0) return@withDatabaseLock null
        if (!ownership.isCurrentAttempt(claim.id, claim.owner, claim.packet.id, claim.attemptToken)) {
            return@withDatabaseLock null
        }
        block()
    }

    /** Enumerates QUEUED rows of [database], settling recoveries first and recording the rows it read. */
    suspend fun queuedPackets(database: MeshtasticDatabase): List<PersistedQueuedPacket> = withDatabaseLock(database) {
        ownership.applyPendingRecoveries(database, database.queuedOwner)
        val rows = database.packetDao().getAllPersistedPackets().filter { it.data.status == MessageStatus.QUEUED }
        ownership.recordQueuedSendOwner(
            database,
            rows.associate { PersistedPacketId(it.myNodeNum, it.uuid) to it.data.id },
            QueuedOwnerRegistration.PreserveMatching,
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
        val attempt = ownership.captureAttempt(id, owner, packetId)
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
                retirement?.let { siblings ->
                    retireBindingsIfCurrent(database, id, packetId, owner, siblings, attempt.attemptToken)
                }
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
        ownership.settledClaim(database, owner, row, ownership.rowOwner(id)) { claimedId, registration ->
            when (
                val result = database.fencedWrite { dao ->
                    if (!ownership.isClaimRegistrationCurrent(claimedId, owner, registration)) {
                        null
                    } else {
                        dao.claimQueuedPacket(claimedId.myNodeNum, claimedId.uuid)
                    }
                }
            ) {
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
        ownership.settledClaim(database, owner, row, ownership.meshOwner(packetId)) { claimedId, registration ->
            when (
                val result = database.fencedWrite { dao ->
                    if (!ownership.isClaimRegistrationCurrent(claimedId, owner, registration)) {
                        null
                    } else {
                        val uniqueRowId =
                            dao.findPacketsWithId(packetId).singleOrNull()?.let {
                                PersistedPacketId(it.myNodeNum, it.uuid)
                            }
                        if (uniqueRowId == claimedId) {
                            dao.claimQueuedPacketByPacketIdIfUnique(packetId)
                        } else {
                            null
                        }
                    }
                }
            ) {
                FencedResult.Superseded -> null
                is FencedResult.Applied -> result.value
            }
        }
    }

    private sealed interface PendingClaimWrite {
        data class Claimed(val claimed: ClaimedQueuedPacket) : PendingClaimWrite

        data object Handled : PendingClaimWrite

        data object Missing : PendingClaimWrite

        data object Stale : PendingClaimWrite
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
    ): QueuedClaim {
        val registration = ownership.captureClaimRegistration(id, owner)
        // Re-check the pending recovery's active attempt before the DAO claim so a replacement resend or cleanup that
        // cleared it never commits a stale queued-to-enroute transition.
        if (registration.token != key.attemptToken || registration.packetId != key.attemptPacketId) {
            ownership.clearAttemptClaimState(id, owner, key.attemptPacketId, key.attemptToken)
            return QueuedClaim.Deferred
        }
        return when (
            val result = database.fencedWrite { dao ->
                if (!ownership.isClaimRegistrationCurrent(id, owner, registration)) {
                    return@fencedWrite PendingClaimWrite.Stale
                }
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
            is FencedResult.Applied -> resolvePendingRequeueWrite(database, owner, id, key, registration, result.value)
        }
    }

    /** Maps a committed pending-requeue transaction result to its claim outcome and clears handled attempts. */
    private fun resolvePendingRequeueWrite(
        database: MeshtasticDatabase,
        owner: DatabaseOwner,
        id: PersistedPacketId,
        key: QueuedRecoveryKey,
        registration: QueuedClaimRegistration,
        write: PendingClaimWrite,
    ): QueuedClaim = when (write) {
        is PendingClaimWrite.Claimed -> {
            val packet = write.claimed.packet
            val siblings =
                write.claimed.queuedSiblings.map { sibling -> PersistedPacketId(sibling.myNodeNum, sibling.uuid) }
            val attemptToken = ownership.acceptClaim(id, owner, packet.data.id, siblings, registration)
            if (attemptToken == null) {
                QueuedClaim.Unavailable
            } else {
                QueuedClaim.Claimed(
                    persisted = PersistedPacket(id, packet.data, database.source, attemptToken = attemptToken),
                    owner = owner,
                )
            }
        }

        PendingClaimWrite.Handled -> {
            ownership.clearAttemptClaimState(id, owner, key.attemptPacketId, key.attemptToken)
            QueuedClaim.AlreadyHandled
        }

        PendingClaimWrite.Missing -> {
            ownership.clearAttemptClaimState(id, owner, key.attemptPacketId, key.attemptToken)
            QueuedClaim.Unavailable
        }

        PendingClaimWrite.Stale -> {
            ownership.clearAttemptClaimState(id, owner, key.attemptPacketId, key.attemptToken)
            QueuedClaim.Deferred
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
                } else if (row.data.status == MessageStatus.QUEUED && row.packetId == key.attemptPacketId) {
                    dao.update(row.copy(data = row.data.copy(status = MessageStatus.ERROR)))
                }
                // Both admitted transitions leave the row terminal, so the just-failed row is never reread.
                row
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
        return runSettlement(
            claim = claim,
            operation = "rollback",
            onFailure = { deferRollback(claim) },
        ) { database ->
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
                        // A late restore never displaces a newer attempt or binding registered while it was in flight.
                        ownership.recordQueuedSendOwner(
                            database,
                            mapOf(id to attemptPacketId),
                            QueuedOwnerRegistration.PreserveExisting,
                        )
                        QueuedSettlementOutcome.Applied
                    } else {
                        retirement?.let { siblings ->
                            retireBindingsIfCurrent(
                                database,
                                id,
                                attemptPacketId,
                                owner,
                                siblings,
                                claim.attemptToken,
                            )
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
        return runSettlement(
            claim = claim,
            operation = "failure",
            onFailure = { deferFailure(claim) },
        ) { database ->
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
                        retireBindingsIfCurrent(
                            database,
                            id,
                            attemptPacketId,
                            owner,
                            siblings,
                            claim.attemptToken,
                        )
                    }
                    ownership.settleClaim(id, owner, attemptPacketId, claim.attemptToken)
                    if (failed) QueuedSettlementOutcome.Applied else QueuedSettlementOutcome.Rejected
                }
            }
        }
    }

    /** Whether [attempt] still owns [row] and may write a status to it without superseding a newer attempt. */
    private fun admitStatusWrite(row: RoomPacket, attempt: QueuedAttemptIdentity): Boolean =
        !ownership.isAttemptSuperseded(attempt) && (attempt.attemptToken == 0L || row.data.id == attempt.packetId)

    /**
     * Retires only a written attempt's ownership, never a nonterminal claim: a QUEUED write keeps the queued binding,
     * terminal statuses retire the written attempt, and nonterminal statuses keep a live active claim while still
     * retiring a queued binding that left the queue.
     */
    private fun shouldRetireAttempt(attempt: QueuedAttemptIdentity, status: MessageStatus?): Boolean {
        val activeClaim = ownership.isCurrentAttempt(attempt.id, attempt.owner, attempt.packetId, attempt.attemptToken)
        return when (status) {
            MessageStatus.QUEUED -> false

            MessageStatus.DELIVERED,
            MessageStatus.ERROR,
            MessageStatus.RECEIVED,
            MessageStatus.SFPP_CONFIRMED,
            -> true

            MessageStatus.ENROUTE,
            MessageStatus.UNKNOWN,
            MessageStatus.SFPP_ROUTING,
            null,
            -> !activeClaim
        }
    }

    /**
     * Re-reads and writes a status under the database pool lock inside one immediate transaction, then retires only the
     * attempts the write actually landed for after the pool lock releases.
     */
    private suspend fun runFencedStatusWrite(
        database: MeshtasticDatabase,
        block: suspend (PacketDao) -> List<QueuedAttemptIdentity>,
    ) {
        val retirements: List<QueuedAttemptIdentity> =
            withDatabaseLock(database) {
                when (val result = database.fencedWrite(block)) {
                    FencedResult.Superseded -> emptyList()
                    is FencedResult.Applied -> result.value
                }
            }
        retirements.forEach { ownership.retireAttemptOwnership(database, it) }
    }

    /**
     * Applies a terminal status to the row matching [data]'s mesh identity key. Each row's attempt is captured before
     * the call suspends; the fresh read and guarded write share one immediate transaction, and cleanup retires only the
     * written row's exact attempt after the pool lock releases so a replacement resend is never cleared.
     */
    suspend fun updateMessageStatusByKey(database: MeshtasticDatabase, data: DataPacket, status: MessageStatus) {
        val owner = database.queuedOwner
        ownership.withStatusAttempts(owner, data.id) { lookup ->
            val dao = database.packetDao()
            val matches =
                dao.findPacketsWithId(data.id).filter {
                    it.data.id == data.id && it.data.from == data.from && it.data.to == data.to
                }
            if (matches.isEmpty()) return@withStatusAttempts
            runFencedStatusWrite(database) { writeDao ->
                val fresh =
                    writeDao.findPacketsWithId(data.id).filter {
                        it.data.id == data.id && it.data.from == data.from && it.data.to == data.to
                    }
                val freshAttempts = fresh.map { row ->
                    val id = PersistedPacketId(row.myNodeNum, row.uuid)
                    lookup.attempt(id, owner, row.data.id)
                }
                val target =
                    fresh.indices.firstOrNull { index -> admitStatusWrite(fresh[index], freshAttempts[index]) }
                        ?: return@runFencedStatusWrite emptyList()
                writeDao.update(fresh[target].copy(data = data.copy(status = status)))
                val attempt = freshAttempts[target]
                if (shouldRetireAttempt(attempt, status)) listOf(attempt) else emptyList()
            }
        }
    }

    /**
     * Applies [data] and an optional [routingError] to every ownership-scoped row matching its mesh identity key. Each
     * row's attempt is captured before the call suspends; the fresh read and guarded writes share one immediate
     * transaction, and only the exact attempts actually written are retired after the pool lock releases.
     */
    suspend fun updatePacketByKey(database: MeshtasticDatabase, data: DataPacket, routingError: Int) {
        val owner = database.queuedOwner
        ownership.withStatusAttempts(owner, data.id) { lookup ->
            val dao = database.packetDao()
            val matches =
                dao.findPacketsWithId(data.id).filter {
                    it.data.id == data.id && it.data.from == data.from && it.data.to == data.to
                }
            if (matches.isEmpty()) return@withStatusAttempts
            runFencedStatusWrite(database) { writeDao ->
                val fresh =
                    writeDao.findPacketsWithId(data.id).filter {
                        it.data.id == data.id && it.data.from == data.from && it.data.to == data.to
                    }
                val rowsToWrite = mutableListOf<RoomPacket>()
                val writtenAttempts = mutableListOf<QueuedAttemptIdentity>()
                for (row in fresh) {
                    val id = PersistedPacketId(row.myNodeNum, row.uuid)
                    val attempt = lookup.attempt(id, owner, row.data.id)
                    if (!admitStatusWrite(row, attempt)) continue
                    rowsToWrite +=
                        if (routingError >= 0) {
                            row.copy(data = data, routingError = routingError)
                        } else {
                            row.copy(data = data)
                        }
                    writtenAttempts += attempt
                }
                if (rowsToWrite.isNotEmpty()) writeDao.updatePackets(rowsToWrite)
                writtenAttempts.filter { shouldRetireAttempt(it, data.status) }
            }
        }
    }

    /**
     * Applies a status to one persisted packet row. The owning attempt is captured before reading the row, so a resend
     * that replaces the row while this call is suspended is detected at the guarded write, which shares one immediate
     * transaction with its fresh read, and only a written row retires its exact attempt after the pool lock releases.
     */
    suspend fun updateMessageStatusByPersistedId(
        database: MeshtasticDatabase,
        id: PersistedPacketId,
        status: MessageStatus,
    ) {
        val owner = database.queuedOwner
        ownership.withStatusAttempts(owner, row = id) { lookup ->
            val dao = database.packetDao()
            val current = dao.getPacketByPersistedId(id.myNodeNum, id.uuid) ?: return@withStatusAttempts
            val attempt = lookup.attempt(id, owner, current.data.id)
            runFencedStatusWrite(database) { writeDao ->
                val fresh =
                    writeDao.getPacketByPersistedId(id.myNodeNum, id.uuid) ?: return@runFencedStatusWrite emptyList()
                if (!admitStatusWrite(fresh, attempt)) return@runFencedStatusWrite emptyList()
                writeDao.update(fresh.copy(data = fresh.data.copy(status = status)))
                if (shouldRetireAttempt(attempt, status)) listOf(attempt) else emptyList()
            }
        }
    }

    /** Admits an outgoing ACK/status write and retires the row's exact captured attempt ownership when it lands. */
    suspend fun updateOutgoingMessageStatus(
        database: MeshtasticDatabase,
        packet: MeshPacket,
        status: MessageStatus,
    ): RoomPacket? = withDatabaseLock(database) {
        when (
            val result = database.fencedWrite { dao ->
                val candidate = dao.resolveOutgoingMessageStatusMatch(packet, status)
                if (candidate == null) {
                    OutgoingStatusApplication(null, null, null)
                } else {
                    val id = PersistedPacketId(candidate.myNodeNum, candidate.uuid)
                    val attempt = ownership.captureAttempt(id, database.queuedOwner, candidate.data.id)
                    if (candidate.data.status != status) {
                        dao.update(candidate.copy(data = candidate.data.copy(status = status)))
                    }
                    val retirement = ownership.retirementSiblingsIfRetire(dao, id, candidate.data.id)
                    OutgoingStatusApplication(candidate, attempt, retirement)
                }
            }
        ) {
            FencedResult.Superseded -> null

            is FencedResult.Applied -> {
                val application = result.value
                val stored = application.stored
                val attempt = application.attempt
                val retirement = application.retirement
                if (stored != null && attempt != null) {
                    val id = PersistedPacketId(stored.myNodeNum, stored.uuid)
                    if (retirement != null) {
                        retireBindingsIfCurrent(
                            database,
                            id,
                            stored.data.id,
                            attempt.owner,
                            retirement,
                            attempt.attemptToken,
                        )
                    }
                    if (status != MessageStatus.ENROUTE) {
                        ownership.clearAttemptClaimState(id, attempt.owner, attempt.packetId, attempt.attemptToken)
                    }
                }
                stored
            }
        }
    }

    /**
     * Admits an outgoing queue-status write against the exact active queued attempt when [expectedAttempt] is given,
     * otherwise against the row's current captured attempt, and retires only the written row's exact attempt after the
     * transaction lands. A stale expected attempt writes nothing and clears nothing, even when its row and packet ID
     * were reused by a replacement claim.
     */
    suspend fun applyOutgoingQueueStatus(
        database: MeshtasticDatabase,
        packet: MeshPacket,
        status: MessageStatus,
        routingError: Int?,
        expectedAttempt: QueuedSendAttempt? = null,
    ): QueuedStatusOutcome = withDatabaseLock(database) {
        val owner = database.queuedOwner
        when (
            val result = database.fencedWrite { dao ->
                resolveOutgoingQueueStatus(dao, owner, packet, status, routingError, expectedAttempt)
            }
        ) {
            FencedResult.Superseded -> QueuedStatusOutcome.Unresolved
            is FencedResult.Applied -> settleOutgoingQueueStatus(database, result.value, status)
        }
    }

    @Suppress("ReturnCount") // Missing or mismatched row, stale attempt, and applied write are distinct outcomes.
    private suspend fun resolveOutgoingQueueStatus(
        dao: PacketDao,
        owner: DatabaseOwner,
        packet: MeshPacket,
        status: MessageStatus,
        routingError: Int?,
        expectedAttempt: QueuedSendAttempt?,
    ): OutgoingStatusApplication {
        if (
            expectedAttempt != null &&
            !ownership.isCurrentAttempt(
                expectedAttempt.id,
                owner,
                expectedAttempt.packetId,
                expectedAttempt.attemptToken,
            )
        ) {
            return OutgoingStatusApplication(null, null, null, stale = true)
        }
        val candidate = dao.resolveOutgoingPacket(packet) ?: return OutgoingStatusApplication(null, null, null)
        val matchesExpected = expectedAttempt?.let { matchesAttempt(candidate, it) } ?: true
        if (!matchesExpected) return OutgoingStatusApplication(null, null, null)
        val id = PersistedPacketId(candidate.myNodeNum, candidate.uuid)
        val attempt =
            expectedAttempt?.let {
                QueuedAttemptIdentity(it.id, owner, it.packetId, it.attemptToken)
            } ?: ownership.captureAttempt(id, owner, candidate.data.id)
        if (shouldApplyOutgoingQueueStatus(candidate.data.status, status)) {
            dao.update(
                candidate.copy(
                    data = candidate.data.copy(status = status),
                    routingError = routingError ?: candidate.routingError,
                ),
            )
        }
        val retirement = ownership.retirementSiblingsIfRetire(dao, id, candidate.data.id)
        return OutgoingStatusApplication(candidate, attempt, retirement)
    }

    private fun matchesAttempt(candidate: RoomPacket, expectedAttempt: QueuedSendAttempt): Boolean =
        candidate.myNodeNum == expectedAttempt.id.myNodeNum &&
            candidate.uuid == expectedAttempt.id.uuid &&
            candidate.packetId == expectedAttempt.packetId &&
            candidate.data.id == expectedAttempt.packetId

    @Suppress("ReturnCount") // Stale, unresolved, and resolved write outcomes map directly to the public result.
    private fun settleOutgoingQueueStatus(
        database: MeshtasticDatabase,
        application: OutgoingStatusApplication,
        status: MessageStatus,
    ): QueuedStatusOutcome {
        if (application.stale) return QueuedStatusOutcome.Stale
        val stored = application.stored ?: return QueuedStatusOutcome.Unresolved
        val attempt = application.attempt
        if (attempt != null) {
            val id = PersistedPacketId(stored.myNodeNum, stored.uuid)
            application.retirement?.let { retirement ->
                retireBindingsIfCurrent(
                    database,
                    id,
                    stored.data.id,
                    attempt.owner,
                    retirement,
                    attempt.attemptToken,
                )
            }
            if (status != MessageStatus.ENROUTE) {
                ownership.clearAttemptClaimState(id, attempt.owner, attempt.packetId, attempt.attemptToken)
            }
        }
        return QueuedStatusOutcome.Resolved(stored)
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
                result.value?.let { requeued ->
                    val priorAttempt = ownership.captureAttempt(requeued.id, owner, requeued.original.data.id)
                    registerResent(database, requeued, packetId, owner, priorAttempt.attemptToken)
                }
        }
    }

    private fun registerResent(
        database: MeshtasticDatabase,
        requeued: RequeuedResend,
        packetId: Int,
        owner: DatabaseOwner,
        priorAttemptToken: Long,
    ): PersistedQueuedPacket {
        val original = requeued.original
        val id = requeued.id
        ownership.recordQueuedSendOwner(database, mapOf(id to packetId))
        if (original.data.id != packetId && original.data.id != 0) {
            requeued.retirement?.let { siblings ->
                retireBindingsIfCurrent(database, id, original.data.id, owner, siblings, priorAttemptToken)
            }
        }
        return PersistedQueuedPacket(id, owner.opaqueToken())
    }
}
