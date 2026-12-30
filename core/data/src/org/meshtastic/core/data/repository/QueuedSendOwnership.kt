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
import kotlinx.coroutines.flow.MutableStateFlow
import okio.ByteString
import org.meshtastic.core.database.DatabaseProvider
import org.meshtastic.core.database.MeshtasticDatabase
import org.meshtastic.core.database.dao.ClaimedQueuedPacket
import org.meshtastic.core.database.dao.PacketDao
import org.meshtastic.core.model.ContactKey
import org.meshtastic.core.model.MessageStatus
import org.meshtastic.core.repository.DatabaseOwner
import org.meshtastic.core.repository.PersistedPacket
import org.meshtastic.core.repository.PersistedPacketId
import org.meshtastic.core.repository.QueuedClaim
import org.meshtastic.core.database.entity.Packet as RoomPacket

/** The stable backing storage identity of a loaded database incarnation, shared by the pools opened over it. */
internal val MeshtasticDatabase.queuedOwner: DatabaseOwner
    get() = DatabaseOwner(storageIdentity)

/** What a recorded obligation must settle a queued row back to once its owning storage is reachable again. */
internal sealed interface QueuedRecoveryOutcome {
    data object Requeue : QueuedRecoveryOutcome

    data object Fail : QueuedRecoveryOutcome

    data class RestorePrior(
        val priorPacketId: Int,
        val priorDataId: Int,
        val priorStatus: MessageStatus?,
        val priorRoutingError: Int,
        val priorSfppHash: ByteString?,
    ) : QueuedRecoveryOutcome
}

/** Identifies a pending obligation by its row, owning storage, and the attempted packet ID. */
internal data class QueuedRecoveryKey(val id: PersistedPacketId, val owner: DatabaseOwner, val attemptPacketId: Int)

/**
 * Queued-send ownership registry for one repository. The stable backing storage each queued-send dispatch belongs to: a
 * claim runs only in the storage its row was queued in, so a uuid-colliding QUEUED row in another database can never be
 * claimed, stamped, or rolled back for someone else's work. Fresh saves and in-place resends record their row's storage
 * owner before handing work to the queue, and enumeration records the rows it read only while that database is still
 * current. In-memory by design: after a process restart the reconnect requeue-all re-records owners for every QUEUED
 * row of the reconnecting database and re-dispatches their work. Pending recoveries retain only a stable storage owner,
 * row identity, attempt packet ID, and typed outcome metadata, so a definite refusal or failed enqueue from a
 * switched-away database settles when that storage is next current or reopened without retaining handles or writing to
 * another database. Database work is serialized per pool by the settlement layer; shared map transitions are guarded by
 * a short state lock and never held across database I/O.
 */
@Suppress("TooManyFunctions") // Ownership registry operations mirror queued-send storage and recovery concerns.
internal class QueuedSendOwnership(private val dbManager: DatabaseProvider) {
    private data class PendingQueuedRecovery(val sequence: Long, val outcome: QueuedRecoveryOutcome)

    /** Row-id binding carries the attempt packet ID that registered it so cleanup never removes a replacement. */
    private data class QueuedRowOwner(val owner: DatabaseOwner, val packetId: Int)

    /** Legacy packet-ID binding carries the row identity that registered it for the same compare-and-remove reason. */
    private data class QueuedMeshOwner(val owner: DatabaseOwner, val rowId: PersistedPacketId)

    private data class QueuedSendState(
        val packetOwners: Map<PersistedPacketId, QueuedRowOwner> = emptyMap(),
        val meshPacketOwners: Map<Int, QueuedMeshOwner> = emptyMap(),
        val pendingRecoveries: Map<QueuedRecoveryKey, PendingQueuedRecovery> = emptyMap(),
        val nextRecoverySequence: Long = 0L,
    )

    private val queuedSendState = MutableStateFlow(QueuedSendState())

    /** Guards the shared ownership maps; never held across database I/O. */
    private val stateLock = SynchronizedObject()

