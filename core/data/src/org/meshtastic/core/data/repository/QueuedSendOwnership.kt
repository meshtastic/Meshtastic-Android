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
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import org.meshtastic.core.database.DatabaseProvider
import org.meshtastic.core.database.MeshtasticDatabase
import org.meshtastic.core.database.StorageRetirementSource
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
}

/**
 * Identifies a pending obligation by its row, owning storage, attempted packet ID, and process-local claim token so an
 * older attempt can never settle a replacement claim that reused the packet ID.
 */
internal data class QueuedRecoveryKey(
    val id: PersistedPacketId,
    val owner: DatabaseOwner,
    val attemptPacketId: Int,
    val attemptToken: Long,
)

/** A pending settlement as read by a claim operation. */
internal data class QueuedRecoveryInfo(
    val key: QueuedRecoveryKey,
    val outcome: QueuedRecoveryOutcome,
    val sequence: Long,
)

/**
 * One queued-send attempt's immutable identity: its row, owning storage, attempt packet ID, and the process-local
 * monotonic token of its active claim or queued registration. A zero token denotes an unregistered status-only row.
 */
internal data class QueuedAttemptIdentity(
    val id: PersistedPacketId,
    val owner: DatabaseOwner,
    val packetId: Int,
    val attemptToken: Long,
    val zeroRead: QueuedZeroReadStamp? = null,
)

/** Identifies one in-flight zero-token status capture by row or packet ID in its storage owner. */
internal data class QueuedZeroReadKey(val id: PersistedPacketId?, val owner: DatabaseOwner, val packetId: Int)

/**
 * A bounded in-flight zero-token status capture held only while its status scope runs and never published with the
 * ownership state. A registration matching the capture records only the registering row, so the superseded check can
 * reject that exact stale row while an unrelated row sharing the captured packet ID still applies.
 */
internal class QueuedZeroReadStamp internal constructor(val key: QueuedZeroReadKey) {
    /** Rows whose registration landed while this capture's status write was suspended; guarded by the state lock. */
    internal val invalidatedRows = mutableSetOf<PersistedPacketId>()

    /** Whether [row]'s registration invalidated this capture; called under the state lock. */
    internal fun isInvalidatedFor(row: PersistedPacketId): Boolean = row in invalidatedRows
}

/**
 * Cheap immutable reference to the ownership state captured before a status operation suspends. Resolves one row's
 * captured attempt identity without copying every active row or claim.
 */
internal fun interface QueuedAttemptLookup {
    fun attempt(id: PersistedPacketId, owner: DatabaseOwner, fallbackPacketId: Int): QueuedAttemptIdentity
}

/**
 * Snapshot of the attempt registration owning a row before its DAO claim transition. A zero token denotes an
 * unregistered row; claim admission requires the same registration to still own the row, and acceptance rejects a newer
 * registration that took ownership while the transaction was in flight, so a resend or replacement claim is never
 * displaced and the stale claim commits no DAO transition.
 */
internal data class QueuedClaimRegistration(val packetId: Int, val token: Long)

/** How a queued-owner registration treats attempt state already recorded for the same row and storage. */
internal enum class QueuedOwnerRegistration {
    /** A resend replaces the row's queued binding with a fresh attempt token even when it reuses the packet ID. */
    Replace,

    /** Reconnect enumeration preserves a matching queued binding and an active recovery obligation for the row. */
    PreserveMatching,

    /** A late initial insert registers only a row no attempt, claim, or owner binding already owns. */
    PreserveExisting,
}

/**
 * Queued-send ownership registry for one repository. The stable backing storage each queued-send dispatch belongs to: a
 * claim runs only in the storage its row was queued in, so a uuid-colliding QUEUED row in another database can never be
 * claimed, stamped, or rolled back for someone else's work. Fresh saves and in-place resends register their row's
 * storage owner before returning work to the caller, and enumeration records the rows it read only while that database
 * is still current. In-memory by design: after a process restart the reconnect requeue-all re-records owners for every
 * QUEUED row of the reconnecting database and re-dispatches their work. Pending recoveries retain only a stable storage
 * owner, row identity, attempt packet ID, and typed outcome metadata, so a definite refusal from a switched-away
 * database settles when that storage is next current or reopened without retaining handles or writing to another
 * database. Database work is serialized per pool by the settlement layer; shared map transitions are guarded by a short
 * state lock and never held across database I/O. Active claims carry a process-local monotonic token so a stalled
 * completion from an earlier claim is rejected even when a replacement claim reuses the row's packet ID. A provider
 * that can retire storage incarnations exposes the [StorageRetirementSource] capability; every ownership transition and
 * wait drops entries bound to identities it no longer considers live.
 */
@Suppress("TooManyFunctions") // Ownership registry operations mirror queued-send storage and recovery concerns.
internal class QueuedSendOwnership(private val dbManager: DatabaseProvider) {
    private val retirementSource = dbManager as? StorageRetirementSource

