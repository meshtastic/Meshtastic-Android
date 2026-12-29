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

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okio.ByteString
import org.meshtastic.core.database.DatabaseProvider
import org.meshtastic.core.database.MeshtasticDatabase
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
 * settlement, outgoing status settlement, rollback of a refused send, failure settlement, and resends. Each operation
 * settles pending recoveries and consults or rebinds ownership only while its database is still current, and all of
 * them must be reached under the repository's shared [mutex], except where a method takes that lock itself.
 */
internal class QueuedSendSettlement(
    private val dbManager: DatabaseProvider,
    private val mutex: Mutex,
    private val ownership: QueuedSendOwnership,
) {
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
    suspend fun queuedPackets(database: MeshtasticDatabase): List<PersistedQueuedPacket> {
        ownership.applyPendingRecoveries(database, database.queuedOwner)
        val rows = database.packetDao().getAllPersistedPackets().filter { it.data.status == MessageStatus.QUEUED }
        ownership.recordQueuedSendOwner(
            database,
            rows.associate { PersistedPacketId(it.myNodeNum, it.uuid) to it.data.id },
        )
        val token = database.queuedOwner.opaqueToken()
        return rows.map { PersistedQueuedPacket(PersistedPacketId(it.myNodeNum, it.uuid), token) }
    }

    /** Enumerates ENROUTE rows of [database] after settling its pending recoveries. */
    suspend fun enroutePackets(database: MeshtasticDatabase): List<PersistedPacket> {
        ownership.applyPendingRecoveries(database, database.queuedOwner)
        return database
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
    ): Boolean {
        val owner = database.queuedOwner
        ownership.applyPendingRecoveries(database, owner)
        if (ownership.snapshot().hasPendingRecovery(id, owner)) {
            return false
        }
        val timedOut = database.packetDao().timeOutEnroutePacket(id.myNodeNum, id.uuid, packetId, routingError)
        ownership.retireAttemptOwnership(database, id, packetId, owner)
        return timedOut
    }

    suspend fun claimQueuedPacket(
        database: MeshtasticDatabase,
        id: PersistedPacketId,
        expectedOwner: String?,
    ): QueuedClaim {
        val owner = database.queuedOwner
        val superseded =
            (expectedOwner != null && owner.opaqueToken() != expectedOwner) ||
                run {
                    ownership.applyPendingRecoveries(database, owner)
                    dbManager.currentDb.value !== database
                }
        if (superseded) return QueuedClaim.Unavailable
        val row =
            database.packetDao().getPacketByPersistedId(id.myNodeNum, id.uuid)?.takeUnless {
                ContactKey(it.contact_key).isRetired
            }
        return ownership.settledClaim(database, owner, row, ownership.snapshot().rowOwner(id)) {
            database.packetDao().claimQueuedPacket(id.myNodeNum, id.uuid)
        }
    }

    suspend fun claimQueuedPacketByPacketIdIfUnique(
        database: MeshtasticDatabase,
        packetId: Int,
        expectedOwner: String?,
    ): QueuedClaim {
        val owner = database.queuedOwner
        val superseded =
            (expectedOwner != null && owner.opaqueToken() != expectedOwner) ||
                run {
                    ownership.applyPendingRecoveries(database, owner)
                    dbManager.currentDb.value !== database
                }
        if (superseded) return QueuedClaim.Unavailable
        val row =
            database.packetDao().findPacketsWithId(packetId).singleOrNull()?.takeUnless {
                ContactKey(it.contact_key).isRetired
            }
        return ownership.settledClaim(database, owner, row, ownership.snapshot().meshOwner(packetId)) {
            database.packetDao().claimQueuedPacketByPacketIdIfUnique(packetId)
        }
    }

    suspend fun rollbackEnroutePacket(claim: QueuedClaim.Claimed, refusedBeforeSend: Boolean): Boolean {
        if (!refusedBeforeSend) return false
        val settled = dbManager.withDb { database ->
            mutex.withLock {
                val id = claim.id
                val owner = database.queuedOwner
                val attemptPacketId = claim.packet.id
                ownership.applyPendingRecoveries(database, owner)
                val stillCurrent = dbManager.currentDb.value === database
                when {
                    stillCurrent && claim.source != null && database.source == claim.source -> {
                        val restored =
                            database.packetDao().rollbackEnroutePacket(id.myNodeNum, id.uuid, attemptPacketId)
                        if (restored) {
                            ownership.recordQueuedSendOwner(database, mapOf(id to attemptPacketId))
                        } else {
                            ownership.retireAttemptOwnership(database, id, attemptPacketId, owner)
                        }
                        restored
                    }

                    stillCurrent && owner == claim.owner -> {
                        val restored =
                            database.packetDao().rollbackEnroutePacket(id.myNodeNum, id.uuid, attemptPacketId)
                        if (restored) {
                            ownership.recordQueuedSendOwner(database, mapOf(id to attemptPacketId))
                        } else {
                            ownership.retireAttemptOwnership(database, id, attemptPacketId, owner)
                        }
                        restored
                    }

                    else -> {
                        // A definite pre-send refusal from a database that is not current: keep its row
                        // identity, attempt, and stable storage owner, never writing to the current database.
                        // The obligation is applied when that storage is next current or reopened.
                        ownership.recordPendingRecovery(
                            QueuedRecoveryKey(id = id, owner = claim.owner, attemptPacketId = attemptPacketId),
                            QueuedRecoveryOutcome.Requeue,
                        )
                        ownership.retireAttemptOwnershipForPendingRestore(id, attemptPacketId, claim.owner)
                        false
                    }
                }
            }
        }
        return settled
            ?: run {
                mutex.withLock {
                    ownership.recordPendingRecovery(
                        QueuedRecoveryKey(claim.id, claim.owner, claim.packet.id),
                        QueuedRecoveryOutcome.Requeue,
                    )
                    ownership.retireAttemptOwnershipForPendingRestore(claim.id, claim.packet.id, claim.owner)
                }
                false
            }
    }

    suspend fun markQueuedPacketFailed(claim: QueuedClaim.Claimed): Boolean {
        val settled = dbManager.withDb { database ->
            mutex.withLock {
                val id = claim.id
                val owner = database.queuedOwner
                val attemptPacketId = claim.packet.id
                ownership.applyPendingRecoveries(database, owner)
                val stillCurrent = dbManager.currentDb.value === database
                when {
                    stillCurrent && claim.source != null && database.source == claim.source -> {
                        val failed = database.packetDao().failEnroutePacket(id.myNodeNum, id.uuid, attemptPacketId)
                        ownership.retireAttemptOwnership(database, id, attemptPacketId, owner)
                        failed
                    }

                    stillCurrent && owner == claim.owner -> {
                        val failed = database.packetDao().failEnroutePacket(id.myNodeNum, id.uuid, attemptPacketId)
                        ownership.retireAttemptOwnership(database, id, attemptPacketId, owner)
                        failed
                    }

                    else -> {
                        ownership.recordPendingRecovery(
                            QueuedRecoveryKey(id = id, owner = claim.owner, attemptPacketId = attemptPacketId),
                            QueuedRecoveryOutcome.Fail,
                        )
                        ownership.retireAttemptOwnershipForPendingRestore(id, attemptPacketId, claim.owner)
                        false
                    }
                }
            }
        }
        if (settled == null) {
            mutex.withLock {
                ownership.recordPendingRecovery(
                    QueuedRecoveryKey(claim.id, claim.owner, claim.packet.id),
                    QueuedRecoveryOutcome.Fail,
                )
                ownership.retireAttemptOwnershipForPendingRestore(claim.id, claim.packet.id, claim.owner)
            }
            return false
        }
        return settled
    }

    /** Admits an outgoing ACK/status write and retires the row's attempt ownership when it lands. */
    suspend fun updateOutgoingMessageStatus(
        database: MeshtasticDatabase,
        packet: MeshPacket,
        status: MessageStatus,
    ): RoomPacket? {
        val stored = database.packetDao().updateOutgoingMessageStatus(packet, status)
        if (stored != null) {
            ownership.retireAttemptOwnership(
                database,
                PersistedPacketId(stored.myNodeNum, stored.uuid),
                stored.data.id,
                database.queuedOwner,
            )
        }
        return stored
    }

    /** Admits an outgoing queue-status write and retires the row's attempt ownership when it lands. */
    suspend fun applyOutgoingQueueStatus(
        database: MeshtasticDatabase,
        packet: MeshPacket,
        status: MessageStatus,
        routingError: Int?,
    ): RoomPacket? {
        val stored = database.packetDao().applyOutgoingQueueStatus(packet, status, routingError)
        if (stored != null) {
            ownership.retireAttemptOwnership(
                database,
                PersistedPacketId(stored.myNodeNum, stored.uuid),
                stored.data.id,
                database.queuedOwner,
            )
        }
        return stored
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
                mutex.withLock {
                    val owner = database.queuedOwner
                    ownership.applyPendingRecoveries(database, owner)
                    if (dbManager.currentDb.value !== database) return@withLock null
                    val original = database.packetDao().requeueMessage(uuid, packetId) ?: return@withLock null
                    val id = PersistedPacketId(myNodeNum = original.myNodeNum, uuid = uuid)
                    ownership.recordQueuedSendOwner(database, mapOf(id to packetId))
                    if (original.data.id != packetId && original.data.id != 0) {
                        ownership.retireAttemptOwnership(database, id, original.data.id, owner)
                    }
                    ResentQueuedPacket(
                        origin = PersistedQueuedPacket(id, owner.opaqueToken()),
                        owner = owner,
                        priorPacketId = original.packetId,
                        priorDataId = original.data.id,
                        priorStatus = original.data.status,
                        priorRoutingError = original.routingError,
                        priorSfppHash = original.sfpp_hash,
                    )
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
        val restored = dbManager.withDb { database ->
            mutex.withLock {
                if (database.queuedOwner != resent.owner) {
                    ownership.recordPendingRecovery(key, outcome)
                    ownership.retireAttemptOwnershipForPendingRestore(
                        resent.origin.id,
                        attemptedPacketId,
                        resent.owner,
                    )
                    false
                } else {
                    ownership.applyPendingRecoveries(database, database.queuedOwner)
                    if (dbManager.currentDb.value !== database) {
                        ownership.recordPendingRecovery(key, outcome)
                        ownership.retireAttemptOwnershipForPendingRestore(
                            resent.origin.id,
                            attemptedPacketId,
                            resent.owner,
                        )
                        false
                    } else {
                        val didRestore =
                            database
                                .packetDao()
                                .restoreFailedResend(
                                    myNodeNum = resent.origin.id.myNodeNum,
                                    uuid = resent.origin.id.uuid,
                                    attemptedPacketId = attemptedPacketId,
                                    priorPacketId = resent.priorPacketId,
                                    priorDataId = resent.priorDataId,
                                    priorStatus = resent.priorStatus,
                                    priorRoutingError = resent.priorRoutingError,
                                    priorSfppHash = resent.priorSfppHash,
                                )
                        ownership.retireAttemptOwnership(
                            database,
                            resent.origin.id,
                            attemptedPacketId,
                            resent.owner,
                        )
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
        if (restored == null) {
            mutex.withLock {
                ownership.recordPendingRecovery(key, outcome)
                ownership.retireAttemptOwnershipForPendingRestore(resent.origin.id, attemptedPacketId, resent.owner)
            }
        }
    }
}
