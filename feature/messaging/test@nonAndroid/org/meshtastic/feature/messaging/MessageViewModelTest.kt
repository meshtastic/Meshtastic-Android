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
package org.meshtastic.feature.messaging

import androidx.lifecycle.SavedStateHandle
import app.cash.turbine.test
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import org.meshtastic.core.model.DataPacket
import org.meshtastic.core.repository.ActiveConversationTracker
import org.meshtastic.core.repository.ConnectionIdentity
import org.meshtastic.core.repository.PersistedPacketId
import org.meshtastic.core.repository.TransparentModeController
import org.meshtastic.core.repository.usecase.SendMessageOutcome
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.UiText
import org.meshtastic.core.resources.transparent_mode_send_blocked
import org.meshtastic.core.testing.message.FakeMessagingController
import org.meshtastic.core.testing.message.FakeQuickChatActionRepository
import org.meshtastic.core.testing.message.FakeSendMessageUseCase
import org.meshtastic.core.testing.node.FakeNodeManager
import org.meshtastic.core.testing.node.FakeNodeRepository
import org.meshtastic.core.testing.packet.FakePacketRepository
import org.meshtastic.core.testing.platform.FakeMeshNotificationManager
import org.meshtastic.core.testing.prefs.FakeCustomEmojiPrefs
import org.meshtastic.core.testing.prefs.FakeFilterPrefs
import org.meshtastic.core.testing.prefs.FakeHomoglyphPrefs
import org.meshtastic.core.testing.prefs.FakeUiPrefs
import org.meshtastic.core.testing.radio.FakeRadioConfigRepository
import org.meshtastic.core.testing.radio.FakeRadioController
import org.meshtastic.core.testing.radio.FakeServiceRepository
import org.meshtastic.core.testing.support.TestDataFactory
import org.meshtastic.core.ui.util.SnackbarManager
import org.meshtastic.proto.Config
import org.meshtastic.proto.LocalConfig
import org.meshtastic.sdk.ConnectionState
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

class MessageViewModelTest {

    private lateinit var viewModel: MessageViewModel
    private lateinit var savedStateHandle: SavedStateHandle
    private lateinit var nodeRepository: FakeNodeRepository
    private val radioConfigRepository = FakeRadioConfigRepository()
    private val quickChatActionRepository = FakeQuickChatActionRepository()
    private val packetRepository = FakePacketRepository()
    private val connectionStateProvider = FakeServiceRepository()
    private val messagingController = FakeMessagingController()
    private val sendMessageUseCase = FakeSendMessageUseCase()
    private val customEmojiPrefs = FakeCustomEmojiPrefs()
    private val homoglyphPrefs = FakeHomoglyphPrefs()
    private val uiPrefs = FakeUiPrefs()
    private lateinit var filterPrefs: FakeFilterPrefs
    private val meshNotificationManager = FakeMeshNotificationManager()
    private val activeConversationTracker = ActiveConversationTracker()
    private val messageTranslationService = FakeMessageTranslationService()
    private val snackbarManager: SnackbarManager = SnackbarManager()

    private val testDispatcher = StandardTestDispatcher()

    private val transparentConfig = FakeRadioConfigRepository()
    private val transparentService = FakeServiceRepository()
    private val transparentNodeManager = FakeNodeManager()
    private val transparentIdentity = transparentNodeManager.connectionIdentity

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        savedStateHandle = SavedStateHandle(mapOf("contactKey" to "0!12345678"))
        nodeRepository = FakeNodeRepository()
        filterPrefs = FakeFilterPrefs()

        uiPrefs.showQuickChat.value = false

