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
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import okio.ByteString
import org.meshtastic.core.common.di.ServiceScope
import org.meshtastic.core.common.util.handledLaunch
import org.meshtastic.core.common.util.nowMillis
import org.meshtastic.core.common.util.safeCatching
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
import org.meshtastic.core.repository.PacketHandler
import org.meshtastic.core.repository.PacketRepository
import org.meshtastic.core.repository.PersistedPacketId
import org.meshtastic.core.repository.PersistedReactionId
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

        data class Ambiguous(val detail: String? = null, val cause: Throwable? = null) : SendAdmission
    }

    private sealed interface Submission {
        data class Started(val handle: PacedMessageHandle) : Submission

        data class Ambiguous(val cause: Throwable? = null) : Submission

        data object Refused : Submission
    }

    private val timeoutMutex = Mutex()
    private val sendAckTimeoutJobs = mutableMapOf<PersistedStatusTarget, Job>()

    // A resend keeps the row's original timestamp, so the re-arm deadline counts from the latest attempt instead.
    private val attemptSentAt = mutableMapOf<PersistedStatusTarget, Long>()

    private fun rejectPermanentData(p: DataPacket, reason: String): Nothing {
        p.status = MessageStatus.ERROR
        throw RadioRequestRejectedException(reason, permanent = true)
    }

    @Suppress("ThrowsCount") // Each branch names its distinct admission failure with one throw.
    override suspend fun sendData(p: DataPacket, admittedSource: DatabaseSource?) {
        if (p.id == 0) p.id = generatePacketId()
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
        when (val admission = sendForAdmission(packet, admittedSource)) {
            SendAdmission.Admitted -> p.time = nowMillis

            SendAdmission.Refused -> {
                p.status = MessageStatus.ERROR
                // Persistence owners treat a normal return as successful admission; throw so they can requeue or fail.
                throw RadioRequestRejectedException("Data packet")
            }

            is SendAdmission.Ambiguous -> {
                // A duplicate in-flight ID or unknown SDK failure may already own this packet on the radio. Keep the
                // caller's pending state and throw a generic failure so existing ambiguous result paths reconcile it
                // instead of treating it as a definite pre-admission refusal to roll back and retry.
                p.status = previousStatus
                val detail = admission.detail?.let { " ($it)" }.orEmpty()
                throw IllegalStateException("Data packet admission is ambiguous$detail", admission.cause)
            }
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

    @Suppress("ReturnCount")
    private suspend fun sendForAdmission(packet: MeshPacket, admittedSource: DatabaseSource?): SendAdmission {
        if (packet.id == 0) return SendAdmission.Refused
        val submission = safeCatching { submit(packet, admittedSource) }
        submission.exceptionOrNull()?.let {
            Logger.w(it) { "SDK send submission failed for packet ${packet.id.toUInt()}" }
        }
        if (submission.isFailure) return SendAdmission.Ambiguous(cause = submission.exceptionOrNull())
        return when (val outcome = submission.getOrThrow()) {
            is Submission.Started -> awaitPacedAdmission(packet, outcome.handle)
            Submission.Refused -> SendAdmission.Refused
            is Submission.Ambiguous -> SendAdmission.Ambiguous(cause = outcome.cause)
        }
    }

    private suspend fun awaitPacedAdmission(packet: MeshPacket, handle: PacedMessageHandle): SendAdmission {
        val admission = safeCatching { handle.awaitAdmission() }
        admission.exceptionOrNull()?.let {
            Logger.w(it) { "SDK admission failed for packet ${packet.id.toUInt()}" }
        }
        return when {
            admission.isFailure -> SendAdmission.Ambiguous(cause = admission.exceptionOrNull())

            admission.getOrThrow() -> SendAdmission.Admitted

            else -> {
                val reason = (handle.message.state.value as? SendState.Failed)?.reason
                when (reason) {
                    SendFailure.Disconnected,
                    SendFailure.QueueFull,
                    -> SendAdmission.Refused

                    SendFailure.IdCollision -> SendAdmission.Ambiguous(detail = "IdCollision")

                    else -> SendAdmission.Ambiguous(detail = reason?.toString())
                }
            }
        }
    }

    private fun isSelected(database: MeshtasticDatabase): Boolean = databaseProvider.currentDb.value === database

    private fun mayWrite(session: RadioSessionContext, database: MeshtasticDatabase): Boolean =
        radioInterfaceService.isSessionActive(session) || isSelected(database)

    @Suppress("ReturnCount")
    private fun submit(packet: MeshPacket, admittedSource: DatabaseSource?): Submission {
        if (!scope.isActive) return Submission.Refused
        // The session is read before the database so an admitted replacement session can only be paired with the
        // database published for it; a bound send then refuses when that database no longer carries the token the
        // caller acted under. sendPaced re-checks that session's admission at the submit itself.
        val session = radioInterfaceService.activeSession.value ?: return Submission.Refused
        val database = databaseProvider.currentDb.value
        if (admittedSource != null && database.source != admittedSource) return Submission.Refused
        if (connectionStateProvider.connectionState.value != ConnectionState.Connected) return Submission.Refused

        val sent = safeCatching { radioInterfaceService.sendPaced(session, packet) }
        sent.exceptionOrNull()?.let {
            Logger.w(it) { "SDK send submission failed for packet ${packet.id.toUInt()}" }
        }
        if (sent.isFailure) return Submission.Ambiguous(cause = sent.exceptionOrNull())
        val handle = sent.getOrNull()
        if (handle == null) {
            // A lost session before handoff is a definite refusal; a null with the session still active came from a
            // swallowed handoff failure and stays ambiguous.
            return if (radioInterfaceService.isSessionActive(session)) {
                Submission.Ambiguous()
            } else {
                Submission.Refused
            }
        }
        scope.handledLaunch { projectSend(session, database, packet, handle) }
        return Submission.Started(handle)
    }

    @Suppress("ReturnCount")
    private suspend fun projectSend(
        session: RadioSessionContext,
        database: MeshtasticDatabase,
        packet: MeshPacket,
        handle: PacedMessageHandle,
    ) {
        if (!handle.awaitAdmission()) return
        if (!handle.awaitDispatch()) {
            projectStatus(session, database, packet, MessageStatus.ERROR, handle.failureCause(LocalSendError.NOT_SENT))
            return
        }
        val target = projectStatus(session, database, packet, MessageStatus.ENROUTE)
        val attemptToken = target?.let { attemptTokenFor(it) }
        target?.let { recordAttempt(it) }

        val receipt = handle.awaitQueueReceipt()
        when (receipt) {
            QueueReceipt.Rejected -> {
                val cause = handle.failureCause(LocalSendError.RADIO_REJECTED)
                projectStatus(session, database, packet, MessageStatus.ERROR, cause)
                return
            }

            QueueReceipt.LocalDelivery -> {
                projectStatus(session, database, packet, MessageStatus.DELIVERED)
                return
            }

            QueueReceipt.NotDispatched -> return

            QueueReceipt.Accepted,
            QueueReceipt.Unconfirmed,
            -> Unit
        }
        settleAfterSend(session, database, packet, handle, receipt, target, attemptToken)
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
    ) {
        when (val reason = (handle.message.await() as? SendOutcome.Failure)?.reason) {
            SendFailure.AckTimeout ->
                target?.let {
                    scheduleSendAckTimeout(session, database, it, packet.id, Duration.ZERO, attemptToken)
                }

            SendFailure.Disconnected ->
                if (receipt == QueueReceipt.Unconfirmed) {
                    projectStatus(session, database, packet, MessageStatus.ERROR, LocalSendError.CONNECTION_LOST)
                } else {
                    target?.let {
                        scheduleSendAckTimeout(session, database, it, packet.id, attemptToken = attemptToken)
                    }
                }

            is SendFailure.QueueRejected ->
                projectStatus(session, database, packet, MessageStatus.ERROR, reason.storedRoutingError())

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
    ): PersistedStatusTarget? {
        val persistence = packet.statusPersistence() ?: return null
        val target = PacketStatusTarget(packet, persistence)
        return withTimeoutOrNull(PERSISTED_STATUS_WAIT) {
            var applied: PersistedStatusTarget? = null
            while (mayWrite(session, database) && applied == null) {
                applied = applyQueueStatus(target, status, routingError)
                if (applied == null) delay(PERSISTED_STATUS_RETRY_DELAY)
            }
            applied
        }
    }

    override fun rearmSendAckTimeouts() {
        val session = radioInterfaceService.activeSession.value ?: return
        radioInterfaceService.launchSessionWork(scope, session) {
            val database = databaseProvider.currentDb.value
            packetRepository.value.getEnroutePackets().forEach { persisted ->
                val target = PersistedStatusTarget.DataPacket(persisted.id)
                scheduleSendAckTimeout(
                    session,
                    database,
                    target,
                    persisted.packet.id,
                    rearmDelay(target, persisted.packet.time),
                    persisted.attemptToken,
                )
            }
            packetRepository.value.getEnrouteReactions().forEach { persisted ->
                val target = PersistedStatusTarget.Reaction(persisted.id)
                scheduleSendAckTimeout(
                    session,
                    database,
                    target,
                    persisted.reaction.packetId,
                    rearmDelay(target, persisted.reaction.timestamp),
                )
            }
        }
    }

    private suspend fun attemptTokenFor(target: PersistedStatusTarget): Long? = when (target) {
        is PersistedStatusTarget.DataPacket -> packetRepository.value.getActiveAttemptToken(target.id)
        is PersistedStatusTarget.Reaction -> null
    }

    private suspend fun recordAttempt(target: PersistedStatusTarget) {
        val now = nowMillis
        timeoutMutex.withLock {
            attemptSentAt.values.removeAll { now - it >= SEND_ACK_TIMEOUT.inWholeMilliseconds }
            attemptSentAt[target] = now
        }
    }

    private suspend fun rearmDelay(target: PersistedStatusTarget, rowTime: Long): Duration {
        val sentAt = timeoutMutex.withLock { maxOf(rowTime, attemptSentAt[target] ?: rowTime) }
        val remaining = sentAt + SEND_ACK_TIMEOUT.inWholeMilliseconds - nowMillis
        return remaining.milliseconds.coerceAtLeast(REARM_GRACE)
    }

    /**
     * A send whose routing ACK/NAK never reaches the app (typically because it was disconnected when the radio's
     * response arrived) would stay ENROUTE — "Sending…" — forever. Stamp it as a retryable timeout instead; a late ACK
     * still upgrades it via handleAckNak.
     *
     * Timers survive disconnects. One fires while [session] is still active or [database], the one selected when it was
     * armed, is still selected; reconnecting re-arms the selected database's rows. A retry keeps the row but sends
     * under a new packet ID, so the timer writes only while the row still carries [packetId].
     */
    private suspend fun scheduleSendAckTimeout(
        session: RadioSessionContext,
        database: MeshtasticDatabase,
        target: PersistedStatusTarget,
        packetId: Int,
        delayFor: Duration = SEND_ACK_TIMEOUT,
        attemptToken: Long? = null,
    ) {
        timeoutMutex.withLock {
            sendAckTimeoutJobs.remove(target)?.cancel()
            sendAckTimeoutJobs.values.removeAll { it.isCompleted }
            sendAckTimeoutJobs[target] = scope.handledLaunch {
                delay(delayFor)
                // Any settlement that lands before the conditional transaction wins.
                if (mayWrite(session, database)) {
                    when (target) {
                        is PersistedStatusTarget.DataPacket ->
                            packetRepository.value.timeOutEnroutePacket(
                                target.id,
                                packetId,
                                Routing.Error.TIMEOUT.value,
                                attemptToken,
                            )

                        is PersistedStatusTarget.Reaction ->
                            packetRepository.value.timeOutEnrouteReaction(
                                target.id,
                                packetId,
                                Routing.Error.TIMEOUT.value,
                            )
                    }
                }
            }
        }
    }

    private suspend fun applyQueueStatus(
        target: PacketStatusTarget,
        status: MessageStatus,
        routingError: Int?,
    ): PersistedStatusTarget? = when (target.persistence) {
        StatusPersistence.DATA_PACKET ->
            packetRepository.value.applyOutgoingQueueStatus(target.packet, status, routingError)?.let {
                PersistedStatusTarget.DataPacket(it.id)
            }

        StatusPersistence.REACTION ->
            packetRepository.value.applyOutgoingReactionQueueStatus(target.packet.id, status, routingError)?.let {
                PersistedStatusTarget.Reaction(it.id)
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