    /** Records the rows' owning storage bindings; a superseded database's registration never moves ownership. */
    fun recordQueuedSendOwner(database: MeshtasticDatabase, bindings: Map<PersistedPacketId, Int>) {
        val owner = database.queuedOwner
        synchronized(stateLock) {
            if (dbManager.currentDb.value === database) {
                val state = queuedSendState.value
                queuedSendState.value =
                    state.copy(
                        packetOwners =
                        state.packetOwners +
                            bindings.mapValues { (id, packetId) -> QueuedRowOwner(owner, packetId) },
                        meshPacketOwners =
                        state.meshPacketOwners +
                            bindings.mapNotNull { (id, packetId) ->
                                packetId
                                    .takeIf { it != 0 }
                                    ?.let { packetId ->
                                        packetId to QueuedMeshOwner(owner, id)
                                    }
                            },
                    )
            }
        }
    }

    /**
     * Admits a claimed QUEUED row against its recorded owner: unregistered rows stay pending registration, foreign or
     * retired rows are unavailable, and a claimed row retires its attempt's ownership in the claim's storage using the
     * sibling rows returned inside the claim transaction.
     */
    suspend fun settledClaim(
        database: MeshtasticDatabase,
        owner: DatabaseOwner,
        row: RoomPacket?,
        recorded: DatabaseOwner?,
        claim: suspend () -> ClaimedQueuedPacket?,
    ): QueuedClaim = when {
        row == null || (recorded != null && recorded != owner) -> QueuedClaim.Unavailable

        row.data.status != MessageStatus.QUEUED -> QueuedClaim.AlreadyHandled

        recorded == null -> QueuedClaim.PendingRegistration

        else ->
            when (val claimed = claim()) {
                null -> QueuedClaim.Unavailable

                else -> {
                    val packet = claimed.packet
                    if (packet.data.status == MessageStatus.QUEUED) {
                        val id = PersistedPacketId(packet.myNodeNum, packet.uuid)
                        val queuedSiblings =
                            claimed.queuedSiblings.map { sibling ->
                                PersistedPacketId(sibling.myNodeNum, sibling.uuid)
                            }
                        retireAttemptOwnershipBindings(id, packet.data.id, owner, queuedSiblings)
                        QueuedClaim.Claimed(
                            persisted = PersistedPacket(id, packet.data, database.source),
                            owner = owner,
                        )
                    } else {
                        QueuedClaim.AlreadyHandled
                    }
                }
            }
    }

    /** A consistent read of the registry's recorded owners and pending obligations. */
    fun snapshot(): QueuedSendOwnershipSnapshot = synchronized(stateLock) {
        queuedSendState.value.let { state ->
            QueuedSendOwnershipSnapshot(
                packetOwners = state.packetOwners.mapValues { (_, binding) -> binding.owner },
                meshPacketOwners = state.meshPacketOwners.mapValues { (_, binding) -> binding.owner },
                pendingRecoveryKeys = state.pendingRecoveries.keys,
            )
        }
    }

    /**
     * Records a pending recovery obligation and retires the attempt's ownership bindings in one state transition, so a
     * concurrent same-storage recovery cannot clear the obligation and register a recovered binding between them.
     */
    fun recordPendingRecovery(key: QueuedRecoveryKey, outcome: QueuedRecoveryOutcome) {
        synchronized(stateLock) {
            val state = queuedSendState.value
            val withObligation =
                if (state.pendingRecoveries[key]?.outcome != outcome) {
                    state.copy(
                        pendingRecoveries =
                        state.pendingRecoveries +
                            (
                                key to
                                    PendingQueuedRecovery(sequence = state.nextRecoverySequence, outcome = outcome)
                                ),
                        nextRecoverySequence = state.nextRecoverySequence + 1,
                    )
                } else {
                    state
                }
            queuedSendState.value = withObligation.retireForPendingRestore(key)
        }
    }

    private fun QueuedSendState.retireForPendingRestore(key: QueuedRecoveryKey): QueuedSendState {
        val rowBinding = packetOwners[key.id]
        val meshBinding = if (key.attemptPacketId != 0) meshPacketOwners[key.attemptPacketId] else null
        return copy(
            packetOwners =
            if (rowBinding?.owner == key.owner && rowBinding.packetId == key.attemptPacketId) {
                packetOwners - key.id
            } else {
                packetOwners
            },
            meshPacketOwners =
            if (meshBinding?.owner == key.owner && meshBinding.rowId == key.id) {
                if (key.attemptPacketId != 0) {
                    meshPacketOwners - key.attemptPacketId
                } else {
                    meshPacketOwners
                }
            } else {
                meshPacketOwners
            },
        )
    }

