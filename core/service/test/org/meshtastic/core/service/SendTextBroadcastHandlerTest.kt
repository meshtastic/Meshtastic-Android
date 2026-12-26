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

import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import okio.ByteString.Companion.toByteString
import org.meshtastic.core.model.DataPacket
import org.meshtastic.core.model.MessageStatus
import org.meshtastic.core.model.Node
import org.meshtastic.core.model.NodeAddress
import org.meshtastic.core.repository.MessageSendRateLimitResult
import org.meshtastic.core.repository.PacketRepository
import org.meshtastic.core.repository.PersistedPacketId
import org.meshtastic.core.repository.usecase.SendMessageOutcome
import org.meshtastic.core.testing.message.FakeMessageSendRateLimiter
import org.meshtastic.core.testing.message.FakeSendMessageUseCase
import org.meshtastic.core.testing.node.FakeNodeRepository
import org.meshtastic.core.testing.packet.FakePacketRepository
import org.meshtastic.core.testing.prefs.FakeUiPrefs
import org.meshtastic.core.testing.radio.FakeServiceRepository
import org.meshtastic.proto.MeshPacket
import org.meshtastic.proto.User
import org.meshtastic.sdk.ConnectionState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class SendTextBroadcastHandlerTest {

    private val uiPrefs = FakeUiPrefs().apply { setBroadcastSendEnabled(true) }
    private val serviceRepository = FakeServiceRepository().apply { setConnectionState(ConnectionState.Connected) }
    private val nodeRepository = FakeNodeRepository()
    private val packetRepository = FakePacketRepository()
    private val sendMessageUseCase = FakeSendMessageUseCase()
    private val rateLimiter = FakeMessageSendRateLimiter()

    private fun TestScope.createHandler(
        packets: PacketRepository = packetRepository,
        trackerScope: CoroutineScope = this,
    ) = SendTextBroadcastHandler(
        uiPrefs = uiPrefs,
        serviceRepository = serviceRepository,
        nodeRepository = nodeRepository,
        packetRepository = packets,
        sendMessageUseCase = sendMessageUseCase,
        rateLimiter = rateLimiter,
        deliveryTrackerScope = trackerScope,
        ackPollInterval = 100.milliseconds,
        ackTimeout = 1.seconds,
    )

    @Test
    fun disabledByDefaultRejectsRequestWithoutSending() = runTest {
        uiPrefs.setBroadcastSendEnabled(false)
        val callbacks = mutableListOf<SendTextCallbackEvent>()

        val result = createHandler().handle(SendTextRequest(text = "hello"), callbacks::add)

        assertEquals(SendTextCallbackEvent.Failed(SendTextContract.ERROR_DISABLED), result)
        assertEquals(listOf(result), callbacks)
        assertTrue(sendMessageUseCase.sent.isEmpty())
        assertEquals(0, rateLimiter.acquireCalls)
    }

    @Test
    fun unsupportedVersionIsRejected() = runTest {
        val result = createHandler().handle(SendTextRequest(text = "hello", version = 2))

        assertEquals(SendTextCallbackEvent.Failed(SendTextContract.ERROR_UNSUPPORTED_VERSION), result)
        assertTrue(sendMessageUseCase.sent.isEmpty())
    }

    @Test
    fun blankOrMissingTextIsRejected() = runTest {
        assertEquals(
            SendTextCallbackEvent.Failed(SendTextContract.ERROR_INVALID_TEXT),
            createHandler().handle(SendTextRequest(text = null)),
        )
        assertEquals(
            SendTextCallbackEvent.Failed(SendTextContract.ERROR_INVALID_TEXT),
            createHandler().handle(SendTextRequest(text = "   ")),
        )
        assertTrue(sendMessageUseCase.sent.isEmpty())
    }

    @Test
    fun enforcesUtf8ByteLimit() = runTest {
        val exactLimit = "a".repeat(SendTextContract.MAX_MESSAGE_BYTES)
        sendMessageUseCase.outcome = SendMessageOutcome.Queued(11)
        assertEquals(
            SendTextCallbackEvent.Queued(11),
            createHandler().handle(SendTextRequest(text = exactLimit)),
        )

        val oneByteOver = "a".repeat(SendTextContract.MAX_MESSAGE_BYTES + 1)
        assertEquals(
            SendTextCallbackEvent.Failed(SendTextContract.ERROR_MESSAGE_TOO_LONG),
            createHandler().handle(SendTextRequest(text = oneByteOver)),
        )

        // Multi-byte UTF-8: each 4-byte emoji counts as 4 bytes, not 1 char.
        val multiByteOver = "\uD83D\uDE80".repeat(SendTextContract.MAX_MESSAGE_BYTES / 4 + 1)
        assertEquals(
            SendTextCallbackEvent.Failed(SendTextContract.ERROR_MESSAGE_TOO_LONG),
            createHandler().handle(SendTextRequest(text = multiByteOver)),
        )
    }

    @Test
    fun disconnectedRadioFailsWithoutConsumingRateLimit() = runTest {
        serviceRepository.setConnectionState(ConnectionState.Disconnected)

        val result = createHandler().handle(SendTextRequest(text = "hello"))

        assertEquals(SendTextCallbackEvent.Failed(SendTextContract.ERROR_NOT_CONNECTED), result)
        assertEquals(0, rateLimiter.acquireCalls)
        assertTrue(sendMessageUseCase.sent.isEmpty())
    }

    @Test
    fun rateLimitedRequestReturnsRetryAfterSeconds() = runTest {
        rateLimiter.nextResult = MessageSendRateLimitResult.Limited(retryAfterSeconds = 17)

        val result = createHandler().handle(SendTextRequest(text = "hello"))

        assertEquals(
            SendTextCallbackEvent.Failed(SendTextContract.ERROR_RATE_LIMITED, retryAfterSeconds = 17),
            result,
        )
        assertTrue(sendMessageUseCase.sent.isEmpty())
    }

    @Test
    fun invalidChannelOrRecipientIsRejected() = runTest {
        assertEquals(
            SendTextCallbackEvent.Failed(SendTextContract.ERROR_INVALID_DESTINATION),
            createHandler().handle(SendTextRequest(text = "hello", channel = -1)),
        )
        assertEquals(
            SendTextCallbackEvent.Failed(SendTextContract.ERROR_INVALID_DESTINATION),
            createHandler().handle(SendTextRequest(text = "hello", channel = 8)),
        )
        assertEquals(
            SendTextCallbackEvent.Failed(SendTextContract.ERROR_INVALID_DESTINATION),
            createHandler().handle(SendTextRequest(text = "hello", to = "not-a-node")),
        )
        assertTrue(sendMessageUseCase.sent.isEmpty())
    }

    @Test
    fun resolvesDefaultChannelExplicitChannelAndDirectDestinations() = runTest {
        val ourKey = ByteArray(32) { 1 }.toByteString()
        val peerKey = ByteArray(32) { 2 }.toByteString()
        val ourNode =
            Node(
                num = 1,
                user =
                User.Builder()
                    .also {
                        it.id = "!00000001"
                        it.public_key = ourKey
                    }
                    .build(),
            )
        val keyedPeer =
            Node(
                num = 2,
                user =
                User.Builder()
                    .also {
                        it.id = "!00000002"
                        it.public_key = peerKey
                    }
                    .build(),
                channel = 1,
            )
        val legacyPeer =
            Node(
                num = 3,
                user = User.Builder().also { it.id = "!00000003" }.build(),
                channel = 2,
            )
        nodeRepository.setOurNode(ourNode)
        nodeRepository.setNodes(listOf(ourNode, keyedPeer, legacyPeer))

        val handler = createHandler()
        handler.handle(SendTextRequest(text = "default"))
        handler.handle(SendTextRequest(text = "chan3", channel = 3))
        handler.handle(SendTextRequest(text = "all", to = "^all", channel = 2))
        handler.handle(SendTextRequest(text = "hex-broadcast", to = "!ffffffff"))
        handler.handle(SendTextRequest(text = "hex-broadcast-ch", to = "!FFFFFFFF", channel = 4))
        handler.handle(SendTextRequest(text = "pkc", to = "!00000002", wantAck = false))
        handler.handle(SendTextRequest(text = "legacy", to = "!00000003"))

        assertEquals(
            listOf(
                FakeSendMessageUseCase.Sent("default", "0${NodeAddress.ID_BROADCAST}", null, wantAck = true),
                FakeSendMessageUseCase.Sent("chan3", "3${NodeAddress.ID_BROADCAST}", null, wantAck = true),
                FakeSendMessageUseCase.Sent("all", "2${NodeAddress.ID_BROADCAST}", null, wantAck = true),
                FakeSendMessageUseCase.Sent("hex-broadcast", "0${NodeAddress.ID_BROADCAST}", null, wantAck = true),
                FakeSendMessageUseCase.Sent("hex-broadcast-ch", "4${NodeAddress.ID_BROADCAST}", null, wantAck = true),
                FakeSendMessageUseCase.Sent("pkc", "${NodeAddress.PKC_CHANNEL_INDEX}!00000002", null, wantAck = false),
                FakeSendMessageUseCase.Sent("legacy", "2!00000003", null, wantAck = true),
            ),
            sendMessageUseCase.sent,
        )
    }

    @Test
    fun mapsTransparentModeAndRefusedOutcomesToFailedCallbacks() = runTest {
        sendMessageUseCase.outcome = SendMessageOutcome.TransparentMode
        assertEquals(
            SendTextCallbackEvent.Failed(SendTextContract.ERROR_TRANSPARENT_MODE),
            createHandler().handle(SendTextRequest(text = "hello")),
        )

        sendMessageUseCase.outcome = SendMessageOutcome.Refused
        assertEquals(
            SendTextCallbackEvent.Failed(SendTextContract.ERROR_REFUSED),
            createHandler().handle(SendTextRequest(text = "hello")),
        )
    }

    @Test
    fun callbackReceivesQueuedThenAckedWhenPacketIsReceived() = runTest {
        val packetId = 42
        val packet =
            DataPacket(to = NodeAddress.ID_BROADCAST, channel = 0, text = "ping").apply {
                id = packetId
                status = MessageStatus.ENROUTE
            }
        val persistedId =
            packetRepository.savePacket(myNodeNum = 1, contactKey = "0!ffffffff", packet = packet, receivedTime = 1L)
        sendMessageUseCase.outcome = SendMessageOutcome.Queued(packetId, persistedId)

        val callbacks = mutableListOf<SendTextCallbackEvent>()
        createHandler().handle(SendTextRequest(text = "ping", wantAck = true), callbacks::add)

        assertEquals(listOf<SendTextCallbackEvent>(SendTextCallbackEvent.Queued(packetId)), callbacks)

        advanceTimeBy(150.milliseconds)
        packetRepository.updateMessageStatus(persistedId, MessageStatus.RECEIVED)
        advanceUntilIdle()

        assertEquals(
            listOf(SendTextCallbackEvent.Queued(packetId), SendTextCallbackEvent.Acked(packetId)),
            callbacks,
        )
    }

    @Test
    fun callbackTracksPersistedRowWhenAnotherPacketSharesPacketId() = runTest {
        val packetId = 42
        val collidingReceived =
            DataPacket(to = NodeAddress.ID_BROADCAST, channel = 0, text = "older").apply {
                id = packetId
                status = MessageStatus.RECEIVED
            }
        packetRepository.savePacket(
            myNodeNum = 1,
            contactKey = "0!ffffffff",
            packet = collidingReceived,
            receivedTime = 1L,
        )

        val outgoing =
            DataPacket(to = NodeAddress.ID_BROADCAST, channel = 0, text = "ping").apply {
                id = packetId
                status = MessageStatus.ENROUTE
            }
        val outgoingPersistedId =
            packetRepository.savePacket(myNodeNum = 1, contactKey = "0!ffffffff", packet = outgoing, receivedTime = 2L)
        sendMessageUseCase.outcome = SendMessageOutcome.Queued(packetId, outgoingPersistedId)

        val callbacks = mutableListOf<SendTextCallbackEvent>()
        createHandler().handle(SendTextRequest(text = "ping", wantAck = true), callbacks::add)

        advanceTimeBy(250.milliseconds)
        // Must still be waiting for the outgoing row, not falsely acked by the colliding RECEIVED row.
        assertEquals(listOf<SendTextCallbackEvent>(SendTextCallbackEvent.Queued(packetId)), callbacks)

        packetRepository.updateMessageStatus(outgoingPersistedId, MessageStatus.RECEIVED)
        advanceUntilIdle()

        assertEquals(
            listOf(SendTextCallbackEvent.Queued(packetId), SendTextCallbackEvent.Acked(packetId)),
            callbacks,
        )
    }

    @Test
    fun ambiguousPacketIdWithoutPersistedIdDoesNotFalselyAck() = runTest {
        val packetId = 45
        val collidingReceived =
            DataPacket(to = NodeAddress.ID_BROADCAST, channel = 0, text = "older").apply {
                id = packetId
                status = MessageStatus.RECEIVED
            }
        val outgoing =
            DataPacket(to = NodeAddress.ID_BROADCAST, channel = 0, text = "ping").apply {
                id = packetId
                status = MessageStatus.ENROUTE
            }
        packetRepository.savePacket(
            myNodeNum = 1,
            contactKey = "0!ffffffff",
            packet = collidingReceived,
            receivedTime = 1L,
        )
        packetRepository.savePacket(myNodeNum = 1, contactKey = "0!ffffffff", packet = outgoing, receivedTime = 2L)
        sendMessageUseCase.outcome = SendMessageOutcome.Queued(packetId, persistedId = null)

        val callbacks = mutableListOf<SendTextCallbackEvent>()
        createHandler().handle(SendTextRequest(text = "ping", wantAck = true), callbacks::add)
        advanceUntilIdle()

        assertEquals(
            listOf(
                SendTextCallbackEvent.Queued(packetId),
                SendTextCallbackEvent.Failed(SendTextContract.ERROR_TIMEOUT, packetId),
            ),
            callbacks,
        )
    }

    @Test
    fun callbackReceivesDeliveryFailedWhenPacketErrors() = runTest {
        val packetId = 43
        val packet =
            DataPacket(to = NodeAddress.ID_BROADCAST, channel = 0, text = "ping").apply {
                id = packetId
                status = MessageStatus.ENROUTE
            }
        val persistedId =
            packetRepository.savePacket(myNodeNum = 1, contactKey = "0!ffffffff", packet = packet, receivedTime = 1L)
        sendMessageUseCase.outcome = SendMessageOutcome.Queued(packetId, persistedId)

        val callbacks = mutableListOf<SendTextCallbackEvent>()
        createHandler().handle(SendTextRequest(text = "ping", wantAck = true), callbacks::add)

        packetRepository.updateMessageStatus(persistedId, MessageStatus.ERROR)
        advanceUntilIdle()

        assertEquals(
            listOf(
                SendTextCallbackEvent.Queued(packetId),
                SendTextCallbackEvent.Failed(SendTextContract.ERROR_DELIVERY_FAILED, packetId),
            ),
            callbacks,
        )
    }

    @Test
    fun callbackReceivesTimeoutWhenAckNeverArrivesAndSkipsTrackingWhenWantAckIsFalse() = runTest {
        val packetId = 44
        sendMessageUseCase.outcome = SendMessageOutcome.Queued(packetId)
        val callbacks = mutableListOf<SendTextCallbackEvent>()

        createHandler().handle(SendTextRequest(text = "ping", wantAck = true), callbacks::add)
        advanceUntilIdle()

        assertEquals(
            listOf(
                SendTextCallbackEvent.Queued(packetId),
                SendTextCallbackEvent.Failed(SendTextContract.ERROR_TIMEOUT, packetId),
            ),
            callbacks,
        )

        val noAckCallbacks = mutableListOf<SendTextCallbackEvent>()
        createHandler().handle(SendTextRequest(text = "fire-and-forget", wantAck = false), noAckCallbacks::add)
        advanceUntilIdle()

        assertEquals(listOf<SendTextCallbackEvent>(SendTextCallbackEvent.Queued(packetId)), noAckCallbacks)
    }

    @Test
    fun dmCallbackIgnoresRelayDeliveredAndAcksOnlyOnReceived() = runTest {
        val packetId = 46
        val packet =
            DataPacket(to = "!00000002", channel = 0, text = "dm").apply {
                id = packetId
                status = MessageStatus.ENROUTE
            }
        val persistedId =
            packetRepository.savePacket(myNodeNum = 1, contactKey = "0!00000002", packet = packet, receivedTime = 1L)
        sendMessageUseCase.outcome = SendMessageOutcome.Queued(packetId, persistedId)

        val callbacks = mutableListOf<SendTextCallbackEvent>()
        createHandler().handle(SendTextRequest(text = "dm", to = "!00000002", wantAck = true), callbacks::add)

        // Relay ACK (DELIVERED) must not complete a DM; only recipient ACK (RECEIVED) does.
        packetRepository.updateMessageStatus(persistedId, MessageStatus.DELIVERED)
        advanceTimeBy(250.milliseconds)
        assertEquals(listOf<SendTextCallbackEvent>(SendTextCallbackEvent.Queued(packetId)), callbacks)

        packetRepository.updateMessageStatus(persistedId, MessageStatus.RECEIVED)
        advanceUntilIdle()

        assertEquals(
            listOf(SendTextCallbackEvent.Queued(packetId), SendTextCallbackEvent.Acked(packetId)),
            callbacks,
        )
    }

    @Test
    fun broadcastCallbackAcksOnDelivered() = runTest {
        val packetId = 47
        val packet =
            DataPacket(to = NodeAddress.ID_BROADCAST, channel = 0, text = "bcast").apply {
                id = packetId
                status = MessageStatus.ENROUTE
            }
        val persistedId =
            packetRepository.savePacket(myNodeNum = 1, contactKey = "0^all", packet = packet, receivedTime = 1L)
        sendMessageUseCase.outcome = SendMessageOutcome.Queued(packetId, persistedId)

        val callbacks = mutableListOf<SendTextCallbackEvent>()
        createHandler().handle(SendTextRequest(text = "bcast", wantAck = true), callbacks::add)

        packetRepository.updateMessageStatus(persistedId, MessageStatus.DELIVERED)
        advanceUntilIdle()

        assertEquals(
            listOf(SendTextCallbackEvent.Queued(packetId), SendTextCallbackEvent.Acked(packetId)),
            callbacks,
        )
    }

    @Test
    fun resentPersistedRowWithNewPacketIdReportsDeliveryFailed() = runTest {
        val originalPacketId = 48
        val packet =
            DataPacket(to = NodeAddress.ID_BROADCAST, channel = 0, text = "ping").apply {
                id = originalPacketId
                status = MessageStatus.ENROUTE
            }
        val persistedId =
            packetRepository.savePacket(myNodeNum = 1, contactKey = "0^all", packet = packet, receivedTime = 1L)
        sendMessageUseCase.outcome = SendMessageOutcome.Queued(originalPacketId, persistedId)

        val callbacks = mutableListOf<SendTextCallbackEvent>()
        createHandler().handle(SendTextRequest(text = "ping", wantAck = true), callbacks::add)

        // Simulate resending the same persisted row under a new packet ID that subsequently receives an ACK.
        packetRepository.resendMessage(persistedId.uuid, packetId = 49) {}
        packetRepository.updateMessageStatus(persistedId, MessageStatus.RECEIVED)
        advanceUntilIdle()

        assertEquals(
            listOf(
                SendTextCallbackEvent.Queued(originalPacketId),
                SendTextCallbackEvent.Failed(SendTextContract.ERROR_DELIVERY_FAILED, originalPacketId),
            ),
            callbacks,
        )
    }

    @Test
    fun deliveryLookupFailureReportsDeliveryFailedWithoutCrashing() = runTest {
        val packetId = 50
        val persistedId = PersistedPacketId(myNodeNum = 1, uuid = 99L)
        sendMessageUseCase.outcome = SendMessageOutcome.Queued(packetId, persistedId)

        val failingPackets =
            object : PacketRepository by packetRepository {
                override suspend fun getPacketByPersistedId(id: PersistedPacketId): DataPacket? =
                    throw IllegalStateException("database unavailable")
            }

        val callbacks = mutableListOf<SendTextCallbackEvent>()
        createHandler(packets = failingPackets).handle(SendTextRequest(text = "ping", wantAck = true), callbacks::add)
        advanceUntilIdle()

        assertEquals(
            listOf(
                SendTextCallbackEvent.Queued(packetId),
                SendTextCallbackEvent.Failed(SendTextContract.ERROR_DELIVERY_FAILED, packetId),
            ),
            callbacks,
        )
    }

    @Test
    fun queuedPacketExpiryReportsQueueTimeoutInsteadOfAckTimeout() = runTest {
        val packetId = 51
        val packet =
            DataPacket(to = NodeAddress.ID_BROADCAST, channel = 0, text = "queued").apply {
                id = packetId
                status = MessageStatus.QUEUED
            }
        val persistedId =
            packetRepository.savePacket(myNodeNum = 1, contactKey = "0^all", packet = packet, receivedTime = 1L)
        sendMessageUseCase.outcome = SendMessageOutcome.Queued(packetId, persistedId)

        val callbacks = mutableListOf<SendTextCallbackEvent>()
        createHandler().handle(SendTextRequest(text = "queued", wantAck = true), callbacks::add)
        advanceUntilIdle()

        assertEquals(
            listOf(
                SendTextCallbackEvent.Queued(packetId),
                SendTextCallbackEvent.Failed(SendTextContract.ERROR_QUEUE_TIMEOUT, packetId),
            ),
            callbacks,
        )
    }

    @Test
    fun throwingTerminalCallbackIsNotInvokedTwiceWithDeliveryFailed() = runTest {
        val packetId = 52
        val packet =
            DataPacket(to = NodeAddress.ID_BROADCAST, channel = 0, text = "ping").apply {
                id = packetId
                status = MessageStatus.RECEIVED
            }
        val persistedId =
            packetRepository.savePacket(myNodeNum = 1, contactKey = "0^all", packet = packet, receivedTime = 1L)
        sendMessageUseCase.outcome = SendMessageOutcome.Queued(packetId, persistedId)

        val seen = mutableListOf<SendTextCallbackEvent>()
        val uncaught = mutableListOf<Throwable>()
        val trackerScope =
            CoroutineScope(
                SupervisorJob() +
                    StandardTestDispatcher(testScheduler) +
                    CoroutineExceptionHandler { _, error -> uncaught += error },
            )
        createHandler(trackerScope = trackerScope).handle(SendTextRequest(text = "ping", wantAck = true)) { event ->
            seen += event
            if (event is SendTextCallbackEvent.Acked) throw IllegalStateException("consumer boom")
        }
        advanceUntilIdle()

        assertEquals(listOf("consumer boom"), uncaught.map { it.message })
        assertEquals(
            listOf(SendTextCallbackEvent.Queued(packetId), SendTextCallbackEvent.Acked(packetId)),
            seen,
        )
    }

    @Test
    fun forgedAckProofDoesNotReportAckedAndFailsWithAckProofInvalid() = runTest {
        val packetId = 53
        val packet =
            DataPacket(to = "!00000002", channel = 0, text = "dm").apply {
                id = packetId
                status = MessageStatus.RECEIVED
                ackProofStatus = MeshPacket.AckProofStatus.ACK_PROOF_INVALID.value
            }
        val persistedId =
            packetRepository.savePacket(myNodeNum = 1, contactKey = "0!00000002", packet = packet, receivedTime = 1L)
        sendMessageUseCase.outcome = SendMessageOutcome.Queued(packetId, persistedId)

        val callbacks = mutableListOf<SendTextCallbackEvent>()
        createHandler().handle(SendTextRequest(text = "dm", to = "!00000002", wantAck = true), callbacks::add)
        advanceUntilIdle()

        assertEquals(
            listOf(
                SendTextCallbackEvent.Queued(packetId),
                SendTextCallbackEvent.Failed(SendTextContract.ERROR_ACK_PROOF_INVALID, packetId),
            ),
            callbacks,
        )
    }
}
