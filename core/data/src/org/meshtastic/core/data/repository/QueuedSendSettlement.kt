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
import okio.ByteString
import org.meshtastic.core.database.DatabaseProvider
import org.meshtastic.core.database.MeshtasticDatabase
import org.meshtastic.core.database.dao.PacketDao
import org.meshtastic.core.model.ContactKey
import org.meshtastic.core.model.DatabaseSource
import org.meshtastic.core.model.MessageStatus
import org.meshtastic.core.repository.DatabaseOwner
import org.meshtastic.core.repository.PersistedPacket
import org.meshtastic.core.repository.PersistedPacketId
import org.meshtastic.core.repository.PersistedQueuedPacket
import org.meshtastic.core.repository.QueuedClaim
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

    private fun deferRollback(claim: QueuedClaim.Claimed) {
        ownership.recordPendingRecovery(
            QueuedRecoveryKey(claim.id, claim.owner, claim.packet.id),
            QueuedRecoveryOutcome.Requeue,
        )
    }

    private fun deferFailure(claim: QueuedClaim.Claimed) {
        ownership.recordPendingRecovery(
            QueuedRecoveryKey(claim.id, claim.owner, claim.packet.id),
            QueuedRecoveryOutcome.Fail,
        )
    }

    /**
     * Runs one settled write against the admitted database pool. Admission, callback, and started-call timeout failures
     * retain the typed recovery obligation and return [fallback]; cancellation records the obligation and still
     * propagates.
     */
    @Suppress("TooGenericExceptionCaught", "SwallowedException")
    private suspend fun <T> runSettlement(
        onFailure: () -> Unit,
        fallback: () -> T,
        block: suspend (MeshtasticDatabase) -> T,
    ): T = try {
        dbManager.withDb { database ->
            withDatabaseLock(database) { runLockedSettlement(database, onFailure, fallback, block) }
        }
            ?: run {
                onFailure()
                fallback()
            }
    } catch (cancellation: CancellationException) {
        onFailure()
        throw cancellation
    } catch (failure: Exception) {
        onFailure()
        failure.cancellationCauseOrNull()?.let { throw it }
        fallback()
    }

    private fun Throwable.cancellationCauseOrNull(): CancellationException? =
        generateSequence(this) { it.cause }.filterIsInstance<CancellationException>().firstOrNull()

    @Suppress("TooGenericExceptionCaught", "SwallowedException")
    private suspend fun <T> runLockedSettlement(
        database: MeshtasticDatabase,
        onFailure: () -> Unit,
        fallback: () -> T,
        block: suspend (MeshtasticDatabase) -> T,
    ): T = try {
        block(database)
    } catch (cancellation: CancellationException) {
        onFailure()
        throw cancellation
    } catch (_: Exception) {
        onFailure()
        fallback()
    }

    /** A requeued resend row together with the sibling rows needed to retire its previous attempt binding. */
    private data class RequeuedResend(
        val original: RoomPacket,
        val id: PersistedPacketId,
        val retirement: List<PersistedPacketId>?,
    )

    /** A resend's registered origin and the prior row snapshot a failed enqueue must restore. */
    private data class ResentQueuedPacket(
        val origin: PersistedQueuedPacket,
        val owner: DatabaseOwner,
        val priorPacketId: Int,
        val priorDataId: Int,
        val priorStatus: MessageStatus?,
        val priorRoutingError: Int,
        val priorSfppHash: ByteString?,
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
        database
            .packetDao()
            .getAllPersistedPackets()
            .filter { it.data.status == MessageStatus.ENROUTE }
            .map { PersistedPacket(id = PersistedPacketId(it.myNodeNum, it.uuid), packet = it.data) }
    }

    /** Times a claimed send out unless a pending recovery obligation already owns the row's settlement. */
    suspend fun timeOutEnroutePacket(
        database: MeshtasticDatabase,
        id: PersistedPacketId,
        packetId: Int,
        routingError: Int,
    ): Boolean = withDatabaseLock(database) {
        val owner = database.queuedOwner
        ownership.applyPendingRecoveries(database, owner)
        if (ownership.snapshot().hasPendingRecovery(id, owner)) {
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
        val superseded =
            (expectedOwner != null && owner.opaqueToken() != expectedOwner) ||
                run {
                    ownership.applyPendingRecoveries(database, owner)
                    dbManager.currentDb.value !== database
                }
        if (superseded) return@withDatabaseLock QueuedClaim.Unavailable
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
        val superseded =
            (expectedOwner != null && owner.opaqueToken() != expectedOwner) ||
                run {
                    ownership.applyPendingRecoveries(database, owner)
                    dbManager.currentDb.value !== database
                }
        if (superseded) return@withDatabaseLock QueuedClaim.Unavailable
        val row =
            database.packetDao().findPacketsWithId(packetId).singleOrNull()?.takeUnless {
                ContactKey(it.contact_key).isRetired
            }
        ownership.settledClaim(database, owner, row, ownership.snapshot().meshOwner(packetId)) {
            when (val result = database.fencedWrite { dao -> dao.claimQueuedPacketByPacketIdIfUnique(packetId) }) {
                FencedResult.Superseded -> null
                is FencedResult.Applied -> result.value
            }
        }
    }

    suspend fun rollbackEnroutePacket(claim: QueuedClaim.Claimed, refusedBeforeSend: Boolean): Boolean {
        if (!refusedBeforeSend) return false
        return runSettlement(
            onFailure = { deferRollback(claim) },
            fallback = { false },
        ) { database ->
            settleRollback(database, claim)
        }
    }

    private suspend fun settleRollback(database: MeshtasticDatabase, claim: QueuedClaim.Claimed): Boolean {
        val id = claim.id
        val owner = database.queuedOwner
        val attemptPacketId = claim.packet.id
        ownership.applyPendingRecoveries(database, owner)
        val direct = (claim.source != null && database.source == claim.source) || owner == claim.owner
        if (!direct) {
            // A definite pre-send refusal from a database that is not current: keep its row identity, attempt,
            // and stable storage owner, never writing to the current database. The obligation is applied when
            // that storage is next current or reopened.
            deferRollback(claim)
            return false
        }
        return when (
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
            FencedResult.Superseded -> {
                deferRollback(claim)
                false
            }

            is FencedResult.Applied -> {
                val (restored, retirement) = result.value
                if (restored) {
                    ownership.recordQueuedSendOwner(database, mapOf(id to attemptPacketId))
                } else {
                    retirement?.let { siblings ->
                        retireBindingsIfCurrent(database, id, attemptPacketId, owner, siblings)
                    }
                }
                restored
            }
        }
    }

    suspend fun markQueuedPacketFailed(claim: QueuedClaim.Claimed): Boolean = runSettlement(
        onFailure = { deferFailure(claim) },
        fallback = { false },
    ) { database ->
        settleFailure(database, claim)
    }

    private suspend fun settleFailure(database: MeshtasticDatabase, claim: QueuedClaim.Claimed): Boolean {
        val id = claim.id
        val owner = database.queuedOwner
        val attemptPacketId = claim.packet.id
        ownership.applyPendingRecoveries(database, owner)
        val direct = (claim.source != null && database.source == claim.source) || owner == claim.owner
        if (!direct) {
            deferFailure(claim)
            return false
        }
        return when (
            val result = database.fencedWrite { dao ->
                val failed = dao.failEnroutePacket(id.myNodeNum, id.uuid, attemptPacketId)
                val retirement = ownership.retirementSiblingsIfRetire(dao, id, attemptPacketId)
                failed to retirement
            }
        ) {
            FencedResult.Superseded -> {
                deferFailure(claim)
                false
            }

            is FencedResult.Applied -> {
                val (failed, retirement) = result.value
                retirement?.let { siblings ->
                    retireBindingsIfCurrent(database, id, attemptPacketId, owner, siblings)
                }
                failed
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
                if (stored != null && retirement != null) {
                    retireBindingsIfCurrent(
                        database,
                        PersistedPacketId(stored.myNodeNum, stored.uuid),
                        stored.data.id,
                        database.queuedOwner,
                        retirement,
                    )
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
                if (stored != null && retirement != null) {
                    retireBindingsIfCurrent(
                        database,
                        PersistedPacketId(stored.myNodeNum, stored.uuid),
                        stored.data.id,
                        database.queuedOwner,
                        retirement,
                    )
                }
                stored
            }
        }
    }

    /**
     * Requeues [uuid] in its owning storage and registers the resend before [enqueue] hands it to the queue; a failed
     * enqueue restores the exact prior row through [QueuedRecoveryOutcome.RestorePrior].
     */
    suspend fun resendMessage(
        uuid: Long,
        packetId: Int,
        source: DatabaseSource?,
        enqueue: suspend (PersistedQueuedPacket) -> Unit,
    ): PersistedPacketId? {
        val resent =
            dbManager.withDb { database ->
                // The token is checked at the admitted write: a switch that completed before this resolved the
                // uuid against whatever is current now, and requeueing it would resend a replacement row that
                // reused the uuid.
                if (database.source != source) return@withDb null
                withDatabaseLock(database) {
                    requeueForResend(database, uuid, packetId, database.queuedOwner)
                }
            } ?: return null
        val origin = resent.origin
        var enqueued = false
        try {
            enqueue(origin)
            enqueued = true
            ownership.retireReplacedQueuedAttempt(origin.id, packetId, resent.owner)
        } finally {
            if (!enqueued) {
                restoreFailedResend(resent, packetId)
            }
        }
        return origin.id
    }

    private suspend fun requeueForResend(
        database: MeshtasticDatabase,
        uuid: Long,
        packetId: Int,
        owner: DatabaseOwner,
    ): ResentQueuedPacket? {
        ownership.applyPendingRecoveries(database, owner)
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
                result.value?.let { requeued -> buildResent(database, requeued, packetId, owner) }
        }
    }

    private fun buildResent(
        database: MeshtasticDatabase,
        requeued: RequeuedResend,
        packetId: Int,
        owner: DatabaseOwner,
    ): ResentQueuedPacket {
        val original = requeued.original
        val id = requeued.id
        ownership.recordQueuedSendOwner(database, mapOf(id to packetId))
        if (original.data.id != packetId && original.data.id != 0) {
            requeued.retirement?.let { siblings ->
                retireBindingsIfCurrent(database, id, original.data.id, owner, siblings)
            }
        }
        return ResentQueuedPacket(
            origin = PersistedQueuedPacket(id, owner.opaqueToken()),
            owner = owner,
            priorPacketId = original.packetId,
            priorDataId = original.data.id,
            priorStatus = original.data.status,
            priorRoutingError = original.routingError,
            priorSfppHash = original.sfpp_hash,
        )
    }

    private suspend fun restoreFailedResend(resent: ResentQueuedPacket, attemptedPacketId: Int) {
        val outcome =
            QueuedRecoveryOutcome.RestorePrior(
                priorPacketId = resent.priorPacketId,
                priorDataId = resent.priorDataId,
                priorStatus = resent.priorStatus,
                priorRoutingError = resent.priorRoutingError,
                priorSfppHash = resent.priorSfppHash,
            )
        val key = QueuedRecoveryKey(resent.origin.id, resent.owner, attemptedPacketId)
        fun defer() {
            ownership.recordPendingRecovery(key, outcome)
        }
        runSettlement(
            onFailure = ::defer,
            fallback = { false },
        ) { database ->
            settleRestore(database, resent, attemptedPacketId, ::defer)
        }
    }

    private suspend fun settleRestore(
        database: MeshtasticDatabase,
        resent: ResentQueuedPacket,
        attemptedPacketId: Int,
        defer: () -> Unit,
    ): Boolean {
        if (database.queuedOwner != resent.owner) {
            defer()
            return false
        }
        ownership.applyPendingRecoveries(database, database.queuedOwner)
        return when (
            val result = database.fencedWrite { dao ->
                val didRestore =
                    dao.restoreFailedResend(
                        myNodeNum = resent.origin.id.myNodeNum,
                        uuid = resent.origin.id.uuid,
                        attemptedPacketId = attemptedPacketId,
                        priorPacketId = resent.priorPacketId,
                        priorDataId = resent.priorDataId,
                        priorStatus = resent.priorStatus,
                        priorRoutingError = resent.priorRoutingError,
                        priorSfppHash = resent.priorSfppHash,
                    )
                val retirement = ownership.retirementSiblingsIfRetire(dao, resent.origin.id, attemptedPacketId)
                didRestore to retirement
            }
        ) {
            FencedResult.Superseded -> {
                defer()
                false
            }

            is FencedResult.Applied -> {
                val (didRestore, retirement) = result.value
                retirement?.let { siblings ->
                    retireBindingsIfCurrent(
                        database,
                        resent.origin.id,
                        attemptedPacketId,
                        resent.owner,
                        siblings,
                    )
                }
                if (didRestore && resent.priorStatus == MessageStatus.QUEUED) {
                    ownership.recordQueuedSendOwner(
                        database,
                        mapOf(resent.origin.id to resent.priorPacketId),
                    )
                }
                didRestore
            }
        }
    }
}
