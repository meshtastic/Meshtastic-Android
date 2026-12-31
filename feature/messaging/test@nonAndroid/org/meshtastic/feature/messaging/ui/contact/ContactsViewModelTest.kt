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
package org.meshtastic.feature.messaging.ui.contact

import androidx.lifecycle.SavedStateHandle
import app.cash.turbine.test
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import okio.ByteString
import okio.ByteString.Companion.encodeUtf8
import okio.ByteString.Companion.toByteString
import org.meshtastic.core.model.DataPacket
import org.meshtastic.core.model.MyNodeInfo
import org.meshtastic.core.model.Node
import org.meshtastic.core.testing.node.FakeNodeRepository
import org.meshtastic.core.testing.packet.FakePacketRepository
import org.meshtastic.core.testing.prefs.FakeRadioPrefs
import org.meshtastic.core.testing.radio.FakeRadioConfigRepository
import org.meshtastic.core.testing.radio.FakeServiceRepository
import org.meshtastic.core.ui.util.SnackbarManager
import org.meshtastic.feature.messaging.image.ImageDraftStore
import org.meshtastic.feature.messaging.image.NoImageDrafts
import org.meshtastic.proto.Config
import org.meshtastic.proto.User
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class ContactsViewModelTest {

    private val testDispatcher = UnconfinedTestDispatcher()
    private lateinit var viewModel: ContactsViewModel
    private val nodeRepository = FakeNodeRepository()
    private val packetRepository = FakePacketRepository()
    private val radioConfigRepository = FakeRadioConfigRepository()
    private val connectionStateProvider = FakeServiceRepository()

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(testDispatcher)

        viewModel =
            ContactsViewModel(
                savedStateHandle = SavedStateHandle(),
                nodeRepository = nodeRepository,
                packetRepository = packetRepository,
                snackbarManager = SnackbarManager(),
                radioConfigRepository = radioConfigRepository,
                connectionStateProvider = connectionStateProvider,
                radioPrefs = FakeRadioPrefs(),
            )
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun testInitialization() {
        assertNotNull(viewModel)
    }

    @Test
    fun `unreadCountTotal reflects updates from repository`() = runTest(testDispatcher) {
        // Re-init VM
        viewModel =
            ContactsViewModel(
                SavedStateHandle(),
                nodeRepository,
                packetRepository,
                SnackbarManager(),
                radioConfigRepository,
                connectionStateProvider,
                FakeRadioPrefs(),
            )

        viewModel.unreadCountTotal.test {
            assertEquals(0, awaitItem())
            repeat(5) {
                packetRepository.insert(
                    unreadText(it),
                    myNodeNum = 1,
                    contactKey = "0!00000002",
                    receivedTime = it + 1L,
                    read = false,
                )
            }
            var latest = awaitItem()
            while (latest != 5) latest = awaitItem()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `toggleSectionCollapse flips section membership`() = runTest(testDispatcher) {
        viewModel.collapsedSections.test {
            assertEquals(emptySet(), awaitItem())

            viewModel.toggleSectionCollapse(ContactSection.CHANNELS.key)
            assertTrue(ContactSection.CHANNELS.key in awaitItem())

            viewModel.toggleSectionCollapse(ContactSection.CHANNELS.key)
            assertFalse(ContactSection.CHANNELS.key in awaitItem())

            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `collapsedSections restores persisted state from SavedStateHandle`() = runTest(testDispatcher) {
        viewModel =
            ContactsViewModel(
                SavedStateHandle(mapOf("collapsed_contact_sections" to ContactSection.DIRECT_MESSAGES.key)),
                nodeRepository,
                packetRepository,
                SnackbarManager(),
                radioConfigRepository,
                connectionStateProvider,
                FakeRadioPrefs(),
            )

        viewModel.collapsedSections.test {
            assertEquals(setOf(ContactSection.DIRECT_MESSAGES.key), awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `contact name follows a display name change`() = runTest(testDispatcher) {
        val peer =
            Node(
                num = 2,
                user =
                User.Builder()
                    .also { wb ->
                        wb.id = "!00000002"
                        wb.long_name = "Broadcast"
                        wb.short_name = "BC"
                    }
                    .build(),
            )
        nodeRepository.setNodes(listOf(peer))
        nodeRepository.setMyNodeInfo(
            MyNodeInfo(
                myNodeNum = 1,
                hasGPS = false,
                model = null,
                firmwareVersion = null,
                minAppVersion = 0,
                hasWifi = false,
                deviceId = null,
            ),
        )
        nodeRepository.setMyId("!00000001")
        val dm = DataPacket(to = "!00000001", from = "!00000002", bytes = "hi".encodeUtf8(), dataType = 1)
        packetRepository.insert(dm, myNodeNum = 1, contactKey = "0!00000002", receivedTime = 1L)
        viewModel =
            ContactsViewModel(
                SavedStateHandle(),
                nodeRepository,
                packetRepository,
                SnackbarManager(),
                radioConfigRepository,
                connectionStateProvider,
                FakeRadioPrefs(),
            )

        viewModel.contactList.test {
            var latest = awaitItem()
            while (latest.none { it.contactKey == "0!00000002" }) latest = awaitItem()
            assertEquals("Broadcast", latest.single { it.contactKey == "0!00000002" }.longName)

            nodeRepository.setNodeDisplayName(2, "Nickname")

            var renamed = awaitItem()
            while (renamed.single { it.contactKey == "0!00000002" }.longName != "Nickname") renamed = awaitItem()
            cancelAndIgnoreRemainingEvents()
        }
    }

    private fun unreadText(id: Int) =
        DataPacket(to = "!00000001", from = "!00000002", bytes = "m$id".encodeUtf8(), dataType = 1, id = id + 1)

    private fun myNodeInfo() = MyNodeInfo(
        myNodeNum = 1,
        hasGPS = false,
        model = null,
        firmwareVersion = null,
        minAppVersion = 0,
        hasWifi = false,
        deviceId = null,
    )

    private suspend fun dmContactIsUnmessageable(
        localIsLicensed: Boolean,
        peerKey: ByteString = ByteString.EMPTY,
        peerRole: Config.DeviceConfig.Role = Config.DeviceConfig.Role.CLIENT,
    ): Boolean {
        val peer =
            Node(
                num = 2,
                user =
                User.Builder()
                    .also { wb ->
                        wb.id = "!00000002"
                        wb.public_key = peerKey
                        wb.role = peerRole
                    }
                    .build(),
            )
        val local =
            Node(
                num = 1,
                user =
                User.Builder()
                    .also { wb ->
                        wb.id = "!00000001"
                        wb.is_licensed = localIsLicensed
                    }
                    .build(),
            )
        nodeRepository.setNodes(listOf(local, peer))
        nodeRepository.setOurNode(local)
        nodeRepository.setMyNodeInfo(myNodeInfo())
        nodeRepository.setMyId("!00000001")
        val dm = DataPacket(to = "!00000001", from = "!00000002", bytes = "hi".encodeUtf8(), dataType = 1)
        packetRepository.insert(dm, myNodeNum = 1, contactKey = "0!00000002", receivedTime = 1L)
        viewModel =
            ContactsViewModel(
                SavedStateHandle(),
                nodeRepository,
                packetRepository,
                SnackbarManager(),
                radioConfigRepository,
                connectionStateProvider,
                FakeRadioPrefs(),
            )

        var result: Boolean? = null
        viewModel.contactList.test {
            var latest = awaitItem()
            while (latest.none { it.contactKey == "0!00000002" }) latest = awaitItem()
            result = latest.single { it.contactKey == "0!00000002" }.isUnmessageable
            cancelAndIgnoreRemainingEvents()
        }
        return result!!
    }

    @Test
    fun `keyless direct message contact is not flagged unmessageable when our node is licensed`() =
        runTest(testDispatcher) {
            assertFalse(dmContactIsUnmessageable(localIsLicensed = true))
        }

    @Test
    fun `keyless direct message contact is flagged unmessageable when our node is not licensed`() =
        runTest(testDispatcher) {
            assertTrue(dmContactIsUnmessageable(localIsLicensed = false))
        }

    @Test
    fun `keyed repeater contact is not flagged unmessageable by role`() = runTest(testDispatcher) {
        val key = ByteArray(32) { 0x2B.toByte() }.toByteString()

        assertFalse(
            dmContactIsUnmessageable(
                localIsLicensed = false,
                peerKey = key,
                peerRole = Config.DeviceConfig.Role.REPEATER,
            ),
        )
    }

    @Test
    fun `keyed direct message contact is not flagged unmessageable when our node is not licensed`() =
        runTest(testDispatcher) {
            val key = ByteArray(32) { 0x2B.toByte() }.toByteString()

            assertFalse(dmContactIsUnmessageable(localIsLicensed = false, peerKey = key))
        }

    @Test
    fun `deleting conversations deletes their image drafts and no other`() = runTest(testDispatcher) {
        val deleted = CompletableDeferred<Unit>()
        val drafts =
            object : ImageDraftStore by NoImageDrafts() {
                val kept = mutableSetOf("x01/0!00000001", "x01/0!00000002", "x01/0!00000003")

                override suspend fun delete(key: String) {
                    kept -= key
                    if (kept.size == 1) deleted.complete(Unit)
                }
            }
        viewModel =
            ContactsViewModel(
                savedStateHandle = SavedStateHandle(),
                nodeRepository = nodeRepository,
                packetRepository = packetRepository,
                snackbarManager = SnackbarManager(),
                radioConfigRepository = radioConfigRepository,
                connectionStateProvider = connectionStateProvider,
                radioPrefs = FakeRadioPrefs().apply { setDevAddr("x01") },
                imageDrafts = drafts,
            )

        viewModel.deleteContacts(listOf("0!00000001", "0!00000002"))
        deleted.await()

        assertEquals(setOf("x01/0!00000003"), drafts.kept.toSet())
    }
}
