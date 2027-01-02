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

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import okio.ByteString
import okio.ByteString.Companion.toByteString
import org.meshtastic.core.common.di.asServiceScope
import org.meshtastic.core.common.state.RadioOperationLock
import org.meshtastic.core.model.DataPacket
import org.meshtastic.core.model.DatabaseSource
import org.meshtastic.core.model.MessageStatus
import org.meshtastic.core.model.Node
import org.meshtastic.core.repository.PersistedPacketId
import org.meshtastic.core.repository.RadioSessionContext
import org.meshtastic.core.repository.TransparentModeController
import org.meshtastic.core.repository.usecase.SendMessageOutcome
import org.meshtastic.core.repository.usecase.SendMessageUseCaseImpl
import org.meshtastic.core.testing.admin.FakeAdminApi
import org.meshtastic.core.testing.database.FakeDatabaseManager
import org.meshtastic.core.testing.location.FakeMeshLocationManager
import org.meshtastic.core.testing.message.FakeMessageQueue
import org.meshtastic.core.testing.node.FakeNeighborInfoHandler
import org.meshtastic.core.testing.node.FakeNodeManager
import org.meshtastic.core.testing.node.FakeNodeRepository
import org.meshtastic.core.testing.node.FakeTracerouteHandler
import org.meshtastic.core.testing.packet.FakeMeshDataHandler
import org.meshtastic.core.testing.packet.FakePacketHandler
import org.meshtastic.core.testing.packet.FakePacketRepository
import org.meshtastic.core.testing.platform.FakeMeshNotificationManager
import org.meshtastic.core.testing.platform.FakePlatformAnalytics
import org.meshtastic.core.testing.prefs.FakeHomoglyphPrefs
import org.meshtastic.core.testing.prefs.FakeMeshPrefs
import org.meshtastic.core.testing.prefs.FakeUiPrefs
import org.meshtastic.core.testing.radio.FakeRadioConfigRepository
import org.meshtastic.core.testing.radio.FakeRadioController
import org.meshtastic.core.testing.radio.FakeRadioInterfaceService
import org.meshtastic.core.testing.radio.FakeServiceRepository
import org.meshtastic.proto.Config
import org.meshtastic.proto.DeviceMetadata
import org.meshtastic.proto.DeviceMetrics
import org.meshtastic.proto.SharedContact
import org.meshtastic.proto.User
import org.meshtastic.sdk.AdminResult
import org.meshtastic.sdk.MeshtasticException
import org.meshtastic.sdk.NodeId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Drives the send use case through the real radio controller delegates, session admin, and node manager against a
 * session-aware radio fake. Each suspension family is gated deterministically while the database or session moves,
 * proving admin commands stay with the captured session and payload and never reach the replacement.
 */
class DirectMessageSideEffectAdmissionTest {

    @Test
    fun `legacy source-bound send favorites the captured session admin and local node`() = runTest {
        val fixture = fixture(firmwareVersion = LEGACY_FIRMWARE)

        val outcome = fixture.send.invoke("Hello", CONTACT, null, fixture.sourceA)

        assertIs<SendMessageOutcome.Queued>(outcome)
        assertEquals(listOf("favorite:$DEST_NUM:true"), fixture.adminA.commands)
        assertTrue(fixture.adminB.commands.isEmpty())
        assertTrue(fixture.nodeRepository.nodeDBbyNum.value.getValue(DEST_NUM).isFavorite)
        assertTrue(fixture.nodeManager.nodeDBbyNodeNum.getValue(DEST_NUM).isFavorite)
        assertEquals(1, fixture.messageQueue.enqueued.size)
        assertEquals(1, fixture.analytics.actions.count { it.first == "message_send" })
    }