    private data class PendingQueuedRecovery(val sequence: Long, val outcome: QueuedRecoveryOutcome)

    private data class ActiveClaimKey(val id: PersistedPacketId, val owner: DatabaseOwner)

    private data class ActiveQueuedClaim(val owner: DatabaseOwner, val packetId: Int, val token: Long)

    private enum class RecoveryWait {
        Waiting,
        Ready,
        Settled,
    }

    /** Row-id binding carries the registered attempt's packet ID and monotonic token for compare-and-remove cleanup. */
    private data class QueuedRowOwner(val owner: DatabaseOwner, val packetId: Int, val token: Long)

    /** Legacy packet-ID binding carries the row identity and token for compare-and-remove cleanup. */
    private data class QueuedMeshOwner(val owner: DatabaseOwner, val rowId: PersistedPacketId, val token: Long)

    private data class QueuedSendState(
        val packetOwners: Map<PersistedPacketId, QueuedRowOwner> = emptyMap(),
        val meshPacketOwners: Map<Int, QueuedMeshOwner> = emptyMap(),
        val pendingRecoveries: Map<QueuedRecoveryKey, PendingQueuedRecovery> = emptyMap(),
        val nextRecoverySequence: Long = 0L,
        val activeClaims: Map<ActiveClaimKey, ActiveQueuedClaim> = emptyMap(),
        val nextAttemptToken: Long = 1L,
    )

    private fun QueuedSendState.matchesActive(key: QueuedRecoveryKey): Boolean {
        val active = activeClaims[ActiveClaimKey(key.id, key.owner)] ?: return false
        return active.owner == key.owner && active.packetId == key.attemptPacketId && active.token == key.attemptToken
    }

    private fun QueuedSendState.attemptIdentity(id: PersistedPacketId, owner: DatabaseOwner): QueuedAttemptIdentity? {
        val active = activeClaims[ActiveClaimKey(id, owner)]
        if (active != null && active.owner == owner) {
            return QueuedAttemptIdentity(id, owner, active.packetId, active.token)
        }
        val binding = packetOwners[id]
        return if (binding != null && binding.owner == owner) {
            QueuedAttemptIdentity(id, owner, binding.packetId, binding.token)
        } else {
            null
        }
    }

    private fun QueuedSendState.claimRegistrationMatches(
        id: PersistedPacketId,
        owner: DatabaseOwner,
        expected: QueuedClaimRegistration,
    ): Boolean {
        val current = attemptIdentity(id, owner)
        return if (expected.token == 0L) {
            current == null
        } else {
            current != null && current.packetId == expected.packetId && current.attemptToken == expected.token
        }
    }

    /**
     * Post-commit acceptance check for [expected]: a registration that still owns the row with the captured packet ID
     * and token, or no registration at all with a nonzero token, whose absence is the attempt's own queue exit retiring
     * the binding once the claim committed. A different registration that took ownership in [owner] still rejects.
     */
    private fun QueuedSendState.claimRegistrationAcceptedAfterCommit(
        id: PersistedPacketId,
        owner: DatabaseOwner,
        expected: QueuedClaimRegistration,
    ): Boolean {
        val current = attemptIdentity(id, owner)
        return if (expected.token == 0L) {
            current == null
        } else {
            current == null || (current.packetId == expected.packetId && current.attemptToken == expected.token)
        }
    }

    private val queuedSendState = MutableStateFlow(QueuedSendState())

    /** Guards the shared ownership maps; never held across database I/O. */
    private val stateLock = SynchronizedObject()

    /**
     * In-flight zero-token status captures, kept off the published state so a status read never emits to watchers or
     * invalidates the shared maps; guarded by [stateLock] and emptied by each capture's own scope release.
     */
    private val activeZeroReads = HashMap<QueuedZeroReadKey, MutableList<QueuedZeroReadStamp>>()

    /** Retirement revision the last completed prune pass observed; passes repeat only when it advances. */
    private var lastPrunedRevision = -1L

    /** Drops every binding, obligation, and claim bound to a storage incarnation the provider retired. */
    private fun pruneRetiredLocked(state: QueuedSendState): QueuedSendState {
        val source = retirementSource
        // The revision is captured before scanning so a retirement concurrent with this pass stays pending for the next
        // one instead of being marked processed by it; a pass runs only when that captured revision is fresh.
        val revision = source?.storageRetirementRevision?.value?.takeIf { current -> current != lastPrunedRevision }
        if (source == null || revision == null) return state
        val pruned =
            state.copy(
                packetOwners =
                state.packetOwners.filterValues { source.isStorageIdentityLive(it.owner.storageIdentity) },
                meshPacketOwners =
                state.meshPacketOwners.filterValues { source.isStorageIdentityLive(it.owner.storageIdentity) },
                pendingRecoveries =
                state.pendingRecoveries.filterKeys { source.isStorageIdentityLive(it.owner.storageIdentity) },
                activeClaims = state.activeClaims.filterKeys { source.isStorageIdentityLive(it.owner.storageIdentity) },
            )
        if (pruned != state) {
            // Updating the shared state releases any recovery waiters whose obligation was pruned.
            queuedSendState.value = pruned
        }
        lastPrunedRevision = revision
        return pruned
    }

