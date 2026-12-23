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
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.meshtastic.core.model.MessageStatus
import org.meshtastic.core.model.NodeAddress
import org.meshtastic.core.model.isAckProofForged
import org.meshtastic.core.repository.MessageSendRateLimitResult
import org.meshtastic.core.repository.MessageSendRateLimiter
import org.meshtastic.core.repository.NodeRepository
import org.meshtastic.core.repository.PacketHandler
import org.meshtastic.core.repository.PacketRepository
import org.meshtastic.core.repository.PersistedPacketId
import org.meshtastic.core.repository.ServiceRepository
import org.meshtastic.core.repository.UiPrefs
import org.meshtastic.core.repository.usecase.SendMessageOutcome
import org.meshtastic.core.repository.usecase.SendMessageUseCase
import org.meshtastic.sdk.ConnectionState
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/**
 * Validates and executes [SendTextContract.ACTION_SEND_TEXT] requests using the app's existing send path and shared
 * rate limiter.
 *
 * Delivery ACK observation (when `want_ack` is true and a callback is supplied) runs asynchronously on
 * [deliveryTrackerScope] so the Android broadcast's `goAsync()` window finishes immediately after queuing.
 */
@Suppress("LongParameterList")
class SendTextBroadcastHandler(
    private val uiPrefs: UiPrefs,
    private val serviceRepository: ServiceRepository,
    private val nodeRepository: NodeRepository,
    private val packetRepository: PacketRepository,
    private val sendMessageUseCase: SendMessageUseCase,
    private val rateLimiter: MessageSendRateLimiter,
    private val deliveryTrackerScope: CoroutineScope,
    private val ackPollInterval: Duration = DEFAULT_ACK_POLL_INTERVAL,
    private val ackTimeout: Duration = DEFAULT_ACK_TIMEOUT,
) {
    /**
     * Validates [request], queues the message when permitted, and reports [SendTextCallbackEvent]s via [onCallback].
     *
     * Returns the immediate event (`Queued` or `Failed`) once queuing finishes. When `Queued` and [request.wantAck] is
     * true and [onCallback] is non-null, a background tracker on [deliveryTrackerScope] emits `Acked` or `Failed` once
     * the packet reaches a terminal delivery status.
     */
    @Suppress("ReturnCount", "TooGenericExceptionCaught")
    suspend fun handle(
        request: SendTextRequest,
        onCallback: ((SendTextCallbackEvent) -> Unit)? = null,
    ): SendTextCallbackEvent {
        validateRequest(request)?.let { failure ->
            onCallback?.invoke(failure)
            return failure
        }

        if (serviceRepository.connectionState.value != ConnectionState.Connected) {
            return fail(SendTextContract.ERROR_NOT_CONNECTED, onCallback)
        }

        val destination =
            resolveDestination(request.channel, request.to)
                ?: return fail(SendTextContract.ERROR_INVALID_DESTINATION, onCallback)

        when (val limit = rateLimiter.tryAcquire()) {
            is MessageSendRateLimitResult.Permitted -> Unit

            is MessageSendRateLimitResult.Limited -> {
                val failure =
                    SendTextCallbackEvent.Failed(
                        error = SendTextContract.ERROR_RATE_LIMITED,
                        retryAfterSeconds = limit.retryAfterSeconds,
                    )
                onCallback?.invoke(failure)
                return failure
            }
        }

        val text = request.text!!
        var queuedPersistedId: PersistedPacketId? = null
        val event =
            try {
                when (
                    val outcome = sendMessageUseCase.invoke(text, destination.contactKey, wantAck = request.wantAck)
                ) {
                    is SendMessageOutcome.Queued -> {
                        queuedPersistedId = outcome.persistedId
                        SendTextCallbackEvent.Queued(outcome.packetId)
                    }

                    SendMessageOutcome.TransparentMode ->
                        SendTextCallbackEvent.Failed(SendTextContract.ERROR_TRANSPARENT_MODE)

                    SendMessageOutcome.Refused -> SendTextCallbackEvent.Failed(SendTextContract.ERROR_REFUSED)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (ex: Exception) {
                Logger.w(ex) { "SendTextBroadcastHandler: failed to enqueue message" }
                SendTextCallbackEvent.Failed(SendTextContract.ERROR_SEND_FAILED)
            }

        onCallback?.invoke(event)

        if (event is SendTextCallbackEvent.Queued && request.wantAck && onCallback != null) {
            trackDelivery(event.packetId, queuedPersistedId, destination.isDirectMessage, onCallback)
        }

        return event
    }

    @Suppress("ReturnCount")
    private suspend fun validateRequest(request: SendTextRequest): SendTextCallbackEvent.Failed? {
        if (!uiPrefs.awaitBroadcastSendEnabled()) {
            return SendTextCallbackEvent.Failed(SendTextContract.ERROR_DISABLED)
        }
        if (request.version != SendTextContract.PROTOCOL_VERSION) {
            return SendTextCallbackEvent.Failed(SendTextContract.ERROR_UNSUPPORTED_VERSION)
        }
        val text = request.text
        if (text.isNullOrBlank()) {
            return SendTextCallbackEvent.Failed(SendTextContract.ERROR_INVALID_TEXT)
        }
        if (text.encodeToByteArray().size > SendTextContract.MAX_MESSAGE_BYTES) {
            return SendTextCallbackEvent.Failed(SendTextContract.ERROR_MESSAGE_TOO_LONG)
        }
        return null
    }

    private data class ResolvedDestination(val contactKey: String, val isDirectMessage: Boolean)

    @Suppress("ReturnCount")
    private fun resolveDestination(channel: Int?, to: String?): ResolvedDestination? {
        if (channel != null && channel !in SendTextContract.MIN_CHANNEL_INDEX..SendTextContract.MAX_CHANNEL_INDEX) {
            return null
        }

        val trimmedTo = to?.trim()?.takeIf { it.isNotEmpty() }
        val isBroadcast =
            trimmedTo == null ||
                trimmedTo.equals(NodeAddress.ID_BROADCAST, ignoreCase = true) ||
                trimmedTo.equals(BROADCAST_HEX_ID, ignoreCase = true)
        if (isBroadcast) {
            return ResolvedDestination("${channel ?: 0}${NodeAddress.ID_BROADCAST}", isDirectMessage = false)
        }

        if (!NODE_ID_REGEX.matches(trimmedTo)) {
            return null
        }

        val normalizedTo = trimmedTo.lowercase()
        if (channel != null) {
            return ResolvedDestination("$channel$normalizedTo", isDirectMessage = true)
        }

        val ourNode = nodeRepository.ourNodeInfo.value
        val targetNode = nodeRepository.nodeDBbyNum.value.values.firstOrNull { it.user.id.equals(normalizedTo, true) }
        val resolvedChannel =
            when {
                targetNode != null && ourNode?.hasPKC == true && targetNode.hasPKC -> NodeAddress.PKC_CHANNEL_INDEX
                targetNode != null -> targetNode.channel
                else -> 0
            }
        return ResolvedDestination("$resolvedChannel$normalizedTo", isDirectMessage = true)
    }

    @Suppress("TooGenericExceptionCaught")
    private fun trackDelivery(
        packetId: Int,
        persistedId: PersistedPacketId?,
        isDirectMessage: Boolean,
        onCallback: (SendTextCallbackEvent) -> Unit,
    ) {
        deliveryTrackerScope.launch {
            val terminalEvent =
                try {
                    awaitTerminalEvent(packetId, persistedId, isDirectMessage)
                } catch (e: CancellationException) {
                    throw e
                } catch (ex: Exception) {
                    Logger.w(ex) { "SendTextBroadcastHandler: delivery lookup failed for packet $packetId" }
                    SendTextCallbackEvent.Failed(SendTextContract.ERROR_DELIVERY_FAILED, packetId)
                }
            onCallback(terminalEvent)
        }
    }

    @Suppress("ReturnCount")
    private suspend fun awaitTerminalEvent(
        packetId: Int,
        persistedId: PersistedPacketId?,
        isDirectMessage: Boolean,
    ): SendTextCallbackEvent {
        val pollCount = (ackTimeout / ackPollInterval).toInt().coerceAtLeast(1)
        var lastStatus: MessageStatus? = null
        var lastAckProofForged = false
        repeat(pollCount) {
            val packet =
                if (persistedId != null) {
                    packetRepository.getPacketByPersistedId(persistedId)
                } else {
                    packetRepository.getPacketByPacketIdIfUnique(packetId)
                }
            if (packet != null && packet.id != packetId) {
                return SendTextCallbackEvent.Failed(SendTextContract.ERROR_DELIVERY_FAILED, packetId)
            }
            lastStatus = packet?.status
            lastAckProofForged = packet != null && isAckProofForged(packet.ackProofStatus)
            when (lastStatus) {
                MessageStatus.RECEIVED -> {
                    if (!lastAckProofForged) return SendTextCallbackEvent.Acked(packetId)
                    delay(ackPollInterval)
                }

                MessageStatus.DELIVERED -> {
                    if (!isDirectMessage) return SendTextCallbackEvent.Acked(packetId)
                    delay(ackPollInterval)
                }

                MessageStatus.ERROR ->
                    return SendTextCallbackEvent.Failed(SendTextContract.ERROR_DELIVERY_FAILED, packetId)

                else -> delay(ackPollInterval)
            }
        }
        val timeoutError =
            when {
                lastStatus == MessageStatus.RECEIVED && lastAckProofForged -> SendTextContract.ERROR_ACK_PROOF_INVALID
                lastStatus == MessageStatus.QUEUED -> SendTextContract.ERROR_QUEUE_TIMEOUT
                else -> SendTextContract.ERROR_TIMEOUT
            }
        return SendTextCallbackEvent.Failed(timeoutError, packetId)
    }

    private fun fail(error: String, onCallback: ((SendTextCallbackEvent) -> Unit)?): SendTextCallbackEvent.Failed {
        val failure = SendTextCallbackEvent.Failed(error)
        onCallback?.invoke(failure)
        return failure
    }

    companion object {
        private const val BROADCAST_HEX_ID = "!ffffffff"
        private val NODE_ID_REGEX = Regex("^![0-9a-fA-F]{8}$")
        private val DEFAULT_ACK_POLL_INTERVAL = 500.milliseconds
        private val DEFAULT_ACK_TIMEOUT = PacketHandler.SEND_ACK_TIMEOUT
    }
}