    @Test
    fun `legacy source-bound favorite on a cached contact preserves stored fields without a full row write`() =
        runTest {
            val fixture = fixture(firmwareVersion = LEGACY_FIRMWARE)
            val stored = storedContact(longName = "Contact A", lastHeard = 1_234, batteryLevel = 77)
            fixture.nodeRepository.setNodes(listOf(stored))
            fixture.nodeManager.setNodes(listOf(stored))

            val outcome = fixture.send.invoke("Hello", CONTACT, null, fixture.sourceA)

            assertIs<SendMessageOutcome.Queued>(outcome)
            assertEquals(listOf("favorite:$DEST_NUM:true"), fixture.adminA.commands)
            assertStoredContact(fixture.nodeRepository.nodeDBbyNum.value.getValue(DEST_NUM), stored, favorite = true)
            assertStoredContact(fixture.nodeManager.nodeDBbyNodeNum.getValue(DEST_NUM), stored, favorite = true)
            assertTrue(fixture.nodeRepository.upserted.isEmpty())
            assertTrue(fixture.nodeManager.sessionNodeUpdates.isEmpty())
            assertTrue(fixture.nodeManager.nodeUpdates.isEmpty())
        }

    @Test
    fun `legacy source-bound favorite on an evicted contact keeps stored fields without recreating cache`() = runTest {
        val fixture = fixture(firmwareVersion = LEGACY_FIRMWARE)
        val stored = storedContact(longName = "Contact A", lastHeard = 1_234, batteryLevel = 77)
        fixture.nodeRepository.setNodes(listOf(stored))
        fixture.nodeManager.setNodes(emptyList())

        val outcome = fixture.send.invoke("Hello", CONTACT, null, fixture.sourceA)

        assertIs<SendMessageOutcome.Queued>(outcome)
        assertEquals(listOf("favorite:$DEST_NUM:true"), fixture.adminA.commands)
        assertStoredContact(fixture.nodeRepository.nodeDBbyNum.value.getValue(DEST_NUM), stored, favorite = true)
        assertNull(fixture.nodeManager.nodeDBbyNodeNum[DEST_NUM])
        assertTrue(fixture.nodeRepository.upserted.isEmpty())
        assertTrue(fixture.nodeManager.sessionNodeUpdates.isEmpty())
        assertTrue(fixture.nodeManager.nodeUpdates.isEmpty())
    }

    @Test
    fun `legacy source-bound favorite switched during the write leaves both stored contacts intact`() = runTest {
        val fixture = fixture(firmwareVersion = LEGACY_FIRMWARE)
        val storedA = storedContact(key = KEY_A, longName = "Contact A", lastHeard = 111, batteryLevel = 61)
        val storedB = storedContact(key = KEY_B, longName = "Contact B", lastHeard = 222, batteryLevel = 62)
        fixture.nodeRepository.setNodes(listOf(storedA))
        fixture.nodeManager.setNodes(listOf(storedA))
        val writeAttempts = mutableListOf<Triple<Int, Boolean, DatabaseSource>>()
        fixture.nodeRepository.onSetFavoriteForSource = { num, favorite, source ->
            writeAttempts += Triple(num, favorite, source)
            fixture.packetRepository.publishMessageSource(fixture.sourceB)
            fixture.nodeRepository.publishSource(fixture.sourceB)
            fixture.nodeRepository.setNodes(listOf(storedB))
            fixture.nodeManager.setNodes(listOf(storedB))
            fixture.radio.setActiveSession(fixture.sessionB, fixture.scope)
        }

        val outcome = fixture.send.invoke("Hello", CONTACT, null, fixture.sourceA)

        assertEquals(SendMessageOutcome.Refused, outcome)
        assertEquals(listOf(Triple(DEST_NUM, true, fixture.sourceA)), writeAttempts)
        assertEquals(listOf("favorite:$DEST_NUM:true"), fixture.adminA.commands)
        assertTrue(fixture.adminB.commands.isEmpty())
        assertStoredContact(fixture.nodeRepository.nodeDBbyNum.value.getValue(DEST_NUM), storedB, favorite = false)
        assertStoredContact(fixture.nodeManager.nodeDBbyNodeNum.getValue(DEST_NUM), storedB, favorite = false)
        assertTrue(fixture.nodeRepository.upserted.isEmpty())
        assertTrue(fixture.nodeManager.sessionNodeUpdates.isEmpty())
        assertTrue(fixture.nodeManager.nodeUpdates.isEmpty())
    }