    private fun prunedStateLocked(): QueuedSendState = pruneRetiredLocked(queuedSendState.value)

    /**
     * Records [id]'s registration in the active zero-token captures it exactly matches: the row's own capture, and a
     * packet-ID capture registered under the same packet ID. A no-op without active status readers.
     */
    private fun invalidateZeroReadsLocked(id: PersistedPacketId, owner: DatabaseOwner, packetId: Int) {
        if (activeZeroReads.isEmpty()) return
        activeZeroReads[QueuedZeroReadKey(id, owner, 0)]?.forEach { stamp -> stamp.invalidatedRows += id }
        activeZeroReads[QueuedZeroReadKey(null, owner, packetId)]?.forEach { stamp -> stamp.invalidatedRows += id }
    }

    private fun releaseZeroReadLocked(stamp: QueuedZeroReadStamp) {
        val stamps = activeZeroReads[stamp.key] ?: return
        stamps.remove(stamp)
        if (stamps.isEmpty()) activeZeroReads.remove(stamp.key)
    }

    /** Whether [owner] still names a live storage incarnation tracked by the provider. */
    fun isOwnerLive(owner: DatabaseOwner): Boolean =
        retirementSource?.isStorageIdentityLive(owner.storageIdentity) ?: true

    /**
     * Records the rows' owning storage bindings; a superseded database's registration never moves ownership.
     * [registration] selects whether an existing attempt or binding is replaced, preserved when matching, or left
     * untouched by a late initial insert. Reusing the token of an unchanged binding keeps periodic enumeration from
     * invalidating an in-flight status capture, while a resend registers a fresh token even when it reuses the packet
     * ID.
     */
    fun recordQueuedSendOwner(
        database: MeshtasticDatabase,
        bindings: Map<PersistedPacketId, Int>,
        registration: QueuedOwnerRegistration = QueuedOwnerRegistration.Replace,
    ) {
        val owner = database.queuedOwner
        synchronized(stateLock) {
            if (dbManager.currentDb.value === database && isOwnerLive(owner)) {
                val state = prunedStateLocked()
                val protectedIds: Set<PersistedPacketId> =
                    when (registration) {
                        QueuedOwnerRegistration.Replace -> emptySet()

                        // Enumeration registers only rows that do not still owe a newer recovery obligation; a queued
                        // row restored by an older requeue must keep its obligation and active attempt intact.
                        QueuedOwnerRegistration.PreserveMatching ->
                            state.pendingRecoveries.keys
                                .filter { it.owner == owner && state.matchesActive(it) }
                                .mapTo(mutableSetOf()) { it.id }

                        // A late initial insert may resume after enumeration, a claim, a resend, or a requeue
                        // registered the row; it must not displace that attempt or its fresh binding.
                        QueuedOwnerRegistration.PreserveExisting ->
                            bindings.keys.filterTo(mutableSetOf()) { id ->
                                state.activeClaims[ActiveClaimKey(id, owner)] != null ||
                                    state.packetOwners[id]?.owner == owner
                            }
                    }
                val effectiveBindings =
                    if (protectedIds.isEmpty()) bindings else bindings.filterKeys { it !in protectedIds }
                effectiveBindings.forEach { (id, packetId) -> invalidateZeroReadsLocked(id, owner, packetId) }
                var nextToken = state.nextAttemptToken
                val rowBindings = mutableMapOf<PersistedPacketId, QueuedRowOwner>()
                val meshBindings = mutableMapOf<Int, QueuedMeshOwner>()
                for ((id, packetId) in effectiveBindings) {
                    val existing =
                        if (registration == QueuedOwnerRegistration.PreserveMatching) {
                            state.packetOwners[id]?.takeIf {
                                it.owner == owner && it.packetId == packetId
                            }
                        } else {
                            null
                        }
                    val token = existing?.token ?: nextToken++
                    rowBindings[id] = QueuedRowOwner(owner, packetId, token)
                    if (packetId != 0) meshBindings[packetId] = QueuedMeshOwner(owner, id, token)
                }
                queuedSendState.value =
                    state.copy(
                        packetOwners = state.packetOwners + rowBindings,
                        meshPacketOwners = state.meshPacketOwners + meshBindings,
                        activeClaims =
                        state.activeClaims.filterNot { (claimKey, _) ->
                            claimKey.id in effectiveBindings && claimKey.owner == owner
                        },
                        pendingRecoveries =
                        state.pendingRecoveries.filterNot { (key, _) ->
                            key.id in effectiveBindings && key.owner == owner
                        },
                        nextAttemptToken = nextToken,
                    )
            }
        }
    }