        viewModel =
            MessageViewModel(
                savedStateHandle = savedStateHandle,
                nodeRepository = nodeRepository,
                radioConfigRepository = radioConfigRepository,
                quickChatActionRepository = quickChatActionRepository,
                connectionStateProvider = connectionStateProvider,
                messagingController = messagingController,
                packetRepository = packetRepository,
                sendMessageUseCase = sendMessageUseCase,
                customEmojiPrefs = customEmojiPrefs,
                homoglyphEncodingPrefs = homoglyphPrefs,
                filterPrefs = filterPrefs,
                uiPrefs = uiPrefs,
                meshNotificationManager = meshNotificationManager,
                activeConversationTracker = activeConversationTracker,
                messageTranslationService = messageTranslationService,
                snackbarManager = snackbarManager,
                transparentModeController =
                TransparentModeController(
                    transparentConfig,
                    transparentService,
                    FakeRadioController(),
                    transparentNodeManager,
                    TestScope(),
                ),
            )
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    /**
     * Waits for work the view model launched on the real IO dispatcher.
     *
     * [advanceUntilIdle] only drains the test scheduler, but `safeLaunch(context = ioDispatcher)` passes an explicit
     * dispatcher to `viewModelScope.launch`, which overrides the `Dispatchers.setMain` replacement — so that coroutine
     * runs on real `Dispatchers.IO` and an assertion straight after `advanceUntilIdle` races it. That is why these
     * tests pass locally and fail on a loaded CI machine. Retries [verification] in real time until it holds, then
     * gives up with the assertion's own error.
     */
    private suspend fun eventually(timeout: Duration = 5.seconds, verification: () -> Unit) {
        withContext(Dispatchers.Default) {
            val start = TimeSource.Monotonic.markNow()
            while (true) {
                try {
                    verification()
                    return@withContext
                } catch (e: AssertionError) {
                    if (start.elapsedNow() >= timeout) throw e
                    delay(POLL_INTERVAL)
                }
            }
        }
    }

    @Test fun testInitialization() = runTest { assertNotNull(viewModel) }

    @Test
    fun testMessageFilterEnabledFollowsTheGlobalSetting() = runTest {
        assertEquals(false, viewModel.messageFilterEnabled.value)
        filterPrefs.setFilterEnabled(true)
        assertEquals(true, viewModel.messageFilterEnabled.value)
    }

    private val draftContact = "0!12345678"