    @Test
    fun `PKI source-bound send shares the captured source contact on the captured session admin`() = runTest {
        val fixture = fixture(firmwareVersion = PKI_FIRMWARE)

        val outcome = fixture.send.invoke("Hello", CONTACT, null, fixture.sourceA)

        assertIs<SendMessageOutcome.Queued>(outcome)
        assertEquals(listOf("contact:$DEST_NUM"), fixture.adminA.commands)
        assertTrue(fixture.adminB.commands.isEmpty())
        val shared = fixture.adminA.contacts.single()
        assertEquals(DEST_NUM, shared.node_num)
        assertEquals(KEY_A, shared.user?.public_key)
        assertEquals(1, fixture.messageQueue.enqueued.size)
        assertEquals(1, fixture.analytics.actions.count { it.first == "message_send" })
    }

    @Test
    fun `legacy send switched during node lookup skips the favorite and refuses the send`() = runTest {
        val fixture = fixture(firmwareVersion = LEGACY_FIRMWARE)
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        fixture.nodeRepository.onGetNodeForSource = { _, _ ->
            entered.complete(Unit)
            release.await()
        }

        val send = async { fixture.send.invoke("Hello", CONTACT, null, fixture.sourceA) }
        entered.await()
        fixture.switchToB()
        release.complete(Unit)

        assertEquals(SendMessageOutcome.Refused, send.await())
        assertTrue(fixture.adminA.commands.isEmpty())
        assertTrue(fixture.adminB.commands.isEmpty())
        assertFalse(fixture.nodeRepository.nodeDBbyNum.value.getValue(DEST_NUM).isFavorite)
        assertFalse(fixture.nodeManager.nodeDBbyNodeNum.getValue(DEST_NUM).isFavorite)
        assertTrue(fixture.packetRepository.savedPackets.isEmpty())
        assertTrue(fixture.messageQueue.enqueued.isEmpty())
    }

    @Test
    fun `PKI send switched during node lookup never pairs the replacement contact with the command`() = runTest {
        val fixture = fixture(firmwareVersion = PKI_FIRMWARE)
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        fixture.nodeRepository.onGetNodeForSource = { _, _ ->
            entered.complete(Unit)
            release.await()
        }

        val send = async { fixture.send.invoke("Hello", CONTACT, null, fixture.sourceA) }
        entered.await()
        fixture.switchToB()
        release.complete(Unit)

        assertEquals(SendMessageOutcome.Refused, send.await())
        assertTrue(fixture.adminA.commands.isEmpty())
        assertTrue(fixture.adminB.commands.isEmpty())
        assertTrue(fixture.adminA.contacts.isEmpty())
        assertTrue(fixture.adminB.contacts.isEmpty())
        assertTrue(fixture.packetRepository.savedPackets.isEmpty())
        assertTrue(fixture.messageQueue.enqueued.isEmpty())
    }

    @Test
    fun `legacy send switched during local favorite write keeps the admitted command off the moved database`() =
        runTest {
            val fixture = fixture(firmwareVersion = LEGACY_FIRMWARE)
            val entered = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            fixture.nodeRepository.onSetFavoriteForSource = { _, _, _ ->
                entered.complete(Unit)
                release.await()
            }

            val send = async { fixture.send.invoke("Hello", CONTACT, null, fixture.sourceA) }
            entered.await()
            fixture.switchToB()
            release.complete(Unit)

            assertEquals(SendMessageOutcome.Refused, send.await())
            // Admission precedes the local record: the favorite was already accepted by session A's own admin before
            // the write suspended, so the switch refuses the record without undoing or retargeting the command.
            assertEquals(listOf("favorite:$DEST_NUM:true"), fixture.adminA.commands)
            assertTrue(fixture.adminB.commands.isEmpty())
            assertFalse(fixture.nodeRepository.nodeDBbyNum.value.getValue(DEST_NUM).isFavorite)
            assertFalse(fixture.nodeManager.nodeDBbyNodeNum.getValue(DEST_NUM).isFavorite)
            assertTrue(fixture.packetRepository.savedPackets.isEmpty())
            assertTrue(fixture.messageQueue.enqueued.isEmpty())
        }