    /**
     * Removes an attempt's ownership bindings only when they still belong to that owner, row, and attempt identity, so
     * a colliding storage's or a newer attempt's replacement binding is never dropped. A mesh packet-ID binding
     * survives when another queued row in the same storage still carries that ID, and is rebound to that row.
     */
    suspend fun retireAttemptOwnership(
        database: MeshtasticDatabase,
        id: PersistedPacketId,
        attemptPacketId: Int,
        owner: DatabaseOwner,
    ) {
        val siblings = retirementSiblingsIfRetire(database.packetDao(), id, attemptPacketId) ?: return
        if (dbManager.currentDb.value === database) {
            retireAttemptOwnershipBindings(id, attemptPacketId, owner, siblings)
        }
    }

    /**
     * Reads the rows a settlement needs to retire an attempt. A null result means the row still owns its QUEUED attempt
     * and its binding must survive; otherwise it is the sibling queued rows that still carry the attempt's packet ID.
     */
    suspend fun retirementSiblingsIfRetire(
        dao: PacketDao,
        id: PersistedPacketId,
        attemptPacketId: Int,
    ): List<PersistedPacketId>? {
        val row = dao.getPacketByPersistedId(id.myNodeNum, id.uuid)
        val stillQueuedAttempt =
            row?.data?.status == MessageStatus.QUEUED &&
                row.packetId == attemptPacketId &&
                !ContactKey(row.contact_key).isRetired
        if (stillQueuedAttempt) return null
        return if (attemptPacketId == 0) {
            emptyList()
        } else {
            dao.findPacketsWithId(attemptPacketId)
                .filter { candidate ->
                    val candidateId = PersistedPacketId(candidate.myNodeNum, candidate.uuid)
                    candidateId != id &&
                        candidate.data.status == MessageStatus.QUEUED &&
                        !ContactKey(candidate.contact_key).isRetired
                }
                .map { PersistedPacketId(it.myNodeNum, it.uuid) }
        }
    }

    /**
     * Drops this attempt's ownership bindings using sibling rows already read by the same database transaction as its
     * settlement, leaving newer bindings and other queued rows' packet-ID ownership intact.
     */
    fun retireAttemptOwnershipBindings(
        id: PersistedPacketId,
        attemptPacketId: Int,
        owner: DatabaseOwner,
        otherQueuedRows: List<PersistedPacketId>,
    ) {
        synchronized(stateLock) {
            queuedSendState.value = queuedSendState.value.retireBindings(id, attemptPacketId, owner, otherQueuedRows)
        }
    }

    private fun QueuedSendState.retireBindings(
        id: PersistedPacketId,
        attemptPacketId: Int,
        owner: DatabaseOwner,
        otherQueuedRows: List<PersistedPacketId>,
    ): QueuedSendState {
        val rowBinding = packetOwners[id]
        val meshBinding = if (attemptPacketId != 0) meshPacketOwners[attemptPacketId] else null
        val updatedMesh =
            when {
                meshBinding == null || meshBinding.owner != owner || meshBinding.rowId != id -> meshPacketOwners

                otherQueuedRows.isNotEmpty() ->
                    meshPacketOwners + (attemptPacketId to QueuedMeshOwner(owner, otherQueuedRows.first()))

                else -> meshPacketOwners - attemptPacketId
            }
        val updatedRows =
            if (rowBinding?.owner == owner && rowBinding.packetId == attemptPacketId) {
                packetOwners - id
            } else {
                packetOwners
            }
        return copy(packetOwners = updatedRows, meshPacketOwners = updatedMesh)
    }