    /**
     * Admits a claimed QUEUED row against its recorded owner: rows without a recorded owner or an active/queued attempt
     * registration stay pending registration, foreign or retired rows are unavailable, and a claimed row retires its
     * attempt's ownership in the claim's storage using the sibling rows returned inside the claim transaction.
     */
    suspend fun settledClaim(
        database: MeshtasticDatabase,
        owner: DatabaseOwner,
        row: RoomPacket?,
        recorded: DatabaseOwner?,
        claim: suspend (PersistedPacketId, QueuedClaimRegistration) -> ClaimedQueuedPacket?,
    ): QueuedClaim = when {
        !isOwnerLive(owner) -> QueuedClaim.Unavailable

        row == null || (recorded != null && recorded != owner) -> QueuedClaim.Unavailable

        row.data.status != MessageStatus.QUEUED -> QueuedClaim.AlreadyHandled

        recorded == null -> QueuedClaim.PendingRegistration

        else -> {
            val rowId = PersistedPacketId(row.myNodeNum, row.uuid)
            val registration = captureClaimRegistration(rowId, owner)
            if (registration.token == 0L) {
                // A recorded owner without a row or active registration is a stale mesh-only binding. Do not commit
                // a
                // DAO ENROUTE transition for an unregistered row, since a late initial registration arriving before
                // acceptance would make the stale claim reject and orphan the ENROUTE row.
                QueuedClaim.PendingRegistration
            } else {
                when (val claimed = claim(rowId, registration)) {
                    null -> QueuedClaim.Unavailable
                    else -> acceptedClaim(database, owner, claimed, registration)
                }
            }
        }
    }

    /** Installs the active attempt for a claimed row that still carries QUEUED, or reports it already handled. */
    private fun acceptedClaim(
        database: MeshtasticDatabase,
        owner: DatabaseOwner,
        claimed: ClaimedQueuedPacket,
        registration: QueuedClaimRegistration,
    ): QueuedClaim {
        val packet = claimed.packet
        if (packet.data.status != MessageStatus.QUEUED) return QueuedClaim.AlreadyHandled
        val id = PersistedPacketId(packet.myNodeNum, packet.uuid)
        val queuedSiblings =
            claimed.queuedSiblings.map { sibling -> PersistedPacketId(sibling.myNodeNum, sibling.uuid) }
        val attemptToken = acceptClaim(id, owner, packet.data.id, queuedSiblings, registration)
        return if (attemptToken == null) {
            QueuedClaim.Unavailable
        } else {
            QueuedClaim.Claimed(
                persisted = PersistedPacket(id, packet.data, database.source, attemptToken = attemptToken),
                owner = owner,
            )
        }
    }

    /** The storage owner [id]'s queued-send dispatch was recorded under, or null before its registration. */
    fun rowOwner(id: PersistedPacketId): DatabaseOwner? = synchronized(stateLock) {
        prunedStateLocked().packetOwners[id]?.owner
    }

    /** The storage owner a legacy [packetId] dispatch was recorded under, or null before its registration. */
    fun meshOwner(packetId: Int): DatabaseOwner? = synchronized(stateLock) {
        prunedStateLocked().meshPacketOwners[packetId]?.owner
    }

    /** A pending settlement for [id] owned by [owner], or null when none is active. */
    fun pendingRecovery(id: PersistedPacketId, owner: DatabaseOwner): QueuedRecoveryInfo? = synchronized(stateLock) {
        val state = prunedStateLocked()
        state.pendingRecoveries.entries
            .filter { (key, _) -> key.id == id && key.owner == owner && state.matchesActive(key) }
            .maxByOrNull { it.value.sequence }
            ?.let { QueuedRecoveryInfo(it.key, it.value.outcome, it.value.sequence) }
    }

    /** Whether [id] still owes an active recovery obligation to [owner]. */
    fun hasPendingRecovery(id: PersistedPacketId, owner: DatabaseOwner): Boolean = synchronized(stateLock) {
        val state = prunedStateLocked()
        state.pendingRecoveries.keys.any { it.id == id && it.owner == owner && state.matchesActive(it) }
    }

    /** Whether a row or legacy packet ID owes an active recovery to the storage identified by [ownerToken]. */
    fun hasPendingRecoveryForOwnerToken(id: PersistedPacketId?, packetId: Int?, ownerToken: String): Boolean =
        synchronized(stateLock) {
            val state = prunedStateLocked()
            state.pendingRecoveries.keys.any { key ->
                val matchesRow = if (id != null) key.id == id else packetId != null && key.attemptPacketId == packetId
                matchesRow && key.owner.opaqueToken() == ownerToken && state.matchesActive(key)
            }
        }