    /** Draft edits are ignored until the stored value has been read back, so every draft test loads first. */
    private suspend fun loadDraftAndAwait(stored: String = "") {
        packetRepository.setDraft(draftContact, stored)
        packetRepository.clearDraftWrites()
        viewModel.draftMessage.test {
            assertNull(awaitItem())
            viewModel.loadDraft(draftContact)
            assertEquals(stored, awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
        // Drain the load coroutine fully before the caller starts asserting on debounce timing, so a slow CI machine
        // cannot interleave its tail with the edits that follow.
        testDispatcher.scheduler.advanceUntilIdle()
    }

    @Test fun testDraftIsRestoredFromTheRepository() = runTest { loadDraftAndAwait(stored = "half typed") }

    @Test
    fun testDraftEditsAreIgnoredBeforeTheStoredValueIsRead() = runTest {
        // The composer reports its initial empty value as soon as it composes; that must not erase a stored draft.
        viewModel.setDraftMessage("")
        assertNull(viewModel.draftMessage.value)

        loadDraftAndAwait(stored = "survived")
        assertEquals("survived", viewModel.draftMessage.value)
    }

    @Test
    fun testDraftPersistenceDebouncesRapidEdits() = runTest {
        loadDraftAndAwait()
        viewModel.setDraftMessage("a")
        testDispatcher.scheduler.runCurrent()
        testDispatcher.scheduler.advanceTimeBy(100L)

        viewModel.setDraftMessage("ab")
        testDispatcher.scheduler.runCurrent()
        testDispatcher.scheduler.advanceTimeBy(100L)

        viewModel.setDraftMessage("abc")
        testDispatcher.scheduler.runCurrent()

        assertEquals("abc", viewModel.draftMessage.value)
        assertNull(savedStateHandle.get<String>("draftMessage:$draftContact"))

        testDispatcher.scheduler.advanceTimeBy(299L)
        testDispatcher.scheduler.runCurrent()
        assertNull(savedStateHandle.get<String>("draftMessage:$draftContact"))

        testDispatcher.scheduler.advanceTimeBy(1L)
        testDispatcher.scheduler.runCurrent()
        assertEquals("abc", savedStateHandle.get<String>("draftMessage:$draftContact"))
        advanceUntilIdle()
        eventually { assertTrue((draftContact to "abc") in packetRepository.draftWrites) }
    }

    @Test
    fun testClearDraftCancelsPendingPersistenceAndClearsImmediately() = runTest {
        loadDraftAndAwait()
        viewModel.setDraftMessage("pending")
        testDispatcher.scheduler.runCurrent()

        viewModel.clearDraftMessage()
        assertEquals("", viewModel.draftMessage.value)
        assertEquals("", savedStateHandle.get<String>("draftMessage:$draftContact"))

        testDispatcher.scheduler.advanceTimeBy(300L)
        testDispatcher.scheduler.runCurrent()
        assertEquals("", savedStateHandle.get<String>("draftMessage:$draftContact"))
    }

    @Test
    fun testSetTitle() = runTest {
        viewModel.title.test {
            assertEquals("", awaitItem())
            viewModel.setTitle("New Title")
            assertEquals("New Title", awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun testConnectionState() = runTest {
        viewModel.connectionState.test {
            assertEquals(ConnectionState.Disconnected, awaitItem())
            connectionStateProvider.setConnectionState(ConnectionState.Connected)
            assertEquals(ConnectionState.Connected, awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun testToggleShowQuickChatDelegatesToThePrefsToggle() {
        viewModel.toggleShowQuickChat()

        assertEquals(true, uiPrefs.showQuickChat.value)
    }

    @Test
    fun testShowFullMessageTimestampsReflectsUiPreference() = runTest {
        viewModel.showFullMessageTimestamps.test {
            assertEquals(false, awaitItem())

            uiPrefs.showFullMessageTimestamps.value = true
            assertEquals(true, awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun testFrequentEmojis() = runTest {
        customEmojiPrefs.customEmojiFrequency.value = "👍=10,👎=5,😂=20"

        // frequentEmojis is a property, not a flow.
        val emojis = viewModel.frequentEmojis
        assertEquals(listOf("😂", "👍", "👎"), emojis)
    }

    @Test
    fun testSendMessage() = runTest {
        viewModel.sendMessage("Hello", "0!12345678", null)

        // Wait for coroutine to finish
        advanceUntilIdle()

        eventually {
            assertTrue(FakeSendMessageUseCase.Sent("Hello", "0!12345678", null) in sendMessageUseCase.sent)
        }
    }

    @Test
    fun `send persistence failure is shown through the snackbar manager`() = runTest {
        sendMessageUseCase.failure = IllegalStateException("Message could not be saved")

        snackbarManager.events.test {
            viewModel.sendMessage("Hello", "0!12345678", null)
            advanceUntilIdle()

            assertEquals("Message could not be saved", awaitItem().message)
            cancelAndIgnoreRemainingEvents()
        }

        eventually {
            assertTrue(FakeSendMessageUseCase.Sent("Hello", "0!12345678", null) in sendMessageUseCase.sent)
        }
    }

    private fun connectToTransparentNode() {
        val lora = Config.LoRaConfig.Builder().also { wb -> wb.transparent_mode = true }.build()
        transparentConfig.setLocalConfigDirect(LocalConfig.Builder().also { wb -> wb.lora = lora }.build())
        transparentIdentity.value = ConnectionIdentity(1L, "x12:34", 0x1234, deviceId = null)
        transparentService.setConnectionState(ConnectionState.Connected)
    }

    private suspend fun withTransparentModeReason(block: suspend () -> Unit) {
        val previous = MessagingUiTextResolver.resolve
        MessagingUiTextResolver.resolve = { text ->
            if (text == UiText.Resource(Res.string.transparent_mode_send_blocked)) TRANSPARENT_REASON else "other"
        }
        try {
            block()
        } finally {
            MessagingUiTextResolver.resolve = previous
        }
    }

    @Test
    fun `a send or resend refused for transparent mode names transparent mode`() = runTest {
        sendMessageUseCase.outcome = SendMessageOutcome.TransparentMode

        withTransparentModeReason {
            snackbarManager.events.test {
                viewModel.sendMessage("Hello", "0!12345678", null)
                advanceUntilIdle()
                assertEquals(TRANSPARENT_REASON, awaitItem().message)

                viewModel.resendMessage(7L, "0!12345678")
                advanceUntilIdle()
                assertEquals(TRANSPARENT_REASON, awaitItem().message)
                cancelAndIgnoreRemainingEvents()
            }
        }
    }

    @Test
    fun `a reaction to a node in transparent mode is refused and names transparent mode`() = runTest {
        connectToTransparentNode()

        withTransparentModeReason {
            snackbarManager.events.test {
                viewModel.sendReaction("❤️", 123, "0!12345678")
                advanceUntilIdle()
                assertEquals(TRANSPARENT_REASON, awaitItem().message)
                cancelAndIgnoreRemainingEvents()
            }
        }

        assertTrue(messagingController.reactions.isEmpty())
    }

    @Test
    fun testSendReaction() = runTest {
        viewModel.sendReaction("❤️", 123, "0!12345678")

        advanceUntilIdle()

        eventually {
            assertTrue(FakeMessagingController.Reaction("❤️", 123, "0!12345678") in messagingController.reactions)
        }
    }

    @Test
    fun testDeleteMessages() = runTest {
        viewModel.deleteMessages(listOf(1L, 2L))

        advanceUntilIdle()

        eventually { assertTrue(listOf(1L, 2L) in packetRepository.deleteMessagesCalls) }
    }

    private fun textPacket() = DataPacket(to = "0!12345678", bytes = null, dataType = 1)

    @Test
    fun testUnreadCount() = runTest {
        repeat(5) {
            packetRepository.seedPacket(PersistedPacketId(1, it + 1L), "new_contact", textPacket(), read = false)
        }

        viewModel.setContactKey("new_contact")

        viewModel.unreadCount.test {
            // Initial 0 from stateIn
            assertEquals(0, awaitItem())
            // Value from countFlow
            assertEquals(5, awaitItem())
            repeat(5) {
                packetRepository.seedPacket(PersistedPacketId(1, it + 6L), "new_contact", textPacket(), read = false)
            }
            assertEquals(10, awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun testClearUnreadCount() = runTest {
        val contact = "0!12345678"
        activeConversationTracker.setActive(contact)

        viewModel.clearUnreadCount(contact, 1L, 1000L)

        advanceUntilIdle()

        eventually {
            assertTrue((contact to 1000L) in packetRepository.clearUnreadCountCalls)
            assertTrue(Triple(contact, 1L, 1000L) in packetRepository.lastReadUpdates)
            assertEquals(listOf(contact), meshNotificationManager.cancelledMessages)
        }
    }

    @Test
    fun testClearUnreadCountLeavesNotificationAloneOnceTheUserHasLeft() = runTest {
        // The count was read before this coroutine suspended. If the user left in the meantime, a message that
        // arrived since posted a notification that is legitimately theirs to see — cancelling would erase it.
        val contact = "0!12345678"
        activeConversationTracker.clearActive(contact)

        viewModel.clearUnreadCount(contact, 1L, 1000L)

        advanceUntilIdle()
        // A negative assertion cannot be retried into correctness — retrying would pass on the first attempt and
        // miss a cancel that lands a moment later. Wait for the IO work to have had its chance, then assert.
        eventually { assertTrue(Triple(contact, 1L, 1000L) in packetRepository.lastReadUpdates) }
        assertEquals(emptyList(), meshNotificationManager.cancelledMessages)
    }

    @Test
    fun testNodeRepositoryIntegration() = runTest {
        val testNodes = TestDataFactory.createTestNodes(3)
        nodeRepository.setNodes(testNodes)

        viewModel.nodeList.test {
            // Initial value from stateIn
            assertEquals(emptyList(), awaitItem())
            // First actual list from repo
            val list = awaitItem()
            assertEquals(3, list.size)
            cancelAndIgnoreRemainingEvents()
        }
    }

    private companion object {
        const val TRANSPARENT_REASON = "transparent mode"
        val POLL_INTERVAL = 10.milliseconds
    }
}
