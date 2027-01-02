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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.meshtastic.core.di.CoroutineDispatchers
import org.meshtastic.core.repository.MeshWorkerManager
import org.meshtastic.core.repository.MessageQueue
import org.meshtastic.core.repository.PacketRepository
import org.meshtastic.core.repository.PersistedPacketId
import org.meshtastic.core.repository.QueuedClaim
import org.meshtastic.core.repository.QueuedSettlementOutcome
import org.meshtastic.core.repository.RadioController
import org.meshtastic.core.repository.RadioRequestRejectedException
import org.meshtastic.sdk.ConnectionState

/**
 * [MessageQueue] and [MeshWorkerManager] for hosts without a background work scheduler (desktop and web): both hand the
 * packet straight to [radioController] from this process.
 *
 * A send waits out a handshake in progress, so the queued packets `MeshConnectionManager` re-enqueues once the radio's
 * config loads go out when the handshake completes. A packet enqueued while disconnected stays QUEUED for that
 * re-enqueue on the next connect.
 */
class InProcessMessageQueue(
    private val packetRepository: PacketRepository,
    private val radioController: RadioController,
    dispatchers: CoroutineDispatchers,
) : MessageQueue,
    MeshWorkerManager {
    private val scope = CoroutineScope(SupervisorJob() + dispatchers.io)

    companion object {
        /** Total attempts for one enqueue when a definite pre-send refusal restores the row to QUEUED. */
        internal const val MAX_DEFINITIVE_REFUSAL_ATTEMPTS = 3
    }

    override suspend fun enqueue(persistedId: PersistedPacketId, ownerToken: String?) =
        enqueueSendMessage(persistedId, ownerToken)

    override fun enqueueSendMessage(persistedId: PersistedPacketId, ownerToken: String?) {
        // Every in-process send is new work: without its owning storage binding it fails closed instead of falling
        // back to an unbounded claim that could consume a colliding row in another database.
        if (ownerToken.isNullOrBlank()) {
            Logger.w { "Refusing to enqueue queued packet ${persistedId.uuid} without an owning storage binding" }
            return
        }
        scope.launch { send(persistedId, ownerToken) }
    }

    private enum class SendAttempt {
        Done,
        RefusedRestored,

        /** A definite refusal whose settlement is deferred; it still consumes the refusal bound. */
        RefusedDeferred,
        Deferred,
    }

    // A definite pre-send refusal restores its claim non-cancellably and retries within a fixed bound; a refusal whose
    // settlement is deferred still consumed that bound, so recovery cannot retry past it. A claim that only reports an
    // existing deferred settlement waits for its owning storage to become current and retries without charging the
    // bound, never treating the wake as already handled. An ambiguous send result leaves the row ENROUTE and never
    // resends.
    @Suppress("ReturnCount") // Terminates on completion, cancellation, or the bounded refusal limit.
    private suspend fun send(persistedId: PersistedPacketId, ownerToken: String) {
        if (persistedId.uuid <= 0L) return
        var attempts = 1
        while (true) {
            when (attemptSend(persistedId, ownerToken)) {
                SendAttempt.Done -> return

                SendAttempt.Deferred -> {
                    if (!packetRepository.awaitQueuedSendRecovery(persistedId, ownerToken)) return
                }

                SendAttempt.RefusedDeferred -> {
                    if (attempts >= MAX_DEFINITIVE_REFUSAL_ATTEMPTS) return
                    attempts += 1
                    if (!packetRepository.awaitQueuedSendRecovery(persistedId, ownerToken)) return
                }

                SendAttempt.RefusedRestored -> {
                    if (attempts >= MAX_DEFINITIVE_REFUSAL_ATTEMPTS) return
                    attempts += 1
                }
            }
        }
    }

    @Suppress(
        "TooGenericExceptionCaught",
        "SwallowedException",
        "SuspendFunSwallowedCancellation",
        "ReturnCount",
    )
    private suspend fun attemptSend(persistedId: PersistedPacketId, ownerToken: String): SendAttempt {
        val outcome = awaitClaim(persistedId, ownerToken) ?: return SendAttempt.Done
        // A committed claim reaches the send path's cancellation rollback; every other outcome has nothing to restore.
        if (outcome !is QueuedClaim.Claimed) currentCoroutineContext().ensureActive()
        val claim =
            when (outcome) {
                QueuedClaim.Deferred -> return SendAttempt.Deferred

                is QueuedClaim.Claimed -> outcome

                QueuedClaim.AlreadyHandled,
                QueuedClaim.PendingRegistration,
                QueuedClaim.Unavailable,
                -> return SendAttempt.Done
            }
        var sendStarted = false
        return try {
            currentCoroutineContext().ensureActive()
            sendStarted = true
            radioController.sendQueuedMessage(claim)
            SendAttempt.Done
        } catch (e: RadioRequestRejectedException) {
            // A definite refusal is settled source-bounded through the claim, even if cancellation is also pending.
            if (e.permanent) {
                val settled = withContext(NonCancellable) { packetRepository.markQueuedPacketFailed(claim) }
                currentCoroutineContext().ensureActive()
                if (settled == QueuedSettlementOutcome.Deferred) SendAttempt.RefusedDeferred else SendAttempt.Done
            } else {
                Logger.w(e) { "Send refused for packet ${claim.packet.id}, re-queuing" }
                val settled =
                    withContext(NonCancellable) {
                        packetRepository.rollbackEnroutePacket(claim, refusedBeforeSend = true)
                    }
                currentCoroutineContext().ensureActive()
                when (settled) {
                    QueuedSettlementOutcome.Applied -> SendAttempt.RefusedRestored
                    QueuedSettlementOutcome.Deferred -> SendAttempt.RefusedDeferred
                    QueuedSettlementOutcome.Rejected -> SendAttempt.Done
                }
            }
        } catch (e: CancellationException) {
            // Cancellation before the radio call starts is a confirmed non-admission and restores the claim. Once the
            // call has started, including any awaitAdmission wait, the outcome is ambiguous: leave the row ENROUTE for
            // ACK/timeout reconciliation rather than blindly retrying a send that may have been admitted.
            if (!sendStarted) {
                withContext(NonCancellable) {
                    packetRepository.rollbackEnroutePacket(claim, refusedBeforeSend = true)
                }
            }
            throw e
        } catch (_: Exception) {
            Logger.w { "Send result for packet ${claim.packet.id} is ambiguous; leaving its claim ENROUTE" }
            SendAttempt.Done
        }
    }

    private suspend fun awaitClaim(persistedId: PersistedPacketId, ownerToken: String): QueuedClaim? {
        // A handshake in progress settles one way or the other; a radio that is down leaves the packet queued.
        val connected =
            radioController.connectionState.first {
                it !is ConnectionState.Connecting && it !is ConnectionState.Configuring
            }
        currentCoroutineContext().ensureActive()
        return if (connected == ConnectionState.Connected) {
            // Keep claim acquisition non-cancellable like the background worker so a claim committed ENROUTE is
            // delivered to the cancellation rollback above instead of being lost at the caller's resume boundary.
            withContext(NonCancellable) { claimQueued(persistedId, ownerToken) }
        } else {
            null
        }
    }

    private suspend fun claimQueued(persistedId: PersistedPacketId, ownerToken: String): QueuedClaim {
        var claim = packetRepository.claimQueuedPacket(persistedId, ownerToken)
        if (claim == QueuedClaim.PendingRegistration) {
            // A restored row has no registered owner yet. Enumerating queued rows registers current-storage ownership,
            // so re-attempt the claim instead of dropping the pending send until a later reconnect.
            packetRepository.getQueuedPackets()
            claim = packetRepository.claimQueuedPacket(persistedId, ownerToken)
        }
        return claim
    }
}
