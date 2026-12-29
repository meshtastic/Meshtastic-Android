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

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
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
 * another database. Every entry point must be reached under the repository's shared queue mutex.
 */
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

    /** Records the rows' owning storage bindings; a superseded database's registration never moves ownership. */
    fun recordQueuedSendOwner(database: MeshtasticDatabase, bindings: Map<PersistedPacketId, Int>) {
        val owner = database.queuedOwner
        queuedSendState.update { state ->
            if (dbManager.currentDb.value !== database) {
                state
            } else {
                state.copy(
                    packetOwners =
                    state.packetOwners + bindings.mapValues { (id, packetId) -> QueuedRowOwner(owner, packetId) },
                    meshPacketOwners =
                    state.meshPacketOwners +
                        bindings.mapNotNull { (id, packetId) ->
                            packetId.takeIf { it != 0 }?.let { packetId -> packetId to QueuedMeshOwner(owner, id) }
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
    fun snapshot(): QueuedSendOwnershipSnapshot = queuedSendState.value.let { state ->
        QueuedSendOwnershipSnapshot(
            packetOwners = state.packetOwners.mapValues { (_, binding) -> binding.owner },
            meshPacketOwners = state.meshPacketOwners.mapValues { (_, binding) -> binding.owner },
            pendingRecoveryKeys = state.pendingRecoveries.keys,
        )
    }

    fun recordPendingRecovery(key: QueuedRecoveryKey, outcome: QueuedRecoveryOutcome) {
        queuedSendState.update { state ->
            if (state.pendingRecoveries[key]?.outcome == outcome) {
                state
            } else {
                state.copy(
                    pendingRecoveries =
                    state.pendingRecoveries +
                        (key to PendingQueuedRecovery(sequence = state.nextRecoverySequence, outcome = outcome)),
                    nextRecoverySequence = state.nextRecoverySequence + 1,
                )
            }
        }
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
        val dao = database.packetDao()
        val row = dao.getPacketByPersistedId(id.myNodeNum, id.uuid)
        val stillQueuedAttempt =
            row?.data?.status == MessageStatus.QUEUED &&
                row.packetId == attemptPacketId &&
                !ContactKey(row.contact_key).isRetired
        if (stillQueuedAttempt) return
        val otherQueuedRows =
            if (attemptPacketId == 0) {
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
        retireAttemptOwnershipBindings(id, attemptPacketId, owner, otherQueuedRows)
    }

    /**
     * Drops this attempt's ownership bindings using sibling rows already read by the same database transaction as its
     * settlement, leaving newer bindings and other queued rows' packet-ID ownership intact.
     */
    private fun retireAttemptOwnershipBindings(
        id: PersistedPacketId,
        attemptPacketId: Int,
        owner: DatabaseOwner,
        otherQueuedRows: List<PersistedPacketId>,
    ) {
        queuedSendState.update { state ->
            val rowBinding = state.packetOwners[id]
            val meshBinding = if (attemptPacketId != 0) state.meshPacketOwners[attemptPacketId] else null
            val updatedMesh =
                when {
                    meshBinding == null || meshBinding.owner != owner || meshBinding.rowId != id ->
                        state.meshPacketOwners

                    otherQueuedRows.isNotEmpty() ->
                        state.meshPacketOwners + (attemptPacketId to QueuedMeshOwner(owner, otherQueuedRows.first()))

                    else -> state.meshPacketOwners - attemptPacketId
                }
            val updatedRows =
                if (rowBinding?.owner == owner && rowBinding.packetId == attemptPacketId) {
                    state.packetOwners - id
                } else {
                    state.packetOwners
                }
            state.copy(packetOwners = updatedRows, meshPacketOwners = updatedMesh)
        }
    }

    /**
     * Compare-and-remove variant for a pending restore recorded while this process cannot reach the owning storage's
     * DAO. The pending obligation restores the row before any claim or enumeration can use it.
     */
    fun retireAttemptOwnershipForPendingRestore(id: PersistedPacketId, attemptPacketId: Int, owner: DatabaseOwner) {
        queuedSendState.update { state ->
            val rowBinding = state.packetOwners[id]
            val meshBinding = if (attemptPacketId != 0) state.meshPacketOwners[attemptPacketId] else null
            state.copy(
                packetOwners =
                if (rowBinding?.owner == owner && rowBinding.packetId == attemptPacketId) {
                    state.packetOwners - id
                } else {
                    state.packetOwners
                },
                meshPacketOwners =
                if (meshBinding?.owner == owner && meshBinding.rowId == id) {
                    if (attemptPacketId != 0) state.meshPacketOwners - attemptPacketId else state.meshPacketOwners
                } else {
                    state.meshPacketOwners
                },
            )
        }
    }

    /**
     * After a successful enqueue, drops the attempt's mesh packet-ID binding only if a concurrent resend or claim has
     * already replaced its row binding, so an overwritten attempt never lingers as a stale mapping.
     */
    fun retireReplacedQueuedAttempt(id: PersistedPacketId, attemptPacketId: Int, owner: DatabaseOwner) {
        if (attemptPacketId == 0) return
        queuedSendState.update { state ->
            val rowBinding = state.packetOwners[id]
            if (rowBinding?.owner == owner && rowBinding.packetId == attemptPacketId) {
                state
            } else {
                val meshBinding = state.meshPacketOwners[attemptPacketId]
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
        queuedSendState.update { state ->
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

    /**
     * Applies the obligations of [owner] against its owning database. An admission can outlive the publication that
     * admitted it: applying to the owning handle settles the obligation even if another storage became current
     * meanwhile, while only current-storage registration may move ownership, and clearing the applied obligation keeps
     * a later claim from being rolled back as stale.
     */
    suspend fun applyPendingRecoveries(database: MeshtasticDatabase, owner: DatabaseOwner) {
        if (dbManager.currentDb.value !== database) return
        val pending = queuedSendState.value.pendingRecoveries.filterKeys { it.owner == owner }
        if (pending.isEmpty()) return
        val dao = database.packetDao()
        val recoveredQueuedRows = mutableMapOf<PersistedPacketId, Int>()
        pending.forEach { (key, pendingRecovery) ->
            applyPendingRecovery(dao, database, owner, key, pendingRecovery)?.let {
                recoveredQueuedRows[key.id] = it
            }
        }
        val recoveredRowOwners = recoveredQueuedRows.mapValues { (_, packetId) -> QueuedRowOwner(owner, packetId) }
        val recoveredMeshOwners =
            recoveredQueuedRows
                .filter { it.value != 0 }
                .entries
                .associate { (id, packetId) ->
                    packetId to QueuedMeshOwner(owner, id)
                }
        queuedSendState.update { state ->
            val stillCurrent = dbManager.currentDb.value === database
            val appliedKeys =
                pending.filter { (key, recovery) -> state.pendingRecoveries[key]?.sequence == recovery.sequence }.keys
            state.copy(
                packetOwners = if (stillCurrent) state.packetOwners + recoveredRowOwners else state.packetOwners,
                meshPacketOwners =
                if (stillCurrent) state.meshPacketOwners + recoveredMeshOwners else state.meshPacketOwners,
                pendingRecoveries = state.pendingRecoveries - appliedKeys,
            )
        }
    }

    /**
     * Applies one pending obligation to its owning database; returns the packet ID of the row it settled back to
     * QUEUED, so its ownership binding can be restored. A row that cannot be settled retires the attempt's ownership.
     */
    private suspend fun applyPendingRecovery(
        dao: PacketDao,
        database: MeshtasticDatabase,
        owner: DatabaseOwner,
        key: QueuedRecoveryKey,
        pendingRecovery: PendingQueuedRecovery,
    ): Int? {
        val id = key.id
        return when (val outcome = pendingRecovery.outcome) {
            QueuedRecoveryOutcome.Requeue -> {
                val row = dao.getPacketByPersistedId(id.myNodeNum, id.uuid)
                val restored = row != null && dao.rollbackEnroutePacket(id.myNodeNum, id.uuid, key.attemptPacketId)
                if (restored || (row?.data?.status == MessageStatus.QUEUED && row.packetId == key.attemptPacketId)) {
                    key.attemptPacketId
                } else {
                    retireAttemptOwnership(database, id, key.attemptPacketId, owner)
                    null
                }
            }

            QueuedRecoveryOutcome.Fail -> {
                dao.failEnroutePacket(id.myNodeNum, id.uuid, key.attemptPacketId)
                val row = dao.getPacketByPersistedId(id.myNodeNum, id.uuid)
                if (row?.data?.status == MessageStatus.QUEUED && row.packetId == key.attemptPacketId) {
                    key.attemptPacketId
                } else {
                    retireAttemptOwnership(database, id, key.attemptPacketId, owner)
                    null
                }
            }

            is QueuedRecoveryOutcome.RestorePrior -> {
                val restored =
                    dao.restoreFailedResend(
                        myNodeNum = id.myNodeNum,
                        uuid = id.uuid,
                        attemptedPacketId = key.attemptPacketId,
                        priorPacketId = outcome.priorPacketId,
                        priorDataId = outcome.priorDataId,
                        priorStatus = outcome.priorStatus,
                        priorRoutingError = outcome.priorRoutingError,
                        priorSfppHash = outcome.priorSfppHash,
                    )
                retireAttemptOwnership(database, id, key.attemptPacketId, owner)
                if (restored && outcome.priorStatus == MessageStatus.QUEUED) outcome.priorPacketId else null
            }
        }
    }
}