    /** The attempt token currently owning [id] in [owner], or null when unclaimed. */
    fun activeClaimToken(id: PersistedPacketId, owner: DatabaseOwner): Long? = synchronized(stateLock) {
        prunedStateLocked().activeClaims[ActiveClaimKey(id, owner)]?.takeIf { it.owner == owner }?.token
    }

    /** Whether [attemptToken] is the active claim for the row and attempt packet ID in [owner]. */
    fun isCurrentAttempt(
        id: PersistedPacketId,
        owner: DatabaseOwner,
        attemptPacketId: Int,
        attemptToken: Long,
    ): Boolean = synchronized(stateLock) {
        val active = prunedStateLocked().activeClaims[ActiveClaimKey(id, owner)]
        active != null &&
            active.owner == owner &&
            active.packetId == attemptPacketId &&
            active.token == attemptToken &&
            attemptToken != 0L
    }

    /** Captures [id]'s current attempt identity in [owner], or a zero-token identity when none is registered. */
    fun captureAttempt(id: PersistedPacketId, owner: DatabaseOwner, fallbackPacketId: Int = 0): QueuedAttemptIdentity =
        synchronized(stateLock) {
            val state = prunedStateLocked()
            state.attemptIdentity(id, owner) ?: QueuedAttemptIdentity(id, owner, fallbackPacketId, 0L)
        }

    /**
     * Captures the registration owning [id] in [owner] before a claim's DAO transition commits, or a zero-token
     * registration with packet ID 0 when no attempt is registered; both claim checks key absence on the zero token.
     */
    fun captureClaimRegistration(id: PersistedPacketId, owner: DatabaseOwner): QueuedClaimRegistration =
        synchronized(stateLock) {
            val current = prunedStateLocked().attemptIdentity(id, owner)
            if (current == null) {
                QueuedClaimRegistration(0, 0L)
            } else {
                QueuedClaimRegistration(current.packetId, current.attemptToken)
            }
        }

    /** Whether [expected] is still the registration owning [id] in [owner] when a claim transaction is admitted. */
    fun isClaimRegistrationCurrent(
        id: PersistedPacketId,
        owner: DatabaseOwner,
        expected: QueuedClaimRegistration,
    ): Boolean = synchronized(stateLock) {
        prunedStateLocked().claimRegistrationMatches(id, owner, expected)
    }

    /**
     * Runs [block] with a status attempt captured before its first suspension. A registered row resolves against the
     * captured immutable state; an unregistered row resolves to a zero-token identity stamped with a bounded in-flight
     * read under [stateLock], separate from the published state, so a status read never emits to the state watchers.
     * While the write is suspended, a registration invalidates only the matching row's resolution - even after that
     * registration's own attempt settles - while an unrelated row sharing the captured packet ID, and a fresh late
     * write that starts after settlement, still apply. The stamp dies when the scope exits, so nothing outlives the
     * status call.
     */
    internal suspend fun withStatusAttempts(
        owner: DatabaseOwner,
        keyPacketId: Int = 0,
        row: PersistedPacketId? = null,
        block: suspend (QueuedAttemptLookup) -> Unit,
    ) {
        val (snapshot, stamp) =
            synchronized(stateLock) {
                val snapshot = prunedStateLocked()
                val key =
                    if (row == null) {
                        QueuedZeroReadKey(null, owner, keyPacketId)
                    } else {
                        QueuedZeroReadKey(row, owner, 0)
                    }
                val stamp = QueuedZeroReadStamp(key)
                activeZeroReads.getOrPut(key) { mutableListOf() }.add(stamp)
                snapshot to stamp
            }
        try {
            block(
                QueuedAttemptLookup { id, lookupOwner, fallbackPacketId ->
                    snapshot.attemptIdentity(id, lookupOwner)
                        ?: QueuedAttemptIdentity(id, lookupOwner, fallbackPacketId, 0L, stamp)
                },
            )
        } finally {
            synchronized(stateLock) { releaseZeroReadLocked(stamp) }
        }
    }

    /**
     * Whether [identity] was superseded before its status write could land. A zero-token capture is superseded once an
     * attempt registers for its exact row (including one that already settled), so an unrelated row sharing the
     * captured packet ID never invalidates it, and a late ACK that starts after settlement still applies while no
     * registration intervenes. A registered capture fails closed when no attempt currently owns the row or a different
     * packet ID or token owns it, so a delayed write can never overwrite another completed attempt that reused the row
     * or packet ID.
     */
    fun isAttemptSuperseded(identity: QueuedAttemptIdentity): Boolean = synchronized(stateLock) {
        val state = prunedStateLocked()
        val current = state.attemptIdentity(identity.id, identity.owner)
        if (identity.attemptToken == 0L) {
            current != null || identity.zeroRead?.isInvalidatedFor(identity.id) == true
        } else {
            current == null ||
                current.packetId != identity.packetId ||
                current.attemptToken != identity.attemptToken
        }
    }