    @Test
    fun `a rejected favorite admission leaves the captured database and cache untouched`() = runTest {
        val fixture = fixture(firmwareVersion = LEGACY_FIRMWARE)
        fixture.adminA.onSetFavorite = { _, _ -> throw MeshtasticException.Transport("link rejected") }

        val outcome = fixture.send.invoke("Hello", CONTACT, null, fixture.sourceA)

        assertIs<SendMessageOutcome.Queued>(outcome)
        assertTrue(fixture.adminA.commands.isEmpty())
        assertTrue(fixture.adminB.commands.isEmpty())
        assertFalse(fixture.nodeRepository.nodeDBbyNum.value.getValue(DEST_NUM).isFavorite)
        assertFalse(fixture.nodeManager.nodeDBbyNodeNum.getValue(DEST_NUM).isFavorite)
        assertEquals(1, fixture.packetRepository.savedPackets.size)
        assertEquals(1, fixture.messageQueue.enqueued.size)
    }

    @Test
    fun `a source change after the node snapshot refuses the favorite even with the original session`() = runTest {
        val fixture = fixture(firmwareVersion = LEGACY_FIRMWARE)
        fixture.nodeRepository.onGetNodeForSource = { _, _ ->
            fixture.packetRepository.publishMessageSource(fixture.sourceB)
        }

        assertEquals(SendMessageOutcome.Refused, fixture.send.invoke("Hello", CONTACT, null, fixture.sourceA))
        assertTrue(fixture.adminA.commands.isEmpty())
        assertFalse(fixture.nodeRepository.nodeDBbyNum.value.getValue(DEST_NUM).isFavorite)
        assertFalse(fixture.nodeManager.nodeDBbyNodeNum.getValue(DEST_NUM).isFavorite)
    }

    @Test
    fun `legacy send with a replaced session during node lookup skips the favorite and still queues`() = runTest {
        val fixture = fixture(firmwareVersion = LEGACY_FIRMWARE)
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        fixture.nodeRepository.onGetNodeForSource = { _, _ ->
            entered.complete(Unit)
            release.await()
        }

        val send = async { fixture.send.invoke("Hello", CONTACT, null, fixture.sourceA) }
        entered.await()
        fixture.replaceSession()
        release.complete(Unit)

        assertIs<SendMessageOutcome.Queued>(send.await())
        assertTrue(fixture.adminA.commands.isEmpty())
        assertTrue(fixture.adminB.commands.isEmpty())
        assertFalse(fixture.nodeRepository.nodeDBbyNum.value.getValue(DEST_NUM).isFavorite)
        assertFalse(fixture.nodeManager.nodeDBbyNodeNum.getValue(DEST_NUM).isFavorite)
        assertEquals(1, fixture.packetRepository.savedPackets.size)
        assertEquals(1, fixture.messageQueue.enqueued.size)
    }

    @Test
    fun `PKI send with a replaced session during node lookup skips the share and still queues`() = runTest {
        val fixture = fixture(firmwareVersion = PKI_FIRMWARE)
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        fixture.nodeRepository.onGetNodeForSource = { _, _ ->
            entered.complete(Unit)
            release.await()
        }

        val send = async { fixture.send.invoke("Hello", CONTACT, null, fixture.sourceA) }
        entered.await()
        fixture.replaceSession()
        release.complete(Unit)

        assertIs<SendMessageOutcome.Queued>(send.await())
        assertTrue(fixture.adminA.commands.isEmpty())
        assertTrue(fixture.adminB.commands.isEmpty())
        assertTrue(fixture.adminB.contacts.isEmpty())
        assertEquals(1, fixture.packetRepository.savedPackets.size)
        assertEquals(1, fixture.messageQueue.enqueued.size)
    }

    @Test
    fun `legacy send switched during admin handoff leaves the replacement admin untouched`() = runTest {
        val fixture = fixture(firmwareVersion = LEGACY_FIRMWARE)
        fixture.adminA.onSetFavorite = { _, _ -> fixture.switchToB() }

        val outcome = fixture.send.invoke("Hello", CONTACT, null, fixture.sourceA)

        assertEquals(SendMessageOutcome.Refused, outcome)
        assertEquals(listOf("favorite:$DEST_NUM:true"), fixture.adminA.commands)
        assertTrue(fixture.adminB.commands.isEmpty())
        assertFalse(fixture.nodeRepository.nodeDBbyNum.value.getValue(DEST_NUM).isFavorite)
        assertFalse(fixture.nodeManager.nodeDBbyNodeNum.getValue(DEST_NUM).isFavorite)
        assertTrue(fixture.packetRepository.savedPackets.isEmpty())
        assertTrue(fixture.messageQueue.enqueued.isEmpty())
    }