    /**
     * After a successful enqueue, drops the attempt's mesh packet-ID binding only if a concurrent resend or claim has
     * already replaced its row binding, so an overwritten attempt never lingers as a stale mapping.
     */
    fun retireReplacedQueuedAttempt(id: PersistedPacketId, attemptPacketId: Int, owner: DatabaseOwner) {
        if (attemptPacketId == 0) return
        synchronized(stateLock) {
            val state = queuedSendState.value
            val rowBinding = state.packetOwners[id]
            if (rowBinding?.owner != owner || rowBinding.packetId != attemptPacketId) {
                val meshBinding = state.meshPacketOwners[attemptPacketId]
                queuedSendState.value =
                    state.copy(
                        meshPacketOwners =
                        if (meshBinding?.owner == owner && meshBinding.rowId == id) {
                            state.meshPacketOwners - attemptPacketId
                        } else {
                            state.meshPacketOwners
                        },
                    )
            }
        }
    }

    fun forgetOwnedRows(owner: DatabaseOwner, predicate: (PersistedPacketId) -> Boolean) {
        synchronized(stateLock) {
            val state = queuedSendState.value
            queuedSendState.value =
                state.copy(
                    packetOwners =
                    state.packetOwners.filterNot { (id, binding) -> binding.owner == owner && predicate(id) },
                    meshPacketOwners =
                    state.meshPacketOwners.filterNot { (_, binding) ->
                        binding.owner == owner && predicate(binding.rowId)
                    },
                    pendingRecoveries =
                    state.pendingRecoveries.filterNot { (key, _) -> key.owner == owner && predicate(key.id) },
                )
        }
    }

    private sealed interface RecoveryWrite<out T> {
        data class Applied<T>(val value: T) : RecoveryWrite<T>

        data object Superseded : RecoveryWrite<Nothing>
    }

    private data class RecoveryStep(val queuedPacketId: Int?, val retirement: List<PersistedPacketId>?)

    private suspend fun <T> MeshtasticDatabase.fencedRecovery(block: suspend (PacketDao) -> T): RecoveryWrite<T> {
        val database = this
        return database.useWriterConnection { transactor ->
            transactor.immediateTransaction {
                if (dbManager.currentDb.value !== database) {
                    RecoveryWrite.Superseded
                } else {
                    RecoveryWrite.Applied(block(database.packetDao()))
                }
            }
        }
    }

    private suspend fun applyPendingRecovery(
        database: MeshtasticDatabase,
        key: QueuedRecoveryKey,
        pendingRecovery: PendingQueuedRecovery,
    ): RecoveryWrite<RecoveryStep> = when (val outcome = pendingRecovery.outcome) {
        QueuedRecoveryOutcome.Requeue ->
            database.fencedRecovery { dao ->
                val row = dao.getPacketByPersistedId(key.id.myNodeNum, key.id.uuid)
                val restored =
                    row != null && dao.rollbackEnroutePacket(key.id.myNodeNum, key.id.uuid, key.attemptPacketId)
                val queued =
                    restored || (row?.data?.status == MessageStatus.QUEUED && row.packetId == key.attemptPacketId)
                if (queued) {
                    RecoveryStep(key.attemptPacketId, null)
                } else {
                    RecoveryStep(null, retirementSiblingsIfRetire(dao, key.id, key.attemptPacketId))
                }
            }

        QueuedRecoveryOutcome.Fail ->
            database.fencedRecovery { dao ->
                dao.failEnroutePacket(key.id.myNodeNum, key.id.uuid, key.attemptPacketId)
                val row = dao.getPacketByPersistedId(key.id.myNodeNum, key.id.uuid)
                val queued = row?.data?.status == MessageStatus.QUEUED && row.packetId == key.attemptPacketId
                if (queued) {
                    RecoveryStep(key.attemptPacketId, null)
                } else {
                    RecoveryStep(null, retirementSiblingsIfRetire(dao, key.id, key.attemptPacketId))
                }
            }

        is QueuedRecoveryOutcome.RestorePrior ->
            database.fencedRecovery { dao ->
                val restored =
                    dao.restoreFailedResend(
                        myNodeNum = key.id.myNodeNum,
                        uuid = key.id.uuid,
                        attemptedPacketId = key.attemptPacketId,
                        priorPacketId = outcome.priorPacketId,
                        priorDataId = outcome.priorDataId,
                        priorStatus = outcome.priorStatus,
                        priorRoutingError = outcome.priorRoutingError,
                        priorSfppHash = outcome.priorSfppHash,
                    )
                val queuedPrior =
                    if (outcome.priorStatus != MessageStatus.QUEUED) {
                        false
                    } else if (restored) {
                        true
                    } else {
                        val row = dao.getPacketByPersistedId(key.id.myNodeNum, key.id.uuid)
                        row?.data?.status == MessageStatus.QUEUED && row.packetId == outcome.priorPacketId
                    }
                RecoveryStep(
                    queuedPacketId = if (queuedPrior) outcome.priorPacketId else null,
                    retirement = retirementSiblingsIfRetire(dao, key.id, key.attemptPacketId),
                )
            }
    }