    /**
     * Installs [owner]'s new active attempt for [id] after a claim commits, retiring the queued ownership binding and
     * clearing any pending obligations for the row in that owner. The claim accepts while [expectedRegistration],
     * captured before its DAO transition, still owns the row, or when no registration remains for the row in that owner
     * with a nonzero captured token, because the attempt's own queue exit may have retired the binding once the claim
     * committed. A newer same-storage resend or replacement claim registered while the transaction was in flight still
     * owns the row and is left untouched, so the stale claim returns null, as does a retired owner.
     */
    fun acceptClaim(
        id: PersistedPacketId,
        owner: DatabaseOwner,
        packetId: Int,
        otherQueuedRows: List<PersistedPacketId>,
        expectedRegistration: QueuedClaimRegistration,
    ): Long? = synchronized(stateLock) {
        val state = prunedStateLocked()
        if (!isOwnerLive(owner)) return@synchronized null
        if (!state.claimRegistrationAcceptedAfterCommit(id, owner, expectedRegistration)) return@synchronized null
        invalidateZeroReadsLocked(id, owner, packetId)
        val token = state.nextAttemptToken
        val retired = state.retireBindings(id, packetId, owner, otherQueuedRows)
        queuedSendState.value =
            retired.copy(
                activeClaims =
                retired.activeClaims + (ActiveClaimKey(id, owner) to ActiveQueuedClaim(owner, packetId, token)),
                nextAttemptToken = token + 1,
                pendingRecoveries =
                retired.pendingRecoveries.filterNot { (key, _) -> key.id == id && key.owner == owner },
            )
        token
    }

    /**
     * Clears the matching active claim for [id] after a direct settlement and optionally clears its pending
     * obligations. Returns false without touching a replacement claim when the token or packet identity no longer
     * matches.
     */
    fun settleClaim(
        id: PersistedPacketId,
        owner: DatabaseOwner,
        attemptPacketId: Int,
        attemptToken: Long,
        clearRecoveries: Boolean = true,
    ): Boolean = synchronized(stateLock) {
        val state = prunedStateLocked()
        val claimKey = ActiveClaimKey(id, owner)
        val active = state.activeClaims[claimKey]
        val matches =
            active != null &&
                active.owner == owner &&
                active.packetId == attemptPacketId &&
                attemptToken != 0L &&
                active.token == attemptToken
        if (!matches) {
            false
        } else {
            queuedSendState.value =
                state.copy(
                    activeClaims = state.activeClaims - claimKey,
                    pendingRecoveries =
                    if (clearRecoveries) {
                        state.pendingRecoveries.filterNot { (key, _) -> key.id == id && key.owner == owner }
                    } else {
                        state.pendingRecoveries
                    },
                )
            true
        }
    }

    /**
     * Clears only the attempt identified by [attemptPacketId] and [attemptToken], leaving a newer attempt that is
     * already registered for [id] in [owner] intact. A stale recovery completion therefore cleans its own obligation
     * without stripping a replacement claim that reused the row and packet ID.
     */
    fun clearAttemptClaimState(
        id: PersistedPacketId,
        owner: DatabaseOwner,
        attemptPacketId: Int,
        attemptToken: Long,
    ): Boolean = synchronized(stateLock) {
        val state = prunedStateLocked()
        val claimKey = ActiveClaimKey(id, owner)
        val active = state.activeClaims[claimKey]
        val matches =
            active != null &&
                active.owner == owner &&
                active.packetId == attemptPacketId &&
                attemptToken != 0L &&
                active.token == attemptToken
        queuedSendState.value =
            state.copy(
                activeClaims = if (matches) state.activeClaims - claimKey else state.activeClaims,
                pendingRecoveries =
                state.pendingRecoveries.filterNot { (key, _) ->
                    key.id == id &&
                        key.owner == owner &&
                        key.attemptPacketId == attemptPacketId &&
                        key.attemptToken == attemptToken
                },
            )
        matches
    }

    /**
     * Records a pending recovery obligation for the active claim and retires the attempt's queued ownership bindings in
     * one state transition, so a concurrent recovery cannot clear the obligation and register a binding between them.
     * Returns false when [key] no longer names the active claim, leaving a newer attempt untouched.
     */
    fun recordPendingRecovery(key: QueuedRecoveryKey, outcome: QueuedRecoveryOutcome): Boolean =
        synchronized(stateLock) {
            val state = prunedStateLocked()
            if (!isOwnerLive(key.owner) || !state.matchesActive(key)) {
                return@synchronized false
            }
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
            true
        }