    @Test
    fun `PKI send switched during admin handoff keeps the captured command and never sends the replacement`() =
        runTest {
            val fixture = fixture(firmwareVersion = PKI_FIRMWARE)
            val entered = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            fixture.adminA.onAddContact = {
                entered.complete(Unit)
                release.await()
            }

            val send = async { fixture.send.invoke("Hello", CONTACT, null, fixture.sourceA) }
            entered.await()
            fixture.switchToB()
            release.complete(Unit)

            assertEquals(SendMessageOutcome.Refused, send.await())
            assertEquals(listOf("contact:$DEST_NUM"), fixture.adminA.commands)
            assertTrue(fixture.adminB.commands.isEmpty())
            assertTrue(fixture.adminB.contacts.isEmpty())
            assertEquals(KEY_A, fixture.adminA.contacts.single().user?.public_key)
            assertTrue(fixture.packetRepository.savedPackets.isEmpty())
            assertTrue(fixture.messageQueue.enqueued.isEmpty())
        }

    @Test
    fun `committed legacy resend skips its favorite when the database and session switch during the commit`() =
        runTest {
            val fixture = fixture(firmwareVersion = LEGACY_FIRMWARE)
            seedResendRow(fixture)
            var committedToken: String? = null
            fixture.packetRepository.onResendMessageCommitted = { queued ->
                committedToken = queued.ownerToken
                fixture.switchToB()
            }

            val outcome = fixture.send.resend(RESEND_UUID, CONTACT, fixture.sourceA)

            assertIs<SendMessageOutcome.Queued>(outcome)
            assertTrue(fixture.adminA.commands.isEmpty())
            assertTrue(fixture.adminB.commands.isEmpty())
            assertFalse(fixture.nodeRepository.nodeDBbyNum.value.getValue(DEST_NUM).isFavorite)
            assertFalse(fixture.nodeManager.nodeDBbyNodeNum.getValue(DEST_NUM).isFavorite)
            val token = assertNotNull(committedToken)
            assertEquals(listOf(ROW_ID), fixture.messageQueue.enqueued)
            assertEquals(listOf<String?>(token), fixture.messageQueue.enqueuedOwners)
            assertEquals(MessageStatus.QUEUED, fixture.packetRepository.storedPackets.single().packet.status)
        }

    @Test
    fun `committed PKI resend with a replaced session during side effect lookup queues without sharing`() = runTest {
        val fixture = fixture(firmwareVersion = PKI_FIRMWARE)
        seedResendRow(fixture)
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        fixture.nodeRepository.onGetNodeForSource = { _, _ ->
            entered.complete(Unit)
            release.await()
        }

        val resend = async { fixture.send.resend(RESEND_UUID, CONTACT, fixture.sourceA) }
        entered.await()
        fixture.replaceSession()
        release.complete(Unit)

        assertIs<SendMessageOutcome.Queued>(resend.await())
        assertTrue(fixture.adminA.commands.isEmpty())
        assertTrue(fixture.adminB.commands.isEmpty())
        assertTrue(fixture.adminB.contacts.isEmpty())
        val queued = fixture.packetRepository.getQueuedPackets().single()
        assertEquals(listOf(ROW_ID), fixture.messageQueue.enqueued)
        assertEquals(listOf<String?>(queued.ownerToken), fixture.messageQueue.enqueuedOwners)
        assertEquals(MessageStatus.QUEUED, fixture.packetRepository.storedPackets.single().packet.status)
    }

    @Test
    fun `committed PKI resend shares the captured source contact on the captured session admin`() = runTest {
        val fixture = fixture(firmwareVersion = PKI_FIRMWARE)
        seedResendRow(fixture)

        val outcome = fixture.send.resend(RESEND_UUID, CONTACT, fixture.sourceA)

        assertIs<SendMessageOutcome.Queued>(outcome)
        assertEquals(listOf("contact:$DEST_NUM"), fixture.adminA.commands)
        assertTrue(fixture.adminB.commands.isEmpty())
        assertEquals(KEY_A, fixture.adminA.contacts.single().user?.public_key)
        val queued = fixture.packetRepository.getQueuedPackets().single()
        assertEquals(listOf(ROW_ID), fixture.messageQueue.enqueued)
        assertEquals(listOf<String?>(queued.ownerToken), fixture.messageQueue.enqueuedOwners)
    }