    /**
     * Applies the obligations of [owner] against its owning database. Every obligation's database work runs in an
     * immediate write transaction that re-checks [dbManager]'s current pool before touching rows, so a replacement pool
     * can apply the same obligation and claim its row before a stalled old handle resumes; the old handle observes that
     * it is superseded and leaves the row alone. An old handle that loses currency leaves its applied obligations
     * pending for the replacement pool to replay, and only current-storage registration clears obligations or moves
     * ownership. Clearing is compare-and-set on the obligation sequence so a newer obligation is never dropped.
     */
    suspend fun applyPendingRecoveries(database: MeshtasticDatabase, owner: DatabaseOwner) {
        val pending =
            if (dbManager.currentDb.value === database) {
                synchronized(stateLock) {
                    queuedSendState.value.pendingRecoveries.filterKeys { it.owner == owner }
                }
            } else {
                emptyMap<QueuedRecoveryKey, PendingQueuedRecovery>()
            }
        if (pending.isEmpty()) return
        val applied = mutableListOf<Pair<QueuedRecoveryKey, PendingQueuedRecovery>>()
        val recoveredQueuedRows = mutableMapOf<PersistedPacketId, Int>()
        val retirements = mutableListOf<Triple<PersistedPacketId, Int, List<PersistedPacketId>>>()
        for ((key, pendingRecovery) in pending) {
            when (val result = applyPendingRecovery(database, key, pendingRecovery)) {
                RecoveryWrite.Superseded -> break

                is RecoveryWrite.Applied -> {
                    applied += key to pendingRecovery
                    result.value.queuedPacketId?.let { recoveredQueuedRows[key.id] = it }
                    result.value.retirement?.let { siblings ->
                        retirements += Triple(key.id, key.attemptPacketId, siblings)
                    }
                }
            }
        }
        if (applied.isNotEmpty()) {
            recordAppliedRecoveries(database, owner, applied, recoveredQueuedRows, retirements)
        }
    }

    private fun recordAppliedRecoveries(
        database: MeshtasticDatabase,
        owner: DatabaseOwner,
        applied: List<Pair<QueuedRecoveryKey, PendingQueuedRecovery>>,
        recoveredQueuedRows: Map<PersistedPacketId, Int>,
        retirements: List<Triple<PersistedPacketId, Int, List<PersistedPacketId>>>,
    ) {
        synchronized(stateLock) {
            if (dbManager.currentDb.value === database) {
                val state = queuedSendState.value
                val appliedKeys =
                    applied
                        .filter { (key, recovery) -> state.pendingRecoveries[key]?.sequence == recovery.sequence }
                        .map { it.first }
                        .toSet()
                var updated = state.copy(pendingRecoveries = state.pendingRecoveries - appliedKeys)
                retirements.forEach { (id, attemptPacketId, siblings) ->
                    updated = updated.retireBindings(id, attemptPacketId, owner, siblings)
                }
                val recoveredRowOwners = recoveredQueuedRows.mapValues { (_, packetId) ->
                    QueuedRowOwner(owner, packetId)
                }
                val recoveredMeshOwners =
                    recoveredQueuedRows
                        .filter { it.value != 0 }
                        .entries
                        .associate { (id, packetId) -> packetId to QueuedMeshOwner(owner, id) }
                updated =
                    updated.copy(
                        packetOwners = updated.packetOwners + recoveredRowOwners,
                        meshPacketOwners = updated.meshPacketOwners + recoveredMeshOwners,
                    )
                queuedSendState.value = updated
            }
        }
    }
}
