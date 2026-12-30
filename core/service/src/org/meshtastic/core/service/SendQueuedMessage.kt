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
package org.meshtastic.core.service

import co.touchlab.kermit.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.meshtastic.core.repository.PersistedPacketId
import org.meshtastic.core.repository.PersistedQueuedPacket
import org.meshtastic.core.repository.QueuedClaim
import org.meshtastic.core.repository.QueuedSettlementOutcome
import org.meshtastic.core.repository.RadioController
import org.meshtastic.core.repository.RadioRequestRejectedException
import org.meshtastic.sdk.ConnectionState

/** The queue claims [SendQueuedMessage] needs from the packet store. */
interface QueuedPacketClaims {
    suspend fun claimQueuedPacket(id: PersistedPacketId, expectedOwner: String? = null): QueuedClaim

    /** Legacy lookup by mesh packet id, available only while exactly one row carries that id. */
    suspend fun claimQueuedPacketByPacketIdIfUnique(packetId: Int, expectedOwner: String? = null): QueuedClaim

    /** Enumerates current-database queued rows, registering their storage ownership for a pending claim retry. */
    suspend fun getQueuedPackets(): List<PersistedQueuedPacket>

    suspend fun rollbackEnroutePacket(claim: QueuedClaim.Claimed, refusedBeforeSend: Boolean): QueuedSettlementOutcome

    suspend fun markQueuedPacketFailed(claim: QueuedClaim.Claimed): QueuedSettlementOutcome
}

/** Sends one persisted queued message once the radio is connected, as run by the send-message background job. */
class SendQueuedMessage(private val claims: QueuedPacketClaims, private val radioController: RadioController) {

    /** A [persistedUuid] of 0 or less means a legacy job that carries only [legacyPacketId]. */
    @Suppress("ReturnCount")
    suspend fun run(
        persistedUuid: Long,
        myNodeNum: Int,
        legacyPacketId: Int,
        ownerToken: String? = null,
    ): WorkOutcome {
        val persistedId = persistedUuid.takeIf { it > 0L }?.let { PersistedPacketId(myNodeNum = myNodeNum, uuid = it) }
        val legacyId = if (persistedId == null) legacyPacketId else 0
        if (persistedId == null && legacyId == 0) return WorkOutcome.Failure
        // New work always carries its owning storage token. A null token is reserved for a legacy WorkManager job
        // persisted before tokens existed; an empty or whitespace token is new work that lost its binding and must
        // fail closed instead of falling back to an unbounded claim.
        if (ownerToken != null && ownerToken.isBlank()) return WorkOutcome.Failure

        if (radioController.connectionState.value != ConnectionState.Connected) {
            return WorkOutcome.Retry
        }

        val claim = withContext(NonCancellable) { claim(persistedId, legacyId, ownerToken) }
        // A committed claim reaches send()'s own cancellation rollback; every other outcome has nothing to restore.
        if (claim !is QueuedClaim.Claimed) currentCoroutineContext().ensureActive()
        return when (claim) {
            QueuedClaim.PendingRegistration,
            QueuedClaim.Deferred,
            -> WorkOutcome.Retry

            QueuedClaim.AlreadyHandled -> WorkOutcome.Success

            QueuedClaim.Unavailable -> WorkOutcome.Failure

            is QueuedClaim.Claimed -> send(claim)
        }
    }

    @Suppress("TooGenericExceptionCaught", "SuspendFunSwallowedCancellation")
    private suspend fun send(claim: QueuedClaim.Claimed): WorkOutcome {
        var sendStarted = false
        return try {
            currentCoroutineContext().ensureActive()
            sendStarted = true
            radioController.sendMessage(claim.packet, claim.source)
            WorkOutcome.Success
        } catch (e: RadioRequestRejectedException) {
            // A definite refusal is settled source-bounded through the claim, even if cancellation is also pending.
            if (e.permanent) {
                val settled = withContext(NonCancellable) { claims.markQueuedPacketFailed(claim) }
                currentCoroutineContext().ensureActive()
                when (settled) {
                    QueuedSettlementOutcome.Deferred -> WorkOutcome.Retry
                    QueuedSettlementOutcome.Applied -> WorkOutcome.Failure
                    QueuedSettlementOutcome.Rejected -> WorkOutcome.Success
                }
            } else {
                val settled =
                    withContext(NonCancellable) { claims.rollbackEnroutePacket(claim, refusedBeforeSend = true) }
                currentCoroutineContext().ensureActive()
                when (settled) {
                    QueuedSettlementOutcome.Applied,
                    QueuedSettlementOutcome.Deferred,
                    -> WorkOutcome.Retry

                    QueuedSettlementOutcome.Rejected -> WorkOutcome.Success
                }
            }
        } catch (e: CancellationException) {
            // Cancellation before the radio call starts is a confirmed non-admission and restores the claim
            // non-cancellably. Once the call has started, including any awaitAdmission wait, the outcome is ambiguous:
            // leave the row ENROUTE for ACK/timeout reconciliation rather than blindly retrying a send that may have
            // been admitted. Cancellation always propagates.
            if (!sendStarted) {
                withContext(NonCancellable) { claims.rollbackEnroutePacket(claim, refusedBeforeSend = true) }
            }
            throw e
        } catch (failure: Exception) {
            // The SDK may already have the packet. Reconcile by ACK or timeout instead of resending it.
            Logger.w { "Queued send for row ${claim.id.uuid} left ENROUTE after ${failure::class.simpleName}" }
            WorkOutcome.Failure
        }
    }

    private suspend fun claim(id: PersistedPacketId?, legacyPacketId: Int, ownerToken: String?): QueuedClaim {
        val initial = claimOnce(id, legacyPacketId, ownerToken)
        if (initial != QueuedClaim.PendingRegistration) return initial
        // A restored row has no registered owner yet. Enumerating queued rows registers current-storage ownership,
        // so one owner-bound reclaim per invocation can make progress instead of retrying forever against
        // PendingRegistration. Deferred and Unavailable claims are returned above and never reclaimed here.
        claims.getQueuedPackets()
        return claimOnce(id, legacyPacketId, ownerToken)
    }

    private suspend fun claimOnce(id: PersistedPacketId?, legacyPacketId: Int, ownerToken: String?): QueuedClaim =
        if (id != null) {
            claims.claimQueuedPacket(id, ownerToken)
        } else {
            claims.claimQueuedPacketByPacketIdIfUnique(legacyPacketId, ownerToken)
        }
}
