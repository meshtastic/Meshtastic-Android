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
package org.meshtastic.core.data.manager

import co.touchlab.kermit.Logger
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okio.ByteString
import org.meshtastic.core.common.di.ServiceScope
import org.meshtastic.core.common.util.handledLaunch
import org.meshtastic.core.common.util.nowMillis
import org.meshtastic.core.database.DatabaseProvider
import org.meshtastic.core.database.MeshtasticDatabase
import org.meshtastic.core.model.DataPacket
import org.meshtastic.core.model.DatabaseSource
import org.meshtastic.core.model.LocalSendError
import org.meshtastic.core.model.MessageStatus
import org.meshtastic.core.model.NodeAddress
import org.meshtastic.core.model.util.isWithinSizeLimit
import org.meshtastic.core.repository.ConnectionStateProvider
import org.meshtastic.core.repository.NodeManager
import org.meshtastic.core.repository.OutgoingQueueStatusResult
import org.meshtastic.core.repository.OutgoingReactionQueueStatusResult
import org.meshtastic.core.repository.PacketHandler
import org.meshtastic.core.repository.PacketRepository
import org.meshtastic.core.repository.PersistedPacketId
import org.meshtastic.core.repository.PersistedReactionId
import org.meshtastic.core.repository.QueuedClaim
import org.meshtastic.core.repository.QueuedSendAttempt
import org.meshtastic.core.repository.RadioInterfaceService
import org.meshtastic.core.repository.RadioRequestRejectedException
import org.meshtastic.core.repository.RadioSessionContext
import org.meshtastic.proto.Constants
import org.meshtastic.proto.Data
import org.meshtastic.proto.MeshPacket
import org.meshtastic.proto.PortNum
import org.meshtastic.proto.Routing
import org.meshtastic.sdk.ConnectionState
import org.meshtastic.sdk.PacedMessageHandle
import org.meshtastic.sdk.QueueReceipt
import org.meshtastic.sdk.RadioClient
import org.meshtastic.sdk.SendFailure
import org.meshtastic.sdk.SendOutcome
import org.meshtastic.sdk.SendState
import kotlin.random.Random
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

