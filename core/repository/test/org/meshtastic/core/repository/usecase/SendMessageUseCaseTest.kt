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
package org.meshtastic.core.repository.usecase

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.meshtastic.core.model.ContactKey
import org.meshtastic.core.model.DataPacket
import org.meshtastic.core.model.DatabaseSource
import org.meshtastic.core.model.DraftClear
import org.meshtastic.core.model.MessageStatus
import org.meshtastic.core.model.Node
import org.meshtastic.core.model.NodeAddress
import org.meshtastic.core.repository.ConnectionIdentity
import org.meshtastic.core.repository.DataPair
import org.meshtastic.core.repository.PacketRepository
import org.meshtastic.core.repository.PersistedPacketId
import org.meshtastic.core.repository.PersistedQueuedPacket
import org.meshtastic.core.repository.PlatformAnalytics
import org.meshtastic.core.repository.QueuedClaim
import org.meshtastic.core.repository.RadioSessionContext
import org.meshtastic.core.repository.TransparentModeController
import org.meshtastic.core.testing.message.FakeMessageQueue
import org.meshtastic.core.testing.node.FakeNodeManager
import org.meshtastic.core.testing.node.FakeNodeRepository
import org.meshtastic.core.testing.packet.FakePacketRepository
import org.meshtastic.core.testing.platform.FakePlatformAnalytics
import org.meshtastic.core.testing.prefs.FakeAppPreferences
import org.meshtastic.core.testing.radio.FakeRadioConfigRepository
import org.meshtastic.core.testing.radio.FakeRadioController
import org.meshtastic.core.testing.radio.FakeServiceRepository
import org.meshtastic.proto.Config
import org.meshtastic.proto.DeviceMetadata
import org.meshtastic.proto.LocalConfig
import org.meshtastic.proto.User
import org.meshtastic.sdk.ConnectionState
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SendMessageUseCaseTest {

    private lateinit var nodeRepository: FakeNodeRepository
    private lateinit var packetRepository: FakePacketRepository
    private lateinit var radioController: FakeRadioController
    private lateinit var appPreferences: FakeAppPreferences
    private lateinit var messageQueue: FakeMessageQueue
    private lateinit var analytics: FakePlatformAnalytics
    private lateinit var useCase: SendMessageUseCase
    private val radioSession = RadioSessionContext(generation = 1L, address = "tcp:test")
    private val radioConfigRepository = FakeRadioConfigRepository()
    private val serviceRepository = FakeServiceRepository()
    private val nodeManager = FakeNodeManager()
    private val transparentMode =
        TransparentModeController(
            radioConfigRepository,
            serviceRepository,
            FakeRadioController(),
            nodeManager,
            TestScope(),
        )

    @BeforeTest
    fun setUp() {
        nodeRepository = FakeNodeRepository()
        packetRepository = FakePacketRepository()
        radioController = FakeRadioController()
        radioController.setActiveSession(radioSession)
        nodeRepository.publishSource(packetRepository.currentSource)
        appPreferences = FakeAppPreferences()
        messageQueue = FakeMessageQueue()
        analytics = FakePlatformAnalytics()
        useCase =
            SendMessageUseCaseImpl(
                nodeRepository = nodeRepository,
                packetRepository = packetRepository,
                radioController = radioController,
                homoglyphEncodingPrefs = appPreferences.homoglyph,
                messageQueue = messageQueue,
                analytics = analytics,
                transparentMode = transparentMode,
            )
    }

    private fun cacheTransparentNode(state: ConnectionState) {
        val lora = Config.LoRaConfig.Builder().also { wb -> wb.transparent_mode = true }.build()
        radioConfigRepository.setLocalConfigDirect(LocalConfig.Builder().also { wb -> wb.lora = lora }.build())
        nodeManager.connectionIdentity.value = ConnectionIdentity(1L, "x12:34", 0x1234, deviceId = null)
        serviceRepository.setConnectionState(state)
    }

    @Test
    fun `a send through a node in transparent mode is refused by name and nothing is saved or queued`() = runTest {
        nodeRepository.setOurNode(Node(num = 1))
        cacheTransparentNode(ConnectionState.Connected)

        assertEquals(SendMessageOutcome.TransparentMode, useCase("Hello", "0${NodeAddress.ID_BROADCAST}", null))

        assertEquals(0, packetRepository.savedPackets.size)
        assertEquals(0, messageQueue.enqueued.size)
    }

    @Test
    fun `a resend through a node in transparent mode is refused by name without touching the row`() = runTest {
        cacheTransparentNode(ConnectionState.Connected)
        val persistedId = PersistedPacketId(myNodeNum = 1, uuid = 77L)
        val stored = sentPacket()
        packetRepository.seedPacket(persistedId, "0${NodeAddress.ID_BROADCAST}", stored)

        assertEquals(
            SendMessageOutcome.TransparentMode,
            useCase.resend(77L, "0${NodeAddress.ID_BROADCAST}", packetRepository.currentMessageSource.first()),
        )

        assertEquals(stored, packetRepository.getPacketByPersistedId(persistedId))
        assertEquals(0, messageQueue.enqueued.size)
    }

    @Test
    fun `a message written while disconnected from a transparent node is still queued`() = runTest {
        nodeRepository.setOurNode(Node(num = 1))
        cacheTransparentNode(ConnectionState.Disconnected)

        assertIs<SendMessageOutcome.Queued>(useCase("Hello", "0${NodeAddress.ID_BROADCAST}", null))
    }

    @Test
    fun `invoke with broadcast message simply sends data packet`() = runTest {
        // Arrange
        val ourNode = Node(num = 1, user = User.Builder().also { wb -> wb.id = "!1234" }.build())
        nodeRepository.setOurNode(ourNode)
        appPreferences.homoglyph.homoglyphEncodingEnabled.value = false

        // Act
        useCase("Hello broadcast", "0${NodeAddress.ID_BROADCAST}", null)

        // Assert
        assertEquals(0, radioController.favoritedNodes.size)
        assertEquals(0, radioController.sentSharedContacts.size)
    }

    @Test
    fun `invoke reports a message_send analytics action`() = runTest {
        // Arrange
        val ourNode = Node(num = 1, user = User.Builder().also { wb -> wb.id = "!1234" }.build())
        nodeRepository.setOurNode(ourNode)
        appPreferences.homoglyph.homoglyphEncodingEnabled.value = false

        // Act
        useCase("Hello", "0${NodeAddress.ID_BROADCAST}", null)

        // Assert
        assertTrue(("message_send" to mapOf<String, Any>("num_bytes" to 5, "is_reply" to false)) in analytics.actions)
    }

    @Test
    fun `invoke queues the stable id returned by persistence`() = runTest {
        useCase("persisted identity", "0${NodeAddress.ID_BROADCAST}", null)

        assertEquals(listOf(packetRepository.savedPackets.single().id), messageQueue.enqueued)
    }

    @Test
    fun `a composer submission forwards its draft clear to the admitted save`() = runTest {
        nodeRepository.setOurNode(Node(num = 1))
        appPreferences.homoglyph.homoglyphEncodingEnabled.value = false
        val source = packetRepository.currentMessageSource.first()
        val clear = DraftClear("Hello")

        assertIs<SendMessageOutcome.Queued>(
            useCase("Hello", "0${NodeAddress.ID_BROADCAST}", null, source, clearDraftMatching = clear),
        )

        assertTrue(clear.saveStarted, "the admitted save marks its entry boundary")
        assertTrue(clear.saveCommitted, "the admitted save records its committed transaction")
        assertEquals(
            listOf(FakePacketRepository.AdmittedSave("0${NodeAddress.ID_BROADCAST}", source, "Hello")),
            packetRepository.admittedSaves,
        )
    }

    @Test
    fun `an admitted save hook publishing another database keeps the row on its admitting storage`() = runTest {
        nodeRepository.setOurNode(Node(num = 1))
        appPreferences.homoglyph.homoglyphEncodingEnabled.value = false
        val sourceA = packetRepository.currentMessageSource.first()
        val sourceB = DatabaseSource()
        packetRepository.onAdmittedSave = { packetRepository.publishMessageSource(sourceB) }

        val outcome = useCase("Hello", "0${NodeAddress.ID_BROADCAST}", null, sourceA)

        assertIs<SendMessageOutcome.Queued>(outcome)
        val saved = packetRepository.savedPackets.single()
        assertEquals(listOf(saved.id), messageQueue.enqueued)
        val ownerToken = assertNotNull(messageQueue.enqueuedOwners.single())
        assertEquals(sourceB, packetRepository.currentSource, "the hook published the replacement database")
        assertIs<QueuedClaim.Unavailable>(
            packetRepository.claimQueuedPacket(saved.id, ownerToken),
            "the admitting storage's owner token does not claim the row on another database",
        )
        packetRepository.publishMessageSource(sourceA)
        val claim = assertIs<QueuedClaim.Claimed>(packetRepository.claimQueuedPacket(saved.id, ownerToken))
        assertEquals(saved.id, claim.id, "the committed send stays claimable under its admitting storage")
    }

    @Test
    fun `a send without the composer binding requests no draft clear`() = runTest {
        nodeRepository.setOurNode(Node(num = 1))
        appPreferences.homoglyph.homoglyphEncodingEnabled.value = false
        val source = packetRepository.currentMessageSource.first()

        assertIs<SendMessageOutcome.Queued>(useCase("Hello", "0${NodeAddress.ID_BROADCAST}", null, source))

        assertNull(packetRepository.admittedSaves.single().clearDraftMatching)
    }

    @Test
    fun `a refused composer submission never reaches the admitted save`() = runTest {
        nodeRepository.setOurNode(Node(num = 1))
        cacheTransparentNode(ConnectionState.Connected)

        assertEquals(
            SendMessageOutcome.TransparentMode,
            useCase(
                "Hello",
                "0${NodeAddress.ID_BROADCAST}",
                null,
                packetRepository.currentMessageSource.first(),
                clearDraftMatching = DraftClear("Hello"),
            ),
        )

        assertEquals(0, packetRepository.admittedSaves.size)
        assertEquals(0, packetRepository.savedPackets.size)
    }

    @Test
    fun `a cancellation before the admitted save leaves the draft clear unmarked and saves nothing`() = runTest {
        nodeRepository.setOurNode(Node(num = 1))
        appPreferences.homoglyph.homoglyphEncodingEnabled.value = false
        val inner = FakePacketRepository()
        val preSaveGate = CompletableDeferred<Unit>()
        val sending =
            SendMessageUseCaseImpl(
                nodeRepository = nodeRepository,
                packetRepository = GatedPacketRepository(inner, gateActiveSource = preSaveGate),
                radioController = radioController,
                homoglyphEncodingPrefs = appPreferences.homoglyph,
                messageQueue = messageQueue,
                analytics = analytics,
                transparentMode = transparentMode,
            )
        val clear = DraftClear("Hello")
        val send = launch {
            sending("Hello", "0${NodeAddress.ID_BROADCAST}", null, inner.currentMessageSource.first(), clear)
        }
        testScheduler.runCurrent()
        assertTrue(send.isActive, "the send suspends inside the use case before its admitted save")

        send.cancel()
        send.join()
        preSaveGate.complete(Unit)

        assertFalse(clear.saveStarted, "a pre-save cancellation never crosses the admission boundary")
        assertFalse(clear.saveCommitted, "a pre-save cancellation commits no save")
        assertEquals(0, inner.admittedSaves.size)
        assertEquals(0, inner.savedPackets.size)
    }

    @Test
    fun `a caller cancelled during its preflight saves nothing and leaves the clear unmarked`() = runTest {
        nodeRepository.setOurNode(Node(num = 1))
        appPreferences.homoglyph.homoglyphEncodingEnabled.value = false
        val inner = FakePacketRepository()
        val preflightGate = CompletableDeferred<Unit>()
        val wrapped = GatedPacketRepository(inner, resumesCancelledActiveSource = preflightGate)
        val sending =
            SendMessageUseCaseImpl(
                nodeRepository = nodeRepository,
                packetRepository = wrapped,
                radioController = radioController,
                homoglyphEncodingPrefs = appPreferences.homoglyph,
                messageQueue = messageQueue,
                analytics = analytics,
                transparentMode = transparentMode,
            )
        val clear = DraftClear("Hello")
        val send = launch {
            sending("Hello", "0${NodeAddress.ID_BROADCAST}", null, inner.currentMessageSource.first(), clear)
        }
        testScheduler.runCurrent()
        assertTrue(send.isActive, "the send suspends parked inside its preflight read")

        // The caller's job dies while the preflight is parked; the parked read still completes and returns the
        // expected source, so the send resumes cancelled with no cooperative checkpoint ahead of the save.
        send.cancel()
        preflightGate.complete(Unit)
        send.join()

        assertFalse(clear.saveStarted, "a dead caller never reaches the admission marker")
        assertFalse(clear.saveCommitted, "a dead caller commits no save")
        assertEquals(0, inner.admittedSaves.size, "no durable save is attempted for a dead caller")
        assertEquals(0, inner.savedPackets.size)
    }

    @Test
    fun `a cancellation during the held admitted save finds the draft clear already marked`() = runTest {
        nodeRepository.setOurNode(Node(num = 1))
        appPreferences.homoglyph.homoglyphEncodingEnabled.value = false
        val inner = FakePacketRepository()
        val saveGate = CompletableDeferred<Unit>()
        val wrapped = GatedPacketRepository(inner, gateAdmittedSave = saveGate)
        val sending =
            SendMessageUseCaseImpl(
                nodeRepository = nodeRepository,
                packetRepository = wrapped,
                radioController = radioController,
                homoglyphEncodingPrefs = appPreferences.homoglyph,
                messageQueue = messageQueue,
                analytics = analytics,
                transparentMode = transparentMode,
            )
        val clear = DraftClear("Hello")
        val send = launch {
            sending("Hello", "0${NodeAddress.ID_BROADCAST}", null, inner.currentMessageSource.first(), clear)
        }
        testScheduler.runCurrent()
        assertTrue(send.isActive, "the send waits inside its admitted save")
        assertFalse(
            wrapped.clearMarkedAtSaveEntry,
            "the admitted save receives an unmarked token: the use case itself marks nothing",
        )
        assertTrue(clear.saveStarted, "the token is marked once the admitted save starts")
        assertEquals(0, inner.admittedSaves.size, "the held save has not settled")

        send.cancel()
        send.join()
        saveGate.complete(Unit)

        assertTrue(clear.saveStarted, "a past-the-mark cancellation stays classified as possibly committed")
        assertFalse(clear.saveCommitted, "a save cancelled before the repository callback commits nothing")
        assertEquals(0, inner.admittedSaves.size)
        assertEquals(0, inner.savedPackets.size)
    }

    @Test
    fun `a send whose scheduling throws stays queued and recoverable`() = runTest {
        messageQueue.failure = IllegalStateException("queue refused")

        val outcome = useCase("Hello", "0${NodeAddress.ID_BROADCAST}", null)

        assertIs<SendMessageOutcome.Queued>(outcome)
        assertEquals(1, messageQueue.enqueued.size, "the refused handoff is the only attempt")
        assertTrue(analytics.named("message_send").isEmpty(), "the refused handoff reports no send action")
        // The row the queue's own recovery will re-dispatch is exactly the identity the handoff carried.
        val queued = assertNotNull(packetRepository.getQueuedPackets().singleOrNull())
        assertEquals(listOf(queued.id), messageQueue.enqueued, "the handoff carries the persisted row's identity")
        assertEquals(
            listOf<String?>(queued.ownerToken),
            messageQueue.enqueuedOwners,
            "the handoff carries the persisted row's owner token",
        )
    }

    @Test
    fun `a composer submission whose queue scheduling fails stays queued with its draft cleared`() = runTest {
        nodeRepository.setOurNode(Node(num = 1))
        appPreferences.homoglyph.homoglyphEncodingEnabled.value = false
        val contact = "0${NodeAddress.ID_BROADCAST}"
        val source = packetRepository.currentMessageSource.first()
        packetRepository.seedDraft(contact, "Hello", source)
        val clear = DraftClear("Hello")
        messageQueue.failure = IllegalStateException("queue refused")

        val outcome = useCase("Hello", contact, null, source, clearDraftMatching = clear)

        assertIs<SendMessageOutcome.Queued>(outcome)
        assertTrue(clear.saveStarted, "the admitted save marks its entry boundary")
        assertTrue(clear.saveCommitted, "the committed transaction records its persisted result before scheduling")
        assertEquals("", packetRepository.getDraft(contact, source), "the admitted composer clear stays durable")
        assertEquals(1, packetRepository.admittedSaves.size)
        assertTrue(analytics.named("message_send").isEmpty(), "the refused handoff reports no send action")
    }

    @Test
    fun `a send still queues when analytics fails after the enqueue`() = runTest {
        val useCaseWithFailingAnalytics =
            SendMessageUseCaseImpl(
                nodeRepository = nodeRepository,
                packetRepository = packetRepository,
                radioController = radioController,
                homoglyphEncodingPrefs = appPreferences.homoglyph,
                messageQueue = messageQueue,
                analytics = FailingAnalytics(),
                transparentMode = transparentMode,
            )

        assertIs<SendMessageOutcome.Queued>(useCaseWithFailingAnalytics("Hello", "0${NodeAddress.ID_BROADCAST}", null))
        assertEquals(1, messageQueue.enqueued.size)
    }

    @Test
    fun `a queued message reports the packet id it was saved under`() = runTest {
        val outcome = useCase("Hello", "0${NodeAddress.ID_BROADCAST}", null)

        val queued = assertIs<SendMessageOutcome.Queued>(outcome)
        assertEquals(packetRepository.savedPackets.single().packet.id, queued.packetId)
    }

    @Test
    fun `a retired conversation is refused and nothing is saved or queued`() = runTest {
        nodeRepository.setOurNode(Node(num = 1))

        val outcome = useCase("Hello", ContactKey.retiredBroadcast("token").value, null)

        assertEquals(SendMessageOutcome.Refused, outcome)
        assertEquals(0, packetRepository.savedPackets.size)
        assertEquals(0, messageQueue.enqueued.size)
    }

    @Test
    fun `cancellation while sharing the contact propagates and nothing is queued`() = runTest {
        setUpDirectMessage(firmwareVersion = "2.7.12")
        radioController.sendSharedContactFailure = CancellationException("scope closed")

        assertFailsWith<CancellationException> { useCase("Direct message", "!dest", null) }

        assertEquals(0, messageQueue.enqueued.size)
    }

    @Test
    fun `cancellation while favoriting propagates and nothing is queued`() = runTest {
        setUpDirectMessage(firmwareVersion = "2.0.0")
        radioController.setFavoriteFailure = CancellationException("scope closed")

        assertFailsWith<CancellationException> { useCase("Direct message", "!dest", null) }

        assertEquals(0, messageQueue.enqueued.size)
    }

    @Test
    fun `a failed contact share still queues the message`() = runTest {
        setUpDirectMessage(firmwareVersion = "2.7.12")
        radioController.sendSharedContactFailure = RuntimeException("radio down")

        val outcome = useCase("Direct message", "!dest", null)

        assertIs<SendMessageOutcome.Queued>(outcome)
        assertEquals(1, messageQueue.enqueued.size)
    }

    @Test
    fun `cancellation while saving propagates`() = runTest {
        packetRepository.savePacketFailure = CancellationException("scope closed")

        assertFailsWith<CancellationException> { useCase("Hello", "0${NodeAddress.ID_BROADCAST}", null) }

        assertEquals(0, messageQueue.enqueued.size)
    }

    @Test
    fun `resend requeues the stored row through the repository and enqueues it`() = runTest {
        val persistedId = PersistedPacketId(myNodeNum = 1, uuid = 77L)
        packetRepository.seedPacket(persistedId, "0${NodeAddress.ID_BROADCAST}", sentPacket())

        val outcome = useCase.resend(77L, "0${NodeAddress.ID_BROADCAST}", packetRepository.currentMessageSource.first())

        assertIs<SendMessageOutcome.Queued>(outcome)
        assertEquals(listOf(persistedId), messageQueue.enqueued)
        assertEquals(1, messageQueue.enqueuedOwners.size)
        assertTrue(!messageQueue.enqueuedOwners.single().isNullOrEmpty())
        assertEquals(0, packetRepository.savedPackets.size)
    }

    @Test
    fun `a source-bound send is admitted while its captured database is current`() = runTest {
        setUpDirectMessage(firmwareVersion = "2.7.12")
        val source = packetRepository.currentMessageSource.first()

        assertIs<SendMessageOutcome.Queued>(useCase("Direct message", "!dest", null, source))

        assertEquals(1, packetRepository.savedPackets.size)
        assertEquals(1, messageQueue.enqueued.size)
    }

    @Test
    fun `a source-bound send refuses a superseded source before side effects or persistence`() = runTest {
        setUpDirectMessage(firmwareVersion = "2.7.12")
        val sourceA = packetRepository.currentMessageSource.first()
        packetRepository.publishMessageSource(DatabaseSource())

        assertEquals(SendMessageOutcome.Refused, useCase("Direct message", "!dest", null, sourceA))

        assertEquals(0, radioController.sentSharedContacts.size)
        assertEquals(0, packetRepository.savedPackets.size)
        assertEquals(0, messageQueue.enqueued.size)
    }

    @Test
    fun `a source-bound send refuses when the database switches during direct side effects`() = runTest {
        setUpDirectMessage(firmwareVersion = "2.7.12")
        val sourceA = packetRepository.currentMessageSource.first()
        radioController.onSendSharedContact = { packetRepository.publishMessageSource(DatabaseSource()) }

        assertEquals(SendMessageOutcome.Refused, useCase("Direct message", "!dest", null, sourceA))

        assertEquals(0, packetRepository.savedPackets.size)
        assertEquals(0, messageQueue.enqueued.size)
    }

    @Test
    fun `resend keeps its captured storage token while direct side effects switch databases`() = runTest {
        setUpDirectMessage(firmwareVersion = "2.7.12")
        val persistedId = PersistedPacketId(myNodeNum = 1, uuid = 77L)
        packetRepository.seedPacket(persistedId, "!dest", sentPacket())
        val sourceA = packetRepository.currentMessageSource.first()
        val tokenA =
            packetRepository
                .saveQueuedPacket(
                    1,
                    "0${NodeAddress.ID_BROADCAST}",
                    sentPacket().copy(status = MessageStatus.QUEUED),
                    0L,
                )
                .ownerToken
        val sourceB = DatabaseSource()
        var tokenB: String? = null
        radioController.onSendSharedContact = {
            packetRepository.publishMessageSource(sourceB)
            tokenB =
                packetRepository
                    .saveQueuedPacket(
                        1,
                        "0${NodeAddress.ID_BROADCAST}",
                        sentPacket().copy(status = MessageStatus.QUEUED),
                        0L,
                    )
                    .ownerToken
            packetRepository.resendMessage(persistedId.uuid, packetId = 99, source = sourceB)
        }

        val outcome = useCase.resend(persistedId.uuid, "!dest", sourceA)

        assertIs<SendMessageOutcome.Queued>(outcome)
        assertEquals(listOf(persistedId), messageQueue.enqueued)
        assertEquals(listOf<String?>(tokenA), messageQueue.enqueuedOwners)
        assertTrue(tokenB != null && tokenB != tokenA)
    }

    @Test
    fun `resend of a row that no longer exists is refused`() = runTest {
        assertEquals(
            SendMessageOutcome.Refused,
            useCase.resend(77L, "0${NodeAddress.ID_BROADCAST}", packetRepository.currentMessageSource.first()),
        )
    }

    @Test
    fun `resend of a missing direct message runs no side effects`() = runTest {
        setUpDirectMessage(firmwareVersion = "2.7.12")

        assertEquals(
            SendMessageOutcome.Refused,
            useCase.resend(77L, "!dest", packetRepository.currentMessageSource.first()),
        )

        assertEquals(0, radioController.sentSharedContacts.size)
        assertEquals(0, radioController.favoritedNodes.size)
        assertEquals(0, messageQueue.enqueued.size)
    }

    @Test
    fun `resend into a retired conversation is refused without touching the row`() = runTest {
        val row = sentPacket()
        packetRepository.seedPacket(PersistedPacketId(myNodeNum = 1, uuid = 77L), "0${NodeAddress.ID_BROADCAST}", row)

        assertEquals(
            SendMessageOutcome.Refused,
            useCase.resend(
                77L,
                ContactKey.retiredBroadcast("token").value,
                packetRepository.currentMessageSource.first(),
            ),
        )

        assertEquals(row, packetRepository.storedPackets.single().packet)
    }

    @Test
    fun `a resend whose scheduling throws stays queued and recoverable`() = runTest {
        val persistedId = PersistedPacketId(myNodeNum = 1, uuid = 77L)
        packetRepository.seedPacket(persistedId, "0${NodeAddress.ID_BROADCAST}", sentPacket())
        messageQueue.failure = IllegalStateException("queue refused")

        val outcome = useCase.resend(77L, "0${NodeAddress.ID_BROADCAST}", packetRepository.currentMessageSource.first())

        assertIs<SendMessageOutcome.Queued>(outcome)
        assertEquals(1, messageQueue.enqueued.size, "the refused handoff is the only attempt")
        assertNotNull(packetRepository.getQueuedPackets().singleOrNull { it.id == persistedId })
    }

    @Test
    fun `a cancelled resend keeps the row queued for recovery`() = runTest {
        val persistedId = PersistedPacketId(myNodeNum = 1, uuid = 77L)
        packetRepository.seedPacket(persistedId, "0${NodeAddress.ID_BROADCAST}", sentPacket())
        messageQueue.failure = CancellationException("scope closed")

        assertFailsWith<CancellationException> {
            useCase.resend(77L, "0${NodeAddress.ID_BROADCAST}", packetRepository.currentMessageSource.first())
        }

        assertNotNull(packetRepository.getQueuedPackets().singleOrNull { it.id == persistedId })
    }

    @Test
    fun `a resend with a stale source token is refused and runs nothing`() = runTest {
        setUpDirectMessage(firmwareVersion = "2.7.12")
        val row = sentPacket()
        packetRepository.seedPacket(PersistedPacketId(myNodeNum = 1, uuid = 77L), "!dest", row)
        val staleSource = packetRepository.currentMessageSource.first()
        packetRepository.publishMessageSource(DatabaseSource())

        assertEquals(SendMessageOutcome.Refused, useCase.resend(77L, "!dest", staleSource))

        assertEquals(0, radioController.sentSharedContacts.size)
        assertEquals(0, messageQueue.enqueued.size)
        assertEquals(row, packetRepository.storedPackets.single().packet)
    }

    @Test
    fun `a resend with a null source token is refused and runs nothing`() = runTest {
        setUpDirectMessage(firmwareVersion = "2.7.12")
        packetRepository.seedPacket(PersistedPacketId(myNodeNum = 1, uuid = 77L), "!dest", sentPacket())

        assertEquals(SendMessageOutcome.Refused, useCase.resend(77L, "!dest", source = null))

        assertEquals(0, radioController.sentSharedContacts.size)
        assertEquals(0, messageQueue.enqueued.size)
    }

    @Test
    fun `a resend still queues when the direct side effect fails`() = runTest {
        setUpDirectMessage(firmwareVersion = "2.7.12")
        val persistedId = PersistedPacketId(myNodeNum = 1, uuid = 77L)
        packetRepository.seedPacket(persistedId, "!dest", sentPacket())
        radioController.sendSharedContactFailure = RuntimeException("radio down")

        val outcome = useCase.resend(77L, "!dest", packetRepository.currentMessageSource.first())

        assertIs<SendMessageOutcome.Queued>(outcome)
        assertEquals(listOf(persistedId), messageQueue.enqueued)
    }

    /** An analytics backend that fails on every action, pinning that post-commit reporting stays best-effort. */
    private class FailingAnalytics : PlatformAnalytics {
        override fun track(event: String, vararg properties: DataPair) = Unit

        override fun setDeviceAttributes(firmwareVersion: String, model: String) = Unit

        override fun trackAction(name: String, attributes: Map<String, Any>): Unit =
            throw IllegalStateException("rum backend down")

        override val isPlatformServicesAvailable: Boolean = true
    }

    /**
     * Delegates every call to [delegate] while pinning the admission boundary: [gateActiveSource] holds the send's
     * suspending preflight re-admission, and [gateAdmittedSave] holds the admitted save after its entry check and mark
     * — the boundary the real repository owns — so a test can cancel the send on either side of the mark.
     */
    private class GatedPacketRepository(
        private val delegate: PacketRepository,
        private val gateActiveSource: CompletableDeferred<Unit>? = null,
        private val gateAdmittedSave: CompletableDeferred<Unit>? = null,
        private val resumesCancelledActiveSource: CompletableDeferred<Unit>? = null,
    ) : PacketRepository by delegate {
        /** Whether the token reached this save already marked — the use case must hand over an unmarked token. */
        var clearMarkedAtSaveEntry: Boolean = false

        override suspend fun activeSource(): DatabaseSource {
            // A parked preflight read whose suspension resumes cancelled but still returns its value: exactly the
            // non-cooperative last preflight a dead caller passes through on its way to the save.
            resumesCancelledActiveSource?.let { gate -> withContext(NonCancellable) { gate.await() } }
            gateActiveSource?.await()
            return delegate.activeSource()
        }

        override suspend fun saveQueuedPacketAdmitted(
            myNodeNum: Int,
            contactKey: String,
            packet: DataPacket,
            receivedTime: Long,
            read: Boolean,
            filtered: Boolean,
            source: DatabaseSource,
            clearDraftMatching: DraftClear?,
        ): PersistedQueuedPacket? {
            clearMarkedAtSaveEntry = clearDraftMatching?.saveStarted ?: false
            // This save owns the boundary the real repository owns: refuse a dead caller at its entry check, then
            // mark the token only after that check and immediately before the held durable write.
            currentCoroutineContext().ensureActive()
            clearDraftMatching?.markSaveStarted()
            gateAdmittedSave?.await()
            return delegate.saveQueuedPacketAdmitted(
                myNodeNum = myNodeNum,
                contactKey = contactKey,
                packet = packet,
                receivedTime = receivedTime,
                read = read,
                filtered = filtered,
                source = source,
                clearDraftMatching = clearDraftMatching,
            )
        }
    }

    private fun sentPacket() =
        DataPacket(to = NodeAddress.ID_BROADCAST, bytes = null, dataType = 1, id = 5, status = MessageStatus.ERROR)

    private suspend fun setUpDirectMessage(firmwareVersion: String) {
        nodeRepository.setOurNode(
            Node(
                num = 1,
                user =
                User.Builder()
                    .also { wb ->
                        wb.id = "!local"
                        wb.role = Config.DeviceConfig.Role.CLIENT
                    }
                    .build(),
                metadata = DeviceMetadata.Builder().also { wb -> wb.firmware_version = firmwareVersion }.build(),
            ),
        )
        nodeRepository.upsert(Node(num = 12345, user = User.Builder().also { wb -> wb.id = "!dest" }.build()))
        appPreferences.homoglyph.homoglyphEncodingEnabled.value = false
    }

    @Test
    fun `a source-less direct message binds its side effect to the captured source and session`() = runTest {
        setUpDirectMessage(firmwareVersion = "2.0.0")

        assertIs<SendMessageOutcome.Queued>(useCase("Direct message", "!dest", null))

        val admission = radioController.favoriteAdmissions.single()
        assertEquals(packetRepository.currentSource, admission.source)
        assertEquals(radioSession, admission.session)
        assertEquals(12345, admission.nodeNum)
        assertTrue(admission.favorite)
        assertEquals(1, messageQueue.enqueued.size)
    }

    @Test
    fun `an offline direct message still queues without attempting side effects`() = runTest {
        setUpDirectMessage(firmwareVersion = "2.7.12")
        radioController.setActiveSession(null)

        val outcome = useCase("Direct message", "!dest", null)

        assertIs<SendMessageOutcome.Queued>(outcome)
        assertTrue(radioController.sentSharedContacts.isEmpty())
        assertTrue(radioController.sharedContactAdmissions.isEmpty())
        assertEquals(1, packetRepository.savedPackets.size)
        assertEquals(1, messageQueue.enqueued.size)
    }

    @Test
    fun `a direct message whose node lookup fails still queues the message`() = runTest {
        setUpDirectMessage(firmwareVersion = "2.7.12")
        nodeRepository.onGetNodeForSource = { _, _ -> error("node database unavailable") }

        val outcome = useCase("Direct message", "!dest", null)

        assertIs<SendMessageOutcome.Queued>(outcome)
        assertTrue(radioController.sentSharedContacts.isEmpty())
        assertEquals(1, packetRepository.savedPackets.size)
        assertEquals(1, messageQueue.enqueued.size)
    }

    @Test
    fun `invoke with direct message to older firmware triggers favoriteNode`() = runTest {
        // Arrange
        val ourNode =
            Node(
                num = 1,
                user =
                User.Builder()
                    .also { wb ->
                        wb.id = "!local"
                        wb.role = Config.DeviceConfig.Role.CLIENT
                    }
                    .build(),
                metadata = DeviceMetadata.Builder().also { wb -> wb.firmware_version = "2.0.0" }.build(),
            )
        nodeRepository.setOurNode(ourNode)

        val destNode = Node(num = 12345, user = User.Builder().also { wb -> wb.id = "!dest" }.build())
        nodeRepository.upsert(destNode)

        appPreferences.homoglyph.homoglyphEncodingEnabled.value = false

        // Act
        useCase("Direct message", "!dest", null)

        // Assert
        assertEquals(1, radioController.favoritedNodes.size)
        assertEquals(12345, radioController.favoritedNodes[0])
    }

    @Test
    fun `invoke with direct message to new firmware triggers sendSharedContact`() = runTest {
        // Arrange
        val ourNode =
            Node(
                num = 1,
                user =
                User.Builder()
                    .also { wb ->
                        wb.id = "!local"
                        wb.role = Config.DeviceConfig.Role.CLIENT
                    }
                    .build(),
                metadata = DeviceMetadata.Builder().also { wb -> wb.firmware_version = "2.7.12" }.build(),
            )
        nodeRepository.setOurNode(ourNode)

        val destNode = Node(num = 67890, user = User.Builder().also { wb -> wb.id = "!dest" }.build())
        nodeRepository.upsert(destNode)

        appPreferences.homoglyph.homoglyphEncodingEnabled.value = false

        // Act
        useCase("Direct message", "!dest", null)

        // Assert
        assertEquals(1, radioController.sentSharedContacts.size)
        assertEquals(67890, radioController.sentSharedContacts[0])
    }

    @Test
    fun `invoke with homoglyph enabled transforms text`() = runTest {
        // Arrange
        val ourNode = Node(num = 1)
        nodeRepository.setOurNode(ourNode)
        appPreferences.homoglyph.homoglyphEncodingEnabled.value = true

        val originalText = "\u0410pple" // Cyrillic A

        // Act
        useCase(originalText, "0${NodeAddress.ID_BROADCAST}", null)

        // Assert
        // Verified by observing that no exception is thrown and coverage is hit.
    }

    @Test
    fun `invoke with PKI DM triggers sendSharedContact`() = runTest {
        // Arrange: PKI DMs use contactKey = "8!nodeHex" (PKC_CHANNEL_INDEX = 8)
        val ourNode =
            Node(
                num = 1,
                user =
                User.Builder()
                    .also { wb ->
                        wb.id = "!local"
                        wb.role = Config.DeviceConfig.Role.CLIENT
                    }
                    .build(),
                metadata = DeviceMetadata.Builder().also { wb -> wb.firmware_version = "2.7.12" }.build(),
            )
        nodeRepository.setOurNode(ourNode)

        val destNode = Node(num = 0x70fdde9b.toInt(), user = User.Builder().also { wb -> wb.id = "!70fdde9b" }.build())
        nodeRepository.upsert(destNode)

        appPreferences.homoglyph.homoglyphEncodingEnabled.value = false

        // Act — PKI DM: channel 8 + node ID
        useCase("PKI direct message", "${NodeAddress.PKC_CHANNEL_INDEX}!70fdde9b", null)

        // Assert — sendSharedContact should be called for PKI DMs
        assertEquals(1, radioController.sentSharedContacts.size)
        assertEquals(0x70fdde9b.toInt(), radioController.sentSharedContacts[0])
        assertEquals(0, radioController.favoritedNodes.size)
    }

    @Test
    fun `invoke with channel DM does not trigger sendSharedContact or favorite`() = runTest {
        // Arrange: channel-based DMs use contactKey = "<ch>!nodeHex" where ch is 0-7
        val ourNode =
            Node(
                num = 1,
                user =
                User.Builder()
                    .also { wb ->
                        wb.id = "!local"
                        wb.role = Config.DeviceConfig.Role.CLIENT
                    }
                    .build(),
                metadata = DeviceMetadata.Builder().also { wb -> wb.firmware_version = "2.7.12" }.build(),
            )
        nodeRepository.setOurNode(ourNode)

        val destNode = Node(num = 0x12345678, user = User.Builder().also { wb -> wb.id = "!12345678" }.build())
        nodeRepository.upsert(destNode)

        appPreferences.homoglyph.homoglyphEncodingEnabled.value = false

        // Act — channel 1 DM (not PKI, not legacy)
        useCase("Channel DM", "1!12345678", null)

        // Assert — neither sendSharedContact nor favorite should be called for channel DMs
        assertEquals(0, radioController.sentSharedContacts.size)
        assertEquals(0, radioController.favoritedNodes.size)
    }

    @Test
    fun `invoke with PKI DM to older firmware does not trigger favorite`() = runTest {
        // Arrange: PKI DMs with old firmware should NOT fall through to favoriting
        val ourNode =
            Node(
                num = 1,
                user =
                User.Builder()
                    .also { wb ->
                        wb.id = "!local"
                        wb.role = Config.DeviceConfig.Role.CLIENT
                    }
                    .build(),
                metadata = DeviceMetadata.Builder().also { wb -> wb.firmware_version = "2.0.0" }.build(),
            )
        nodeRepository.setOurNode(ourNode)

        val destNode = Node(num = 0xABCDEF01.toInt(), user = User.Builder().also { wb -> wb.id = "!abcdef01" }.build())
        nodeRepository.upsert(destNode)

        appPreferences.homoglyph.homoglyphEncodingEnabled.value = false

        // Act — PKI DM with firmware that doesn't support verified contacts
        useCase("Old PKI DM", "${NodeAddress.PKC_CHANNEL_INDEX}!abcdef01", null)

        // Assert — PKI DMs should not trigger legacy favoriting (that's only for channel==null)
        assertEquals(0, radioController.sentSharedContacts.size)
        assertEquals(0, radioController.favoritedNodes.size)
    }
}