    /**
     * Suspends while [id] still owes a deferred settlement to the storage identified by [ownerToken] and that storage
     * is not current, or while a recovered queued row for that storage is waiting for that storage to be current.
     * Returns true when the owning storage is current and the pending attempt can be claimed, or when recovery already
     * restored the exact row as owner-registered queued work for that storage so the sender re-enters the owner-bound
     * claim path instead of treating the absent obligation as terminal. Completed, failed, foreign, retired, currently
     * claimed, and empty rows settle without a retry.
     */
    suspend fun awaitRecoveryOwner(id: PersistedPacketId, ownerToken: String): Boolean {
        val retirementRevision = retirementSource?.storageRetirementRevision ?: flowOf(0L)
        val outcome =
            combine(queuedSendState, dbManager.currentDb, retirementRevision) { _, database, _ ->
                val state = synchronized(stateLock) { prunedStateLocked() }
                val pending =
                    state.pendingRecoveries.keys.any { key ->
                        key.id == id && key.owner.opaqueToken() == ownerToken && state.matchesActive(key)
                    }
                val queuedOwner =
                    state.packetOwners[id]?.takeIf { binding ->
                        binding.owner.opaqueToken() == ownerToken &&
                            isOwnerLive(binding.owner) &&
                            state.activeClaims[ActiveClaimKey(id, binding.owner)] == null
                    }
                when {
                    pending || queuedOwner != null ->
                        if (database.queuedOwner.opaqueToken() == ownerToken) {
                            RecoveryWait.Ready
                        } else {
                            RecoveryWait.Waiting
                        }

                    else -> RecoveryWait.Settled
                }
            }
                .first { it != RecoveryWait.Waiting }
        return outcome == RecoveryWait.Ready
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
     * Removes only [attempt]'s ownership bindings and active/pending claim state, so a newer resend that reused the
     * row, packet ID, or storage during a suspending sibling read is never cleared. A mesh packet-ID binding survives
     * when another queued row in the same storage still carries that ID, and is rebound to that row.
     */
    suspend fun retireAttemptOwnership(database: MeshtasticDatabase, attempt: QueuedAttemptIdentity) {
        val siblings = retirementSiblingsIfRetire(database.packetDao(), attempt.id, attempt.packetId) ?: return
        if (dbManager.currentDb.value === database) {
            retireAttemptOwnershipBindings(
                attempt.id,
                attempt.packetId,
                attempt.owner,
                siblings,
                attempt.attemptToken,
            )
            clearAttemptClaimState(attempt.id, attempt.owner, attempt.packetId, attempt.attemptToken)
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
        attemptToken: Long,
    ) {
        synchronized(stateLock) {
            val state = prunedStateLocked()
            queuedSendState.value = state.retireBindings(id, attemptPacketId, owner, otherQueuedRows, attemptToken)
        }
    }

    private fun QueuedSendState.retireBindings(
        id: PersistedPacketId,
        attemptPacketId: Int,
        owner: DatabaseOwner,
        otherQueuedRows: List<PersistedPacketId>,
        expectedToken: Long? = null,
    ): QueuedSendState {
        val rowBinding = packetOwners[id]
        val meshBinding = if (attemptPacketId != 0) meshPacketOwners[attemptPacketId] else null
        val rowMatches =
            rowBinding?.owner == owner &&
                rowBinding.packetId == attemptPacketId &&
                (expectedToken == null || rowBinding.token == expectedToken)
        val meshMatches =
            meshBinding != null &&
                meshBinding.owner == owner &&
                meshBinding.rowId == id &&
                (expectedToken == null || meshBinding.token == expectedToken)
        val updatedMesh =
            when {
                !meshMatches -> meshPacketOwners

                otherQueuedRows.isNotEmpty() -> {
                    val sibling = otherQueuedRows.first()
                    val siblingToken = packetOwners[sibling]?.takeIf { it.owner == owner }?.token ?: 0L
                    meshPacketOwners + (attemptPacketId to QueuedMeshOwner(owner, sibling, siblingToken))
                }

                else -> meshPacketOwners - attemptPacketId
            }
        val updatedRows = if (rowMatches) packetOwners - id else packetOwners
        return copy(packetOwners = updatedRows, meshPacketOwners = updatedMesh)
    }

    fun forgetOwnedRows(owner: DatabaseOwner, predicate: (PersistedPacketId) -> Boolean) {
        synchronized(stateLock) {
            val state = prunedStateLocked()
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
                    activeClaims =
                    state.activeClaims.filterNot { (claimKey, _) ->
                        claimKey.owner == owner && predicate(claimKey.id)
                    },
                )
        }
    }

    private sealed interface RecoveryWrite<out T> {
        data class Applied<T>(val value: T) : RecoveryWrite<T>

        data object Superseded : RecoveryWrite<Nothing>
    }

    private data class RecoveryStep(val queuedPacketId: Int?, val retirement: List<PersistedPacketId>?)

    private data class AppliedRetirement(val key: QueuedRecoveryKey, val siblings: List<PersistedPacketId>)

    private data class RecoveredQueuedRow(val key: QueuedRecoveryKey, val packetId: Int)

    private suspend fun <T> MeshtasticDatabase.fencedRecovery(
        owner: DatabaseOwner,
        block: suspend (PacketDao) -> T,
    ): RecoveryWrite<T> {
        val database = this
        return database.useWriterConnection { transactor ->
            transactor.immediateTransaction {
                if (dbManager.currentDb.value !== database || !isOwnerLive(owner)) {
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
            database.fencedRecovery(key.owner) { dao ->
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
            database.fencedRecovery(key.owner) { dao ->
                val row = dao.getPacketByPersistedId(key.id.myNodeNum, key.id.uuid)
                when {
                    row?.data?.status == MessageStatus.ENROUTE && row.packetId == key.attemptPacketId ->
                        dao.failEnroutePacket(key.id.myNodeNum, key.id.uuid, key.attemptPacketId)

                    row?.data?.status == MessageStatus.QUEUED && row.packetId == key.attemptPacketId ->
                        dao.update(row.copy(data = row.data.copy(status = MessageStatus.ERROR)))
                }
                // Both admitted transitions leave the row terminal, so a failed row is never reread or requeued.
                RecoveryStep(null, retirementSiblingsIfRetire(dao, key.id, key.attemptPacketId))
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
                    val state = prunedStateLocked()
                    if (!isOwnerLive(owner)) return@synchronized emptyMap()
                    val candidates = state.pendingRecoveries.filterKeys { it.owner == owner }
                    val valid = candidates.filterKeys { state.matchesActive(it) }
                    val staleKeys = candidates.keys - valid.keys
                    if (staleKeys.isNotEmpty()) {
                        queuedSendState.value =
                            state.copy(
                                pendingRecoveries = state.pendingRecoveries.filterKeys { key -> key !in staleKeys },
                            )
                    }
                    valid
                }
            } else {
                emptyMap<QueuedRecoveryKey, PendingQueuedRecovery>()
            }
        if (pending.isEmpty()) return
        val applied = mutableListOf<Pair<QueuedRecoveryKey, PendingQueuedRecovery>>()
        val recoveredQueuedRows = mutableListOf<RecoveredQueuedRow>()
        val retirements = mutableListOf<AppliedRetirement>()
        for ((key, pendingRecovery) in pending) {
            when (val result = applyPendingRecovery(database, key, pendingRecovery)) {
                RecoveryWrite.Superseded -> break

                is RecoveryWrite.Applied -> {
                    applied += key to pendingRecovery
                    result.value.queuedPacketId?.let { recoveredQueuedRows += RecoveredQueuedRow(key, it) }
                    result.value.retirement?.let { siblings -> retirements += AppliedRetirement(key, siblings) }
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
        recoveredQueuedRows: List<RecoveredQueuedRow>,
        retirements: List<AppliedRetirement>,
    ) {
        synchronized(stateLock) {
            if (dbManager.currentDb.value === database && isOwnerLive(owner)) {
                val state = prunedStateLocked()
                val appliedKeys =
                    applied
                        .filter { (key, recovery) -> state.pendingRecoveries[key]?.sequence == recovery.sequence }
                        .map { it.first }
                        .toSet()
                var updated = state.copy(pendingRecoveries = state.pendingRecoveries - appliedKeys)
                applied.forEach { (key, _) ->
                    if (key in appliedKeys) {
                        val claimKey = ActiveClaimKey(key.id, key.owner)
                        val active = updated.activeClaims[claimKey]
                        if (
                            active != null &&
                            active.owner == key.owner &&
                            active.packetId == key.attemptPacketId &&
                            active.token == key.attemptToken
                        ) {
                            updated = updated.copy(activeClaims = updated.activeClaims - claimKey)
                        }
                    }
                }
                retirements.forEach { retirement ->
                    if (retirement.key in appliedKeys) {
                        updated =
                            updated.retireBindings(
                                retirement.key.id,
                                retirement.key.attemptPacketId,
                                owner,
                                retirement.siblings,
                                retirement.key.attemptToken,
                            )
                    }
                }
                val recovered = recoveredQueuedRows.filter { it.key in appliedKeys }
                recovered.forEach { row -> invalidateZeroReadsLocked(row.key.id, owner, row.packetId) }
                var nextToken = updated.nextAttemptToken
                val recoveredRowOwners = recovered.associate { row ->
                    val token = nextToken++
                    row.key.id to QueuedRowOwner(owner, row.packetId, token)
                }
                val recoveredMeshOwners =
                    recovered
                        .filter { it.packetId != 0 }
                        .associate { row ->
                            val rowOwner = recoveredRowOwners.getValue(row.key.id)
                            row.packetId to QueuedMeshOwner(owner, row.key.id, rowOwner.token)
                        }
                updated =
                    updated.copy(
                        packetOwners = updated.packetOwners + recoveredRowOwners,
                        meshPacketOwners = updated.meshPacketOwners + recoveredMeshOwners,
                        nextAttemptToken = nextToken,
                    )
                queuedSendState.value = updated
            }
        }
    }
}