@Suppress("TooManyFunctions")
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class PacketHandlerImpl(
    private val packetRepository: Lazy<PacketRepository>,
    private val databaseProvider: DatabaseProvider,
    private val radioInterfaceService: RadioInterfaceService,
    private val connectionStateProvider: ConnectionStateProvider,
    private val nodeManager: NodeManager,
    private val scope: ServiceScope,
) : PacketHandler {

    companion object {
        /** How long a status waits for its row, which the sender writes after queueing and a busy database delays. */
        private val PERSISTED_STATUS_WAIT = 30.seconds
        internal val PERSISTED_STATUS_RETRY_DELAY = 100.milliseconds

        /**
         * Grace period after which a sent packet still [MessageStatus.ENROUTE] is stamped [Routing.Error.TIMEOUT]
         * (retryable) instead of showing as sending forever. Generous — well past the radio's retransmit window — and
         * matches iOS's sendAckTimeout so both apps time out alike.
         */
        internal val SEND_ACK_TIMEOUT = 5.minutes

        /**
         * Minimum re-arm delay on reconnect: the firmware's phone-queue backlog may still deliver the missing ACK/NAK
         * just after the config handshake, so give it a moment before stamping a timeout.
         */
        internal val REARM_GRACE = 30.seconds

        /** Pause before a re-arm pass superseded mid-read restarts, so publication churn cannot spin the pass. */
        internal val REARM_RESTART_PAUSE = 100.milliseconds

        /** Firmware's `HOP_RELIABLE`, used when the radio's LoRa config sets no hop limit. */
        private const val DEFAULT_HOP_LIMIT = 3
    }

    private fun activeClient(): RadioClient? =
        radioInterfaceService.activeSession.value?.let(radioInterfaceService::clientForSession)

    // With no client the ID names no wire packet, so any non-zero value serves.
    override fun generatePacketId(): Int = activeClient()?.nextPacketId()?.raw ?: Random.nextInt(1, Int.MAX_VALUE)

    private enum class StatusPersistence {
        DATA_PACKET,
        REACTION,
    }

    private data class PacketStatusTarget(val packet: MeshPacket, val persistence: StatusPersistence)

    private sealed interface PersistedStatusTarget {
        data class DataPacket(val id: PersistedPacketId) : PersistedStatusTarget

        data class Reaction(val id: PersistedReactionId) : PersistedStatusTarget
    }

    private sealed interface SendAdmission {
        data object Admitted : SendAdmission

        data object Refused : SendAdmission

        data class Ambiguous(
            val attempt: AttemptCapture? = null,
            val detail: String? = null,
            val cause: Throwable? = null,
        ) : SendAdmission
    }

    private data class AdmissionGate(val session: RadioSessionContext, val database: MeshtasticDatabase)

    private data class AttemptCapture(
        val session: RadioSessionContext,
        val database: MeshtasticDatabase,
        val target: PersistedStatusTarget.DataPacket? = null,
        val attemptToken: Long? = null,
        /** Present only for a queued claim: fences its SDK projection to the original claim attempt. */
        val queuedAttempt: QueuedSendAttempt? = null,
    )

    private sealed interface QueueStatusProjection {
        data class Applied(val target: PersistedStatusTarget) : QueueStatusProjection

        data object Stale : QueueStatusProjection

        data object Unresolved : QueueStatusProjection
    }

    private sealed interface Submission {
        data class Started(val handle: PacedMessageHandle) : Submission

        data class Ambiguous(val cause: Throwable? = null) : Submission

        data object Refused : Submission
    }

    private data class TimeoutKey(
        val storageIdentity: String,
        val target: PersistedStatusTarget,
        val packetId: Int,
        val attemptToken: Long?,
    )

    private data class StorageTarget(val storageIdentity: String, val target: PersistedStatusTarget)

    private val timeoutMutex = Mutex()
    private val sendAckTimeoutJobs = mutableMapOf<TimeoutKey, Job>()

    // A resend keeps the row's original timestamp, so the re-arm deadline counts from the latest attempt instead.
    private val attemptSentAt = mutableMapOf<StorageTarget, Long>()

    private fun rejectPermanentData(p: DataPacket, reason: String): Nothing {
        p.status = MessageStatus.ERROR
        throw RadioRequestRejectedException(reason, permanent = true)
    }

    override suspend fun sendData(p: DataPacket, admittedSource: DatabaseSource?) {
        sendDataPacket(p, admittedSource, queuedClaim = null)
    }

    override suspend fun sendQueuedData(claim: QueuedClaim.Claimed) {
        if (claim.source == null || claim.attemptToken == 0L || claim.packet.id == 0) {
            claim.packet.status = MessageStatus.ERROR
            throw RadioRequestRejectedException("Queued send claim")
        }
        sendDataPacket(claim.packet, claim.source, queuedClaim = claim)
    }

    @Suppress("ThrowsCount") // Each branch names its distinct admission failure with one throw.
    private suspend fun sendDataPacket(
        p: DataPacket,
        admittedSource: DatabaseSource?,
        queuedClaim: QueuedClaim.Claimed?,
    ) {
        if (queuedClaim == null && p.id == 0) p.id = generatePacketId()
        if (p.dataType == 0) rejectPermanentData(p, "Port numbers must be non-zero!")
        val data =
            Data.Builder()
                .also { wb ->
                    wb.portnum = PortNum.fromValue(p.dataType) ?: PortNum.UNKNOWN_APP
                    wb.payload = p.bytes ?: ByteString.EMPTY
                    wb.reply_id = p.replyId ?: 0
                    wb.emoji = p.emoji
                }
                .build()
        if (!Data.ADAPTER.isWithinSizeLimit(data, Constants.DATA_PAYLOAD_LEN.value)) {
            rejectPermanentData(p, "Message too long: ${Data.ADAPTER.encodedSize(data)} bytes")
        }
        val previousStatus = p.status
        p.status = MessageStatus.QUEUED
        val packet =
            try {
                meshPacketFor(p, data)
            } catch (e: IllegalArgumentException) {
                rejectPermanentData(p, e.message ?: "Unknown destination node")
            }
        if (packet == null) {
            p.status = MessageStatus.ERROR
            // Persistence owners treat a normal return as successful admission; throw so they can requeue or fail it.
            throw RadioRequestRejectedException("Data packet")
        }
        try {
            val admission =
                if (queuedClaim != null) {
                    sendQueuedForAdmission(packet, queuedClaim)
                } else {
                    sendForAdmission(packet, admittedSource, p)
                }
            when (admission) {
                SendAdmission.Admitted -> p.time = nowMillis

                SendAdmission.Refused -> {
                    p.status = MessageStatus.ERROR
                    // Persistence owners treat a normal return as successful admission; throw so they can requeue or
                    // fail.
                    throw RadioRequestRejectedException("Data packet")
                }

                is SendAdmission.Ambiguous -> {
                    // A duplicate in-flight ID or unknown SDK failure may already own this packet on the radio. Keep
                    // the caller's pending state and throw a generic failure so existing ambiguous result paths
                    // reconcile it instead of treating it as a definite pre-admission refusal to roll back and retry.
                    p.status = previousStatus
                    withContext(NonCancellable) {
                        if (queuedClaim == null || isQueuedClaimCurrent(queuedClaim)) {
                            armAmbiguousTimeout(admission.attempt, packet.id)
                        }
                    }
                    currentCoroutineContext().ensureActive()
                    val detail = admission.detail?.let { " ($it)" }.orEmpty()
                    throw IllegalStateException("Data packet admission is ambiguous$detail", admission.cause)
                }
            }
        } catch (e: CancellationException) {
            p.status = previousStatus
            throw e
        }
    }

    /** The wire form of [p] under its persisted ID, which the SDK's paced send takes as a built [MeshPacket]. */
    private fun meshPacketFor(p: DataPacket, data: Data): MeshPacket? {
        val client = activeClient() ?: return null
        val to = resolveNodeNum(NodeAddress.fromString(p.to))
        val pki = p.channel == NodeAddress.PKC_CHANNEL_INDEX
        // Firmware raises a zero hop limit only on a want_ack packet, so a zero would go out unrelayed.
        val hopLimit =
            p.hopLimit.takeIf { it > 0 }
                ?: client.configBundle.value?.configs?.firstNotNullOfOrNull { it.lora }?.hop_limit?.takeIf { it > 0 }
                ?: DEFAULT_HOP_LIMIT
        return MeshPacket.Builder()
            .also { wb ->
                // The stored row's sender is our node; queue receipts find it by from, to and ID.
                wb.from = nodeManager.myNodeNum.value ?: 0
                wb.to = to
                wb.id = p.id
                wb.want_ack = p.wantAck
                wb.hop_limit = hopLimit
                wb.channel = if (pki) 0 else p.channel
                if (pki) {
                    wb.pki_encrypted = true
                    wb.public_key = publicKeyOf(to)
                }
                wb.decoded = data
            }
            .build()
    }

    /** The key [Node.hasPKC][org.meshtastic.core.model.Node.hasPKC] reads: the stored key, else the user's. */
    private fun publicKeyOf(nodeNum: Int): ByteString {
        val node = nodeManager.nodeDBbyNodeNum[nodeNum]
        val key = node?.let { it.publicKey ?: it.user.public_key } ?: ByteString.EMPTY
        if (key.size == 0) Logger.w { "No public key for node ${nodeNum.toUInt()}, PKI encryption will fail" }
        return key
    }

    private fun resolveNodeNum(address: NodeAddress): Int = when (address) {
        NodeAddress.Broadcast -> NodeAddress.NODENUM_BROADCAST

        NodeAddress.Local -> nodeManager.myNodeNum.value ?: 0

        is NodeAddress.ByNum -> address.num

        is NodeAddress.ById ->
            nodeManager.getNodeById(address.id)?.num
                ?: throw IllegalArgumentException("Unknown node ID ${address.id}")
    }

    /** Queues [packet] and returns whether the SDK admitted it; a duplicate ID still in flight is refused. */
    internal suspend fun sendToRadio(packet: MeshPacket, admittedSource: DatabaseSource? = null): Boolean =
        sendForAdmission(packet, admittedSource) == SendAdmission.Admitted

    @Suppress("ReturnCount", "TooGenericExceptionCaught") // Submission and admission failures stay ambiguous.
    private suspend fun sendForAdmission(
        packet: MeshPacket,
        admittedSource: DatabaseSource?,
        data: DataPacket? = null,
    ): SendAdmission {
        if (packet.id == 0) return SendAdmission.Refused
        val gate = admissionGate(admittedSource) ?: return SendAdmission.Refused
        var attempt: AttemptCapture? = null
        return try {
            if (data != null && data.status == MessageStatus.QUEUED && packet.isPersistedData()) {
                // A persisted data packet bound to a database source is a queued-row send and must arrive through
                // sendQueuedData with its original claim; without that immutable identity it cannot be validated, so
                // refuse rather than falling back to an unverified row lookup.
                if (admittedSource != null) return SendAdmission.Refused
                // A direct unbound data send resolves a best-effort timeout identity; no claim token is captured.
                val resolved = withContext(NonCancellable) { resolveAttempt(gate, packet, data) }
                attempt = resolved
                if (!isGateCurrent(gate, null)) return SendAdmission.Refused
                currentCoroutineContext().ensureActive()
            } else if (!isGateCurrent(gate, admittedSource)) {
                return SendAdmission.Refused
            }
            when (val outcome = submit(packet, gate, attempt)) {
                is Submission.Started -> awaitPacedAdmission(packet, outcome.handle, attempt)
                Submission.Refused -> SendAdmission.Refused
                is Submission.Ambiguous -> SendAdmission.Ambiguous(attempt, cause = outcome.cause)
            }
        } catch (e: CancellationException) {
            withContext(NonCancellable) { armAmbiguousTimeout(attempt, packet.id) }
            throw e
        } catch (e: Exception) {
            Logger.w(e) { "SDK send submission failed for packet ${packet.id.toUInt()}" }
            SendAdmission.Ambiguous(attempt, cause = e)
        }
    }

    @Suppress("ReturnCount", "TooGenericExceptionCaught") // Submission and admission failures stay ambiguous.
    private suspend fun sendQueuedForAdmission(packet: MeshPacket, claim: QueuedClaim.Claimed): SendAdmission {
        val source = claim.source ?: return SendAdmission.Refused
        if (packet.id != claim.packet.id || claim.attemptToken == 0L) return SendAdmission.Refused
        val gate = admissionGate(source) ?: return SendAdmission.Refused
        // Capture the original claim's immutable identity directly: re-resolving the row or reading whatever claim
        // now owns it could retarget this attempt onto a replacement claim after a suspension.
        val attempt =
            AttemptCapture(
                session = gate.session,
                database = gate.database,
                target = PersistedStatusTarget.DataPacket(claim.id),
                attemptToken = claim.attemptToken,
                queuedAttempt = QueuedSendAttempt(claim.id, packet.id, claim.attemptToken),
            )
        val context = currentCoroutineContext()
        return try {
            // Validation and the synchronous SDK submit share the pool's admission lock, so a requeue, reclaim, or
            // settlement cannot retire the claim between the final check and the submit. The lock is released before
            // admission waiting or result projection.
            val submission =
                withCurrentQueuedClaimOrNull(claim) {
                    if (!isGateCurrent(gate, source)) return@withCurrentQueuedClaimOrNull Submission.Refused
                    context.ensureActive()
                    submitPaced(packet, gate)
                } ?: return SendAdmission.Refused
            when (submission) {
                is Submission.Started -> {
                    launchProjection(gate, packet, submission.handle, attempt)
                    awaitPacedAdmission(packet, submission.handle, attempt)
                }

                Submission.Refused -> SendAdmission.Refused

                is Submission.Ambiguous -> SendAdmission.Ambiguous(attempt, cause = submission.cause)
            }
        } catch (e: CancellationException) {
            withContext(NonCancellable) {
                // Only a still-current claim still owns the row's pending send; a replaced claim must not arm even a
                // token-fenced timer for its successor.
                if (isQueuedClaimCurrent(claim)) armAmbiguousTimeout(attempt, packet.id)
            }
            throw e
        } catch (e: Exception) {
            Logger.w(e) { "SDK send submission failed for packet ${packet.id.toUInt()}" }
            SendAdmission.Ambiguous(attempt, cause = e)
        }
    }

    // A failed resolution drops the timeout capture for a direct unbound send; queued claims carry their timeout
    // identity with the claim instead of resolving it from the row.
    @Suppress("ReturnCount", "TooGenericExceptionCaught", "SuspendFunSwallowedCancellation")
    private suspend fun resolveAttempt(gate: AdmissionGate, packet: MeshPacket, data: DataPacket): AttemptCapture? {
        val resolved =
            try {
                packetRepository.value.resolveOutgoingPacket(packet)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Logger.w(e) { "Unable to resolve queued packet ${packet.id.toUInt()} for timeout" }
                return null
            }
        if (!isResolutionCurrent(gate)) return null
        if (resolved != null) {
            val token = activeAttemptToken(resolved.id, gate.database)
            if (!isResolutionCurrent(gate)) return null
            return AttemptCapture(
                gate.session,
                gate.database,
                target = PersistedStatusTarget.DataPacket(resolved.id),
                attemptToken = token,
            )
        }
        val candidates =
            try {
                packetRepository.value.getEnroutePackets()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Logger.w(e) { "Unable to read enroute packets for ${packet.id.toUInt()}" }
                return null
            }
        if (!isResolutionCurrent(gate)) return null
        val match =
            candidates.singleOrNull { candidate ->
                candidate.attemptToken != 0L &&
                    candidate.packet.id == packet.id &&
                    candidate.packet.copy(status = data.status) == data
            } ?: return null
        return AttemptCapture(
            gate.session,
            gate.database,
            target = PersistedStatusTarget.DataPacket(match.id),
            attemptToken = match.attemptToken,
        )
    }

    @Suppress("TooGenericExceptionCaught", "SuspendFunSwallowedCancellation")
    private suspend fun isQueuedClaimCurrent(claim: QueuedClaim.Claimed): Boolean = try {
        packetRepository.value.isCurrentQueuedClaim(claim)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Logger.w(e) { "Unable to validate queued claim for packet ${claim.packet.id.toUInt()}" }
        false
    }

    @Suppress("TooGenericExceptionCaught", "SuspendFunSwallowedCancellation")
    private suspend fun <T : Any> withCurrentQueuedClaimOrNull(claim: QueuedClaim.Claimed, block: () -> T): T? = try {
        packetRepository.value.withCurrentQueuedClaim(claim, block)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Logger.w(e) { "Unable to validate queued claim for packet ${claim.packet.id.toUInt()}" }
        null
    }

    private fun isResolutionCurrent(gate: AdmissionGate): Boolean =
        databaseProvider.currentDb.value === gate.database && radioInterfaceService.activeSession.value == gate.session

    @Suppress("ReturnCount", "TooGenericExceptionCaught", "SuspendFunSwallowedCancellation")
    private suspend fun activeAttemptToken(id: PersistedPacketId, database: MeshtasticDatabase): Long? {
        if (databaseProvider.currentDb.value !== database) return null
        val token =
            try {
                packetRepository.value.getActiveAttemptToken(id)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Logger.w(e) { "Unable to read attempt token for packet ${id.uuid}" }
                return null
            }
        return token?.takeIf { it != 0L && databaseProvider.currentDb.value === database }
    }

    private suspend fun armAmbiguousTimeout(attempt: AttemptCapture?, packetId: Int) {
        val target = attempt?.target ?: return
        scheduleSendAckTimeout(
            attempt.session,
            attempt.database,
            target,
            packetId,
            SEND_ACK_TIMEOUT,
            attempt.attemptToken,
            replaceExisting = false,
        )
    }

    @Suppress("TooGenericExceptionCaught", "SuspendFunSwallowedCancellation")
    private suspend fun awaitPacedAdmission(
        packet: MeshPacket,
        handle: PacedMessageHandle,
        attempt: AttemptCapture?,
    ): SendAdmission {
        val admitted =
            try {
                handle.awaitAdmission()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Logger.w(e) { "SDK admission failed for packet ${packet.id.toUInt()}" }
                return SendAdmission.Ambiguous(attempt, cause = e)
            }
        return when {
            admitted -> SendAdmission.Admitted

            else -> {
                val reason = (handle.message.state.value as? SendState.Failed)?.reason
                when (reason) {
                    SendFailure.Disconnected,
                    SendFailure.QueueFull,
                    -> SendAdmission.Refused

                    SendFailure.IdCollision -> SendAdmission.Ambiguous(attempt, detail = "IdCollision")

                    else -> SendAdmission.Ambiguous(attempt, detail = reason?.toString())
                }
            }
        }
    }

    private fun isSelected(database: MeshtasticDatabase): Boolean = databaseProvider.currentDb.value === database

    private fun mayWrite(session: RadioSessionContext, database: MeshtasticDatabase): Boolean =
        radioInterfaceService.isSessionActive(session) || isSelected(database)

    private fun MeshPacket.isPersistedData(): Boolean = statusPersistence() == StatusPersistence.DATA_PACKET

    private fun admissionGate(admittedSource: DatabaseSource?): AdmissionGate? =
        radioInterfaceService.activeSession.value?.let { session ->
            // The session is read before the database so an admitted replacement session can only be paired with the
            // database published for it; a bound send then refuses when that database no longer carries the token the
            // caller acted under. sendPaced re-checks that session's admission at the submit itself.
            val database = databaseProvider.currentDb.value
            if (
                scope.isActive &&
                (admittedSource == null || database.source == admittedSource) &&
                connectionStateProvider.connectionState.value == ConnectionState.Connected
            ) {
                AdmissionGate(session, database)
            } else {
                null
            }
        }

    @Suppress("ComplexCondition") // Session, database, source, connectivity and scope must all still own the send.
    private fun isGateCurrent(gate: AdmissionGate, admittedSource: DatabaseSource?): Boolean =
        scope.isActive &&
            radioInterfaceService.activeSession.value == gate.session &&
            databaseProvider.currentDb.value === gate.database &&
            (admittedSource == null || gate.database.source == admittedSource) &&
            connectionStateProvider.connectionState.value == ConnectionState.Connected

    @Suppress("TooGenericExceptionCaught") // An SDK submission failure is ambiguous, never a definite refusal.
    private fun submitPaced(packet: MeshPacket, gate: AdmissionGate): Submission =
        try {
            val sent = radioInterfaceService.sendPaced(gate.session, packet)
            when (sent) {
                null ->
                    if (radioInterfaceService.isSessionActive(gate.session)) {
                        // A null with the session still active came from a swallowed handoff failure and stays
                        // ambiguous.
                        Submission.Ambiguous()
                    } else {
                        // A lost session before handoff is a definite refusal.
                        Submission.Refused
                    }

                else -> Submission.Started(sent)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Logger.w(e) { "SDK send submission failed for packet ${packet.id.toUInt()}" }
            Submission.Ambiguous(cause = e)
        }

    private fun launchProjection(
        gate: AdmissionGate,
        packet: MeshPacket,
        handle: PacedMessageHandle,
        attempt: AttemptCapture?,
    ) {
        scope.handledLaunch { projectSend(gate.session, gate.database, packet, handle, attempt) }
    }

    private fun submit(packet: MeshPacket, gate: AdmissionGate, attempt: AttemptCapture?): Submission =
        when (val outcome = submitPaced(packet, gate)) {
            is Submission.Started -> {
                launchProjection(gate, packet, outcome.handle, attempt)
                outcome
            }

            else -> outcome
        }

    @Suppress("ReturnCount")
    private suspend fun projectSend(
        session: RadioSessionContext,
        database: MeshtasticDatabase,
        packet: MeshPacket,
        handle: PacedMessageHandle,
        attempt: AttemptCapture?,
    ) {
        if (!handle.awaitAdmission()) return
        if (!handle.awaitDispatch()) {
            projectStatus(
                session,
                database,
                packet,
                MessageStatus.ERROR,
                handle.failureCause(LocalSendError.NOT_SENT),
                attempt,
            )
            return
        }
        val target = projectStatus(session, database, packet, MessageStatus.ENROUTE, attempt = attempt)
        val attemptToken = target?.let { attemptTokenFor(it, attempt) }
        target?.let { recordAttempt(database, it) }

        val receipt = handle.awaitQueueReceipt()
        when (receipt) {
            QueueReceipt.Rejected -> {
                val cause = handle.failureCause(LocalSendError.RADIO_REJECTED)
                projectStatus(session, database, packet, MessageStatus.ERROR, cause, attempt)
                return
            }

            QueueReceipt.LocalDelivery -> {
                projectStatus(session, database, packet, MessageStatus.DELIVERED, attempt = attempt)
                return
            }

            QueueReceipt.NotDispatched -> return

            QueueReceipt.Accepted,
            QueueReceipt.Unconfirmed,
            -> Unit
        }
        settleAfterSend(session, database, packet, handle, receipt, target, attemptToken, attempt)
    }

    // The SDK ends the ACK wait at SEND_ACK_TIMEOUT; routing NAKs and ACKs settle the row elsewhere.
    private suspend fun settleAfterSend(
        session: RadioSessionContext,
        database: MeshtasticDatabase,
        packet: MeshPacket,
        handle: PacedMessageHandle,
        receipt: QueueReceipt,
        target: PersistedStatusTarget?,
        attemptToken: Long?,
        attempt: AttemptCapture?,
    ) {
        when (val reason = (handle.message.await() as? SendOutcome.Failure)?.reason) {
            SendFailure.AckTimeout ->
                target?.let {
                    scheduleSendAckTimeout(session, database, it, packet.id, Duration.ZERO, attemptToken)
                }

            SendFailure.Disconnected ->
                if (receipt == QueueReceipt.Unconfirmed) {
                    projectStatus(
                        session,
                        database,
                        packet,
                        MessageStatus.ERROR,
                        LocalSendError.CONNECTION_LOST,
                        attempt,
                    )
                } else {
                    target?.let {
                        scheduleSendAckTimeout(session, database, it, packet.id, attemptToken = attemptToken)
                    }
                }

            is SendFailure.QueueRejected ->
                projectStatus(
                    session,
                    database,
                    packet,
                    MessageStatus.ERROR,
                    reason.storedRoutingError(),
                    attempt,
                )

            else -> Unit
        }
    }

    /** The `routing_error` stored for a send that failed before the mesh, so the UI can name its cause. */
    private suspend fun PacedMessageHandle.failureCause(fallback: Int): Int =
        when (val reason = (message.await() as? SendOutcome.Failure)?.reason) {
            is SendFailure.QueueRejected -> reason.storedRoutingError()

            SendFailure.Disconnected,
            SendFailure.HandshakeFailed,
            -> LocalSendError.CONNECTION_LOST

            else -> fallback
        }

    private fun SendFailure.QueueRejected.storedRoutingError(): Int =
        routingError?.value ?: LocalSendError.RADIO_REJECTED

    private suspend fun projectStatus(
        session: RadioSessionContext,
        database: MeshtasticDatabase,
        packet: MeshPacket,
        status: MessageStatus,
        routingError: Int? = null,
        attempt: AttemptCapture? = null,
    ): PersistedStatusTarget? {
        val persistence = packet.statusPersistence() ?: return null
        val target = PacketStatusTarget(packet, persistence)
        val expectedAttempt =
            attempt?.queuedAttempt?.takeIf { attempt.target == PersistedStatusTarget.DataPacket(it.id) }
        val source = database.source
        return withTimeoutOrNull(PERSISTED_STATUS_WAIT) {
            var applied: PersistedStatusTarget? = null
            var settled = false
            while (!settled && mayWrite(session, database) && applied == null) {
                when (val projection = applyQueueStatus(source, target, status, routingError, expectedAttempt)) {
                    is QueueStatusProjection.Applied -> {
                        applied = projection.target
                        settled = true
                    }

                    QueueStatusProjection.Stale -> settled = true

                    QueueStatusProjection.Unresolved -> delay(PERSISTED_STATUS_RETRY_DELAY)
                }
            }
            applied
        }
    }

    override fun rearmSendAckTimeouts() {
        val session = radioInterfaceService.activeSession.value ?: return
        radioInterfaceService.launchSessionWork(scope, session) { armEnrouteAckTimeouts(session) }
    }

    /**
     * Arms the selected storage's ENROUTE rows. The repository admits each enumeration against whatever database is
     * published while the read runs, so the rows a pass holds pair with the database captured before it only when the
     * publication never moved across both reads. Capture the database and its revision up front and arm rows only when
     * both still hold after the reads: a replacement admitted mid-read must not have its rows armed with the previous
     * storage's source, because that timer's write is rejected at expiry and the row stays ENROUTE until the next
     * re-arm. A superseded pass restarts against the publication current then — even when the publication visited
     * another storage and came back, which the revision covers — and the restart pause keeps a publication storm from
     * spinning while session teardown still cancels the work promptly.
     */
    private suspend fun armEnrouteAckTimeouts(session: RadioSessionContext) {
        while (currentCoroutineContext().isActive) {
            val database = databaseProvider.currentDb.value
            val revision = databaseProvider.currentDbRevision.value
            val packets = packetRepository.value.getEnroutePackets()
            val reactions = packetRepository.value.getEnrouteReactions()
            val superseded =
                databaseProvider.currentDb.value !== database || databaseProvider.currentDbRevision.value != revision
            if (superseded) {
                delay(REARM_RESTART_PAUSE)
                continue
            }
            packets.forEach { persisted ->
                val target = PersistedStatusTarget.DataPacket(persisted.id)
                scheduleSendAckTimeout(
                    session,
                    database,
                    target,
                    persisted.packet.id,
                    rearmDelay(database, target, persisted.packet.time),
                    persisted.attemptToken,
                )
            }
            reactions.forEach { persisted ->
                val target = PersistedStatusTarget.Reaction(persisted.id)
                scheduleSendAckTimeout(
                    session,
                    database,
                    target,
                    persisted.reaction.packetId,
                    rearmDelay(database, target, persisted.reaction.timestamp),
                )
            }
            return
        }
    }

    private suspend fun attemptTokenFor(target: PersistedStatusTarget, attempt: AttemptCapture?): Long? =
        if (attempt?.target == target) {
            attempt.attemptToken
        } else {
            when (target) {
                is PersistedStatusTarget.DataPacket -> packetRepository.value.getActiveAttemptToken(target.id)
                is PersistedStatusTarget.Reaction -> null
            }
        }

    private suspend fun recordAttempt(database: MeshtasticDatabase, target: PersistedStatusTarget) {
        val now = nowMillis
        val key = StorageTarget(database.storageIdentity, target)
        timeoutMutex.withLock {
            attemptSentAt.values.removeAll { now - it >= SEND_ACK_TIMEOUT.inWholeMilliseconds }
            attemptSentAt[key] = now
        }
    }

    private suspend fun rearmDelay(
        database: MeshtasticDatabase,
        target: PersistedStatusTarget,
        rowTime: Long,
    ): Duration {
        val key = StorageTarget(database.storageIdentity, target)
        val sentAt = timeoutMutex.withLock { maxOf(rowTime, attemptSentAt[key] ?: rowTime) }
        val remaining = sentAt + SEND_ACK_TIMEOUT.inWholeMilliseconds - nowMillis
        return remaining.milliseconds.coerceAtLeast(REARM_GRACE)
    }

    // Pre-check: a timer writes while its armed storage is still published (including after disconnect and a
    // same-storage pool reopen), or while a claimed attempt's captured session is active. Tokenless timers skip when
    // the armed storage is no longer published, so a colliding unclaimed row in a replacement storage is not targeted.
    // The timeout write itself rechecks the admitted database's source against the armed source inside withDb, because
    // a switch can land after this snapshot is read.
    private fun currentDbHasArmedStorage(database: MeshtasticDatabase): Boolean =
        databaseProvider.currentDb.value.storageIdentity == database.storageIdentity

    /**
     * A send whose routing ACK/NAK never reaches the app (typically because it was disconnected when the radio's
     * response arrived) would stay ENROUTE — "Sending…" — forever. Stamp it as a retryable timeout instead; a late ACK
     * still upgrades it via handleAckNak.
     *
     * Timers survive disconnects and pool reopens. One fires while [database]'s backing storage is still published, or
     * while [session] is still active for a claimed attempt; reconnecting re-arms the selected database's rows. A retry
     * keeps the row but sends under a new packet ID, so the timer writes only while the row still carries [packetId].
     * Both timeout writes carry [database]'s source as the armed source, and the repository applies them only against
     * an admitted database over the same backing storage incarnation: a pool reopen over the same stored database
     * (wedge recovery, association merge) keeps the write alive, while a replacement or restored storage rejects it
     * even when the switch lands after the timer's pre-check. Claim attempt fencing still rejects a stale token within
     * that storage.
     */
    private suspend fun scheduleSendAckTimeout(
        session: RadioSessionContext,
        database: MeshtasticDatabase,
        target: PersistedStatusTarget,
        packetId: Int,
        delayFor: Duration = SEND_ACK_TIMEOUT,
        attemptToken: Long? = null,
        replaceExisting: Boolean = true,
    ) {
        val armedSource = database.source
        val key =
            TimeoutKey(
                storageIdentity = database.storageIdentity,
                target = target,
                packetId = packetId,
                attemptToken = attemptToken?.takeIf { it != 0L },
            )
        val job = timeoutMutex.withLock {
            val existing = sendAckTimeoutJobs[key]
            if (!replaceExisting && existing != null && !existing.isCompleted) {
                return@withLock null
            }
            existing?.cancel()
            sendAckTimeoutJobs.values.removeAll { it.isCompleted }
            val created =
                scope.handledLaunch(start = CoroutineStart.LAZY) {
                    try {
                        delay(delayFor)
                        // Any settlement that lands before the conditional transaction wins. Timeout writes carry
                        // the armed storage's source so the repository rejects a database switch that lands after
                        // this pre-check.
                        if (
                            currentDbHasArmedStorage(database) ||
                            (key.attemptToken != null && mayWrite(session, database))
                        ) {
                            when (target) {
                                is PersistedStatusTarget.DataPacket ->
                                    packetRepository.value.timeOutEnroutePacket(
                                        target.id,
                                        packetId,
                                        Routing.Error.TIMEOUT.value,
                                        armedSource,
                                        key.attemptToken,
                                    )

                                is PersistedStatusTarget.Reaction ->
                                    packetRepository.value.timeOutEnrouteReaction(
                                        target.id,
                                        packetId,
                                        Routing.Error.TIMEOUT.value,
                                        armedSource,
                                    )
                            }
                        }
                    } finally {
                        val finished = currentCoroutineContext()[Job]
                        withContext(NonCancellable) {
                            timeoutMutex.withLock {
                                if (sendAckTimeoutJobs[key] === finished) sendAckTimeoutJobs.remove(key)
                            }
                        }
                    }
                }
            sendAckTimeoutJobs[key] = created
            created
        }
        job?.start()
    }

    private suspend fun applyQueueStatus(
        source: DatabaseSource,
        target: PacketStatusTarget,
        status: MessageStatus,
        routingError: Int?,
        expectedAttempt: QueuedSendAttempt?,
    ): QueueStatusProjection = when (target.persistence) {
        StatusPersistence.DATA_PACKET ->
            when (
                val result =
                    packetRepository.value.applyOutgoingQueueStatus(
                        target.packet,
                        status,
                        source,
                        routingError,
                        expectedAttempt,
                    )
            ) {
                is OutgoingQueueStatusResult.Resolved ->
                    QueueStatusProjection.Applied(PersistedStatusTarget.DataPacket(result.packet.id))

                OutgoingQueueStatusResult.StaleAttempt,
                OutgoingQueueStatusResult.ForeignStorage,
                -> QueueStatusProjection.Stale

                OutgoingQueueStatusResult.Unresolved -> QueueStatusProjection.Unresolved
            }

        StatusPersistence.REACTION ->
            when (
                val result =
                    packetRepository.value.applyOutgoingReactionQueueStatus(
                        target.packet.id,
                        status,
                        source,
                        routingError,
                    )
            ) {
                is OutgoingReactionQueueStatusResult.Resolved ->
                    QueueStatusProjection.Applied(PersistedStatusTarget.Reaction(result.reaction.id))

                OutgoingReactionQueueStatusResult.ForeignStorage -> QueueStatusProjection.Stale

                OutgoingReactionQueueStatusResult.Unresolved -> QueueStatusProjection.Unresolved
            }
    }

    private fun MeshPacket.statusPersistence(): StatusPersistence? {
        val data = decoded ?: return null
        return when {
            data.isReaction() -> StatusPersistence.REACTION
            data.portnum.value in PERSISTED_DATA_PORT_NUMBERS -> StatusPersistence.DATA_PACKET
            else -> null
        }
    }
}