    @Suppress("LongMethod") // Wires the real controller, delegates, admin, and node state for one scenario.
    private fun TestScope.fixture(firmwareVersion: String): Fixture {
        val packetRepository = FakePacketRepository()
        val nodeRepository = FakeNodeRepository()
        val nodeManager =
            FakeNodeManager().apply {
                myNodeNum.value = LOCAL_NODE
                setNodes(listOf(nodeA))
            }
        val sourceA = packetRepository.currentSource
        val sourceB = DatabaseSource()
        packetRepository.publishMessageSource(sourceA)
        nodeRepository.publishSource(sourceA)
        nodeRepository.setNodes(listOf(nodeA))
        nodeRepository.setOurNode(
            Node(
                num = LOCAL_NODE,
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
        val scope = backgroundScope
        val radio = FakeRadioInterfaceService(scope)
        val adminA = RecordingAdmin()
        val adminB = RecordingAdmin()
        val sessionA = RadioSessionContext(generation = 1L, address = RADIO_ADDRESS)
        val sessionB = RadioSessionContext(generation = 2L, address = RADIO_ADDRESS)
        val admins = mapOf(sessionA to adminA, sessionB to adminB)
        radio.adminForSessionOverride = { admins[it] }
        radio.setActiveSession(sessionA, scope)
        val analytics = FakePlatformAnalytics()
        val messageQueue = FakeMessageQueue()
        val controller =
            RadioControllerImpl(
                serviceRepository = FakeServiceRepository(),
                nodeRepository = nodeRepository,
                tracerouteHandler = FakeTracerouteHandler(),
                neighborInfoHandler = FakeNeighborInfoHandler(),
                packetHandler = FakePacketHandler(),
                nodeManager = nodeManager,
                radioInterfaceService = radio,
                sessionAdmin = SessionAdmin(radio, scope.asServiceScope()),
                locationManager = FakeMeshLocationManager(),
                packetRepository = lazyOf(packetRepository),
                dataHandler = lazyOf(FakeMeshDataHandler()),
                analytics = analytics,
                meshPrefs = FakeMeshPrefs(),
                uiPrefs = FakeUiPrefs(),
                databaseManager = FakeDatabaseManager(),
                serviceNotifications = FakeMeshNotificationManager(),
                radioOperationLock = RadioOperationLock(),
                radioConfigRepository = FakeRadioConfigRepository(),
                scope = scope.asServiceScope(),
                deviceAddressChangeHook = {},
                deviceSwitchLock = DeviceSwitchMutex(),
            )
        val transparentMode =
            TransparentModeController(
                FakeRadioConfigRepository(),
                FakeServiceRepository(),
                FakeRadioController(),
                nodeManager,
                scope,
            )
        val send =
            SendMessageUseCaseImpl(
                nodeRepository = nodeRepository,
                packetRepository = packetRepository,
                radioController = controller,
                homoglyphEncodingPrefs = FakeHomoglyphPrefs(),
                messageQueue = messageQueue,
                analytics = analytics,
                transparentMode = transparentMode,
            )
        return Fixture(
            scope = scope,
            radio = radio,
            send = send,
            packetRepository = packetRepository,
            nodeRepository = nodeRepository,
            nodeManager = nodeManager,
            messageQueue = messageQueue,
            analytics = analytics,
            adminA = adminA,
            adminB = adminB,
            sessionB = sessionB,
            sourceA = sourceA,
            sourceB = sourceB,
            nodeB = replacementNode,
        )
    }

    private fun seedResendRow(fixture: Fixture) {
        fixture.packetRepository.seedPacket(
            ROW_ID,
            CONTACT,
            DataPacket(
                to = CONTACT,
                bytes = "old".encodeToByteArray().toByteString(),
                dataType = 1,
                id = 5,
                status = MessageStatus.ERROR,
            ),
        )
    }

    @Suppress("LongParameterList")
    private class Fixture(
        val scope: CoroutineScope,
        val radio: FakeRadioInterfaceService,
        val send: SendMessageUseCaseImpl,
        val packetRepository: FakePacketRepository,
        val nodeRepository: FakeNodeRepository,
        val nodeManager: FakeNodeManager,
        val messageQueue: FakeMessageQueue,
        val analytics: FakePlatformAnalytics,
        val adminA: RecordingAdmin,
        val adminB: RecordingAdmin,
        val sessionB: RadioSessionContext,
        val sourceA: DatabaseSource,
        val sourceB: DatabaseSource,
        val nodeB: Node,
    ) {
        fun switchToB() {
            packetRepository.publishMessageSource(sourceB)
            nodeRepository.publishSource(sourceB)
            nodeRepository.setNodes(listOf(nodeB))
            nodeManager.setNodes(listOf(nodeB))
            radio.setActiveSession(sessionB, scope)
        }

        fun replaceSession() {
            radio.setActiveSession(sessionB, scope)
        }
    }

    private class RecordingAdmin : FakeAdminApi() {
        val commands = mutableListOf<String>()
        val contacts = mutableListOf<SharedContact>()
        var onSetFavorite: suspend (NodeId, Boolean) -> Unit = { _, _ -> }
        var onAddContact: suspend (SharedContact) -> Unit = {}

        override suspend fun setFavorite(node: NodeId, favorite: Boolean): AdminResult<Unit> {
            onSetFavorite(node, favorite)
            commands += "favorite:${node.raw}:$favorite"
            return AdminResult.Success(Unit)
        }

        override suspend fun addContact(contact: SharedContact): AdminResult<Unit> {
            onAddContact(contact)
            commands += "contact:${contact.node_num}"
            contacts += contact
            return AdminResult.Success(Unit)
        }
    }

    private companion object {
        const val LOCAL_NODE = 100
        const val DEST_NUM = 12345
        const val CONTACT = "!dest"
        const val RADIO_ADDRESS = "tcp:radio"
        const val LEGACY_FIRMWARE = "2.0.0"
        const val PKI_FIRMWARE = "2.7.12"
        const val RESEND_UUID = 77L
        val ROW_ID = PersistedPacketId(myNodeNum = LOCAL_NODE, uuid = RESEND_UUID)
        val KEY_A = ByteArray(32) { 0x11 }.toByteString()
        val KEY_B = ByteArray(32) { 0x22 }.toByteString()
        val nodeA =
            Node(
                num = DEST_NUM,
                user =
                User.Builder()
                    .also { wb ->
                        wb.id = CONTACT
                        wb.public_key = KEY_A
                    }
                    .build(),
            )

        fun storedContact(
            key: ByteString = KEY_A,
            longName: String = "Contact A",
            lastHeard: Int = 1_234,
            batteryLevel: Int = 77,
        ) = Node(
            num = DEST_NUM,
            user =
            User.Builder()
                .also { wb ->
                    wb.id = CONTACT
                    wb.public_key = key
                    wb.long_name = longName
                    wb.short_name = longName.take(3)
                }
                .build(),
            isMuted = true,
            heardOnCurrentLora = false,
            lastHeard = lastHeard,
            deviceMetrics = DeviceMetrics.Builder().also { wb -> wb.battery_level = batteryLevel }.build(),
            notes = "stored notes",
        )

        fun assertStoredContact(actual: Node?, expected: Node, favorite: Boolean) {
            val node = assertNotNull(actual)
            assertEquals(expected.user.id, node.user.id)
            assertEquals(expected.user.long_name, node.user.long_name)
            assertEquals(favorite, node.isFavorite)
            assertEquals(expected.isMuted, node.isMuted)
            assertEquals(expected.heardOnCurrentLora, node.heardOnCurrentLora)
            assertEquals(expected.lastHeard, node.lastHeard)
            assertEquals(expected.deviceMetrics.battery_level, node.deviceMetrics.battery_level)
            assertEquals(expected.notes, node.notes)
        }

        val replacementNode =
            Node(
                num = DEST_NUM,
                user =
                User.Builder()
                    .also { wb ->
                        wb.id = CONTACT
                        wb.public_key = KEY_B
                    }
                    .build(),
            )
    }
}
