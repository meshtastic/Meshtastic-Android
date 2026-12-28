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
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import okio.ByteString.Companion.toByteString
import org.meshtastic.core.model.DataPacket
import org.meshtastic.core.model.DatabaseSource
import org.meshtastic.core.model.Message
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
import org.meshtastic.core.testing.paging.PagingDataTestPresenter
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
import kotlin.test.assertFalse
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
     *
     * Assert on collection contents rather than calling `single()` inside [verification]: `single()` throws
     * `NoSuchElementException`, not `AssertionError`, so a transient empty collection would escape the retry.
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
    fun draftPersistenceDoesNotRestartThePagedMessagesFlow() = runTest {
        loadDraftAndAwait()
        var pagingEmissions = 0
        val collector =
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
                viewModel.getMessagesFromPaged(draftContact).collect { pagingEmissions++ }
            }
        testDispatcher.scheduler.advanceUntilIdle()
        val beforeDraft = pagingEmissions
        assertTrue(beforeDraft >= 1, "collecting the paged messages starts a pager")

        viewModel.setDraftMessage("typed")
        testDispatcher.scheduler.advanceTimeBy(300L)
        testDispatcher.scheduler.runCurrent()
        eventually { assertTrue((draftContact to "typed") in packetRepository.draftWrites) }
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(
            beforeDraft,
            pagingEmissions,
            "persisting a draft must not replace the pager and reload the message list",
        )

        packetRepository.setContactFilteringDisabled(draftContact, true)
        testDispatcher.scheduler.advanceUntilIdle()
        assertTrue(
            pagingEmissions > beforeDraft,
            "a change to whether filtered messages are included must replace the pager",
        )
        collector.cancel()
    }

    /** Presents the pager like production [androidx.paging.LazyPagingItems] and counts its PagingData generations. */
    private fun TestScope.awaitPagedMessages(
        contact: String,
        presenter: PagingDataTestPresenter<Message>,
        onPagingData: () -> Unit = {},
    ) = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
        viewModel.getMessagesFromPaged(contact).collectLatest {
            onPagingData()
            presenter.collectFrom(it)
        }
    }

    @Test
    fun draftReadAndMuteSettingsKeepThePagerAndItsContent() = runTest {
        packetRepository.seedPacket(PersistedPacketId(0, 1L), draftContact, textPacket("older"), receivedTime = 1L)
        packetRepository.seedPacket(PersistedPacketId(0, 2L), draftContact, textPacket("newer"), receivedTime = 2L)
        packetRepository.seedPacket(
            PersistedPacketId(0, 3L),
            draftContact,
            textPacket("filtered"),
            receivedTime = 3L,
            filtered = true,
        )
        // The composer ignores draft edits until the stored value has been read back.
        loadDraftAndAwait()

        val presenter = PagingDataTestPresenter<Message>()
        var pagingDataCount = 0
        val collector = awaitPagedMessages(draftContact, presenter) { pagingDataCount++ }
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(listOf("newer", "older"), presenter.snapshots.value.map { it.text })
        val beforeSettingsChanges = pagingDataCount

        viewModel.setDraftMessage("typed")
        testDispatcher.scheduler.advanceTimeBy(300L)
        testDispatcher.scheduler.runCurrent()
        eventually { assertTrue((draftContact to "typed") in packetRepository.draftWrites) }
        packetRepository.updateLastReadMessage(draftContact, messageUuid = 1L, lastReadTimestamp = 2L)
        packetRepository.setMuteUntil(listOf(draftContact), Long.MAX_VALUE)
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(
            beforeSettingsChanges,
            pagingDataCount,
            "draft, read-marker and mute updates must not replace the pager",
        )
        assertEquals(listOf("newer", "older"), presenter.snapshots.value.map { it.text })

        // A change to what the query includes still replaces the pager and its content.
        packetRepository.setContactFilteringDisabled(draftContact, true)
        testDispatcher.scheduler.advanceUntilIdle()
        assertTrue(
            pagingDataCount > beforeSettingsChanges,
            "an effective filter change must replace the pager",
        )
        assertEquals(listOf("filtered", "newer", "older"), presenter.snapshots.value.map { it.text })
        collector.cancel()
    }

    @Test
    fun contactKeyChangeReplacesThePagerContent() = runTest {
        val otherContact = "0!87654321"
        packetRepository.seedPacket(PersistedPacketId(0, 1L), draftContact, textPacket("a older"), receivedTime = 1L)
        packetRepository.seedPacket(PersistedPacketId(0, 2L), draftContact, textPacket("a newer"), receivedTime = 2L)
        packetRepository.seedPacket(PersistedPacketId(0, 3L), otherContact, textPacket("b only"), receivedTime = 1L)

        val presenter = PagingDataTestPresenter<Message>()
        val collector = awaitPagedMessages(draftContact, presenter)
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(listOf("a newer", "a older"), presenter.snapshots.value.map { it.text })

        viewModel.getMessagesFromPaged(otherContact)
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(listOf("b only"), presenter.snapshots.value.map { it.text })

        viewModel.getMessagesFromPaged(draftContact)
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(listOf("a newer", "a older"), presenter.snapshots.value.map { it.text })

        // Each contact switch must issue exactly one repository request carrying the screen toggle;
        // request-counting proves the pager is replaced per switch instead of only asserting the
        // rows that come back.
        assertEquals(
            listOf(
                draftContact to false,
                otherContact to false,
                draftContact to false,
            ),
            packetRepository.pagedMessageRequests,
            "each contact switch must issue exactly one repository request with the screen toggle",
        )

        // Rows keep streaming live after a round trip between contacts.
        packetRepository.seedPacket(PersistedPacketId(0, 4L), draftContact, textPacket("a live"), receivedTime = 3L)
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(listOf("a live", "a newer", "a older"), presenter.snapshots.value.map { it.text })
        collector.cancel()
    }

    @Test
    fun toggleShowFilteredForwardedToTheRepositoryOnAndOff() = runTest {
        // Filtering stays enabled for this contact, so the screen toggle alone decides inclusion.
        packetRepository.seedPacket(PersistedPacketId(0, 1L), draftContact, textPacket("normal"), receivedTime = 1L)
        packetRepository.seedPacket(
            PersistedPacketId(0, 2L),
            draftContact,
            textPacket("filtered"),
            receivedTime = 2L,
            filtered = true,
        )

        val presenter = PagingDataTestPresenter<Message>()
        var pagingDataCount = 0
        val collector = awaitPagedMessages(draftContact, presenter) { pagingDataCount++ }
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(listOf("normal"), presenter.snapshots.value.map { it.text })
        val beforeToggle = pagingDataCount

        viewModel.toggleShowFiltered()
        testDispatcher.scheduler.advanceUntilIdle()
        assertTrue(pagingDataCount > beforeToggle, "toggling must request a new pager generation")
        assertEquals(listOf("filtered", "normal"), presenter.snapshots.value.map { it.text })

        viewModel.toggleShowFiltered()
        testDispatcher.scheduler.advanceUntilIdle()
        assertTrue(pagingDataCount > beforeToggle + 1, "toggling back must request a new pager generation")
        assertEquals(listOf("normal"), presenter.snapshots.value.map { it.text })
        collector.cancel()
    }

    @Test
    fun toggleShowFilteredForwardsTheRawToggleWhenContactFilteringIsDisabled() = runTest {
        // The contact keeps filtering disabled, so the effective filter includes filtered rows under
        // both toggle positions and the presented rows alone cannot distinguish the forwarded values.
        packetRepository.seedPacket(PersistedPacketId(0, 1L), draftContact, textPacket("normal"), receivedTime = 1L)
        packetRepository.seedPacket(
            PersistedPacketId(0, 2L),
            draftContact,
            textPacket("filtered"),
            receivedTime = 2L,
            filtered = true,
        )
        packetRepository.setContactFilteringDisabled(draftContact, true)

        val presenter = PagingDataTestPresenter<Message>()
        val collector = awaitPagedMessages(draftContact, presenter)
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(listOf(draftContact to false), packetRepository.pagedMessageRequests)

        viewModel.toggleShowFiltered()
        testDispatcher.scheduler.advanceUntilIdle()
        viewModel.toggleShowFiltered()
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(
            listOf(
                draftContact to false,
                draftContact to true,
                draftContact to false,
            ),
            packetRepository.pagedMessageRequests,
            "the repository must receive the screen's raw toggle, not a value composed with contact settings",
        )
        assertEquals(
            listOf("filtered", "normal"),
            presenter.snapshots.value.map { it.text },
            "a filtering-disabled contact presents its filtered rows under both toggle positions",
        )
        collector.cancel()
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
    fun testSearchResultIndexResetsWhenADifferentSourcePublishes() = runTest {
        packetRepository.seedPacket(PersistedPacketId(1, 1L), "0!12345678", textPacket(text = "needle one"))
        packetRepository.seedPacket(PersistedPacketId(1, 2L), "0!12345678", textPacket(text = "needle two"))

        viewModel.setSearchQuery("needle")
        viewModel.searchResults.test {
            // The search debounce runs on the view model's virtual clock (the test main dispatcher), which neither
            // runTest's advanceUntilIdle nor a bare value read drives: subscribe, then drain that scheduler's 300 ms.
            assertEquals(0, awaitItem().size, "search starts empty")
            testDispatcher.scheduler.advanceUntilIdle()
            assertEquals(2, awaitItem().size, "the debounced query returns both rows")
            cancelAndIgnoreRemainingEvents()
        }

        viewModel.navigateToNextResult()
        assertEquals(1, viewModel.searchResultIndex.value)

        // The anchor index points into a replaced list: a different database publishing invalidates it. The reset
        // collector runs on the view model's virtual clock, so drain that scheduler before asserting.
        packetRepository.publishMessageSource(DatabaseSource())
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(0, viewModel.searchResultIndex.value)
    }

    @Test
    fun theUnreadAnchorFromASupersededDatabaseNeverNamesACollidingRow() = runTest {
        packetRepository.seedPacket(PersistedPacketId(1, 5L), draftContact, textPacket(text = "unread"), read = false)

        // The qualified-anchor flow subscribes through the view model's virtual clock (the test main dispatcher),
        // whose scheduler runTest's advanceUntilIdle does not drive: subscribe with turbine and drain that scheduler
        // between emissions.
        viewModel.firstUnreadMessageUuid.test {
            assertNull(awaitItem(), "no anchor until the repository emits one")
            testDispatcher.scheduler.advanceUntilIdle()
            assertEquals(5L, awaitItem(), "the published database's own anchor names the row")

            // The published token moves while the anchor emission still carries the superseded database's tag: a
            // colliding uuid in the replacement database must not take the divider while the lagging anchor is
            // current, so the uuid is withheld until the replacement's own anchor lands.
            packetRepository.pinUnreadAnchorSource(DatabaseSource())
            packetRepository.publishMessageSource(DatabaseSource())
            testDispatcher.scheduler.advanceUntilIdle()
            assertNull(awaitItem(), "a lagging anchor from the superseded database is withheld")

            packetRepository.pinUnreadAnchorSource(null)
            testDispatcher.scheduler.advanceUntilIdle()
            assertEquals(5L, awaitItem(), "the replacement database's own anchor names the row")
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

                viewModel.resendMessage(7L, "0!12345678", packetRepository.currentMessageSource.first())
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
                val rowSource = packetRepository.currentMessageSource.first()
                viewModel.sendReaction("❤️", 123, "0!12345678", rowSource)
                advanceUntilIdle()
                assertEquals(TRANSPARENT_REASON, awaitItem().message)
                cancelAndIgnoreRemainingEvents()
            }
        }

        assertTrue(messagingController.reactions.isEmpty())
    }

    @Test
    fun testSendReaction() = runTest {
        // The captured row token is forwarded verbatim: a publication that moved on must not relabel the call.
        val rowSource = packetRepository.currentMessageSource.first()
        packetRepository.publishMessageSource(DatabaseSource())

        viewModel.sendReaction("❤️", 123, "0!12345678", rowSource)

        advanceUntilIdle()

        eventually {
            assertEquals(
                listOf(FakeMessagingController.Reaction("❤️", 123, "0!12345678", rowSource)),
                messagingController.reactions,
            )
        }
    }

    @Test
    fun testDeleteMessages() = runTest {
        val rowSource = packetRepository.currentMessageSource.first()

        viewModel.deleteMessages(listOf(1L, 2L), rowSource)

        advanceUntilIdle()

        eventually {
            assertEquals(
                listOf(listOf(1L, 2L) to rowSource),
                packetRepository.deleteMessagesCalls.map { it.uuidList to it.source },
            )
        }
    }

    @Test
    fun testDeleteMessagesCarriesRowSource() = runTest {
        packetRepository.seedPacket(PersistedPacketId(1, 1L), "0!12345678", textPacket())
        val rowSource = packetRepository.currentMessageSource.first()

        viewModel.deleteMessages(listOf(1L), rowSource)

        advanceUntilIdle()

        eventually {
            assertEquals(
                listOf(listOf(1L) to rowSource),
                packetRepository.deleteMessagesCalls.map { it.uuidList to it.source },
            )
            assertTrue(packetRepository.storedPackets.isEmpty(), "the admitted source deletes the row")
        }
    }

    @Test
    fun testDeleteMessagesUnderSupersededSourceDeletesNothing() = runTest {
        packetRepository.seedPacket(PersistedPacketId(1, 1L), "0!12345678", textPacket())
        val superseded = packetRepository.currentMessageSource.first()
        packetRepository.publishMessageSource(DatabaseSource())

        viewModel.deleteMessages(listOf(1L), superseded)

        advanceUntilIdle()

        eventually {
            assertEquals(
                listOf(listOf(1L) to superseded),
                packetRepository.deleteMessagesCalls.map { it.uuidList to it.source },
            )
            assertEquals(
                listOf(1L),
                packetRepository.storedPackets.map { it.id.uuid },
                "a superseded source deletes nothing",
            )
        }
    }

    private fun textPacket() = DataPacket(to = "0!12345678", bytes = null, dataType = 1)

    private fun textPacket(text: String, to: String = "0!12345678") = DataPacket(
        to = to,
        bytes = text.encodeToByteArray().toByteString(),
        dataType = 1,
    )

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

        viewModel.clearUnreadCount(contact, 1L, 1000L, packetRepository.currentMessageSource.first())

        advanceUntilIdle()

        eventually {
            assertTrue((contact to 1000L) in packetRepository.clearUnreadCountCalls)
            assertTrue(Triple(contact, 1L, 1000L) in packetRepository.lastReadUpdates)
            assertEquals(listOf(contact), meshNotificationManager.cancelledMessages)
        }
    }

    @Test
    fun testClearUnreadCountCarriesTheRowSource() = runTest {
        val contact = "0!12345678"
        activeConversationTracker.setActive(contact)
        val rowSource = packetRepository.currentMessageSource.first()

        viewModel.clearUnreadCount(contact, 1L, 1000L, rowSource)

        advanceUntilIdle()

        eventually {
            assertEquals(listOf(contact to 1000L), packetRepository.clearUnreadCountCalls)
            assertEquals(listOf(Triple(contact, 1L, 1000L)), packetRepository.lastReadUpdates)
        }
    }

    @Test
    fun testClearUnreadCountUnderSupersededSourceWritesNothing() = runTest {
        val contact = "0!12345678"
        activeConversationTracker.setActive(contact)
        val superseded = packetRepository.currentMessageSource.first()
        packetRepository.publishMessageSource(DatabaseSource())

        // Joining the operation waits out every step it runs on real IO, so the assertions below hold without a
        // retry: the acknowledgment record alone is not a completion barrier for the decisions taken after it.
        viewModel.clearUnreadCount(contact, 1L, 1000L, superseded).join()

        assertEquals(1, packetRepository.readAcknowledgments.size)
        assertFalse(packetRepository.readAcknowledgments[0].applied)
        assertTrue(packetRepository.clearUnreadCountCalls.isEmpty())
        assertTrue(packetRepository.lastReadUpdates.isEmpty())
        assertEquals(emptyList(), meshNotificationManager.cancelledMessages)
    }

    @Test
    fun anAcknowledgedReadCancelsOnlyTheAcknowledgedDatabaseSNotification() = runTest {
        val contact = "0!12345678"
        activeConversationTracker.setActive(contact)
        val sourceA = packetRepository.currentMessageSource.first()
        val sourceB = DatabaseSource()

        // A scripted barrier moves the active database into the window between the admitted acknowledgment and the
        // unread-count decision: the replacement database has zero unread and the contact is on screen, so a count
        // read from it after the ack would cancel B's notification on A's behalf.
        packetRepository.onReadAcknowledgmentAdmitted = { packetRepository.publishMessageSource(sourceB) }

        viewModel.clearUnreadCount(contact, 1L, 1000L, sourceA).join()

        assertTrue(packetRepository.readAcknowledgments.single().applied)
        assertTrue(packetRepository.lastReadUpdates.isNotEmpty())
        assertEquals(emptyList(), meshNotificationManager.cancelledMessages)
    }

    @Test
    fun testClearUnreadCountUnderCoveredTimestampCancelsNoNotificationButANewerOneStillCan() = runTest {
        // The on-screen contact carries zero unread and a watermark at 2000: equal and older acknowledgments apply
        // nothing and must not cancel on their behalf, while a newer one still advances and still cancels.
        val contact = "0!12345678"
        activeConversationTracker.setActive(contact)
        packetRepository.seedPacket(PersistedPacketId(1, 1L), contact, textPacket(), read = true)
        packetRepository.updateLastReadMessage(contact, 1L, 2000L)

        viewModel.clearUnreadCount(contact, 1L, 1000L, packetRepository.currentMessageSource.first()).join()
        viewModel.clearUnreadCount(contact, 1L, 2000L, packetRepository.currentMessageSource.first()).join()

        assertTrue(packetRepository.readAcknowledgments.none { it.applied })
        assertEquals(emptyList(), meshNotificationManager.cancelledMessages)

        viewModel.clearUnreadCount(contact, 1L, 3000L, packetRepository.currentMessageSource.first()).join()
        assertTrue(packetRepository.readAcknowledgments.last().applied)
        assertEquals(listOf(contact), meshNotificationManager.cancelledMessages)
    }

    @Test
    fun testClearUnreadCountLeavesNotificationAloneOnceTheUserHasLeft() = runTest {
        // The count was read before this coroutine suspended. If the user left in the meantime, a message that
        // arrived since posted a notification that is legitimately theirs to see — cancelling would erase it.
        val contact = "0!12345678"
        activeConversationTracker.clearActive(contact)

        viewModel.clearUnreadCount(contact, 1L, 1000L, packetRepository.currentMessageSource.first()).join()
        // A negative assertion cannot be retried into correctness — the joined operation is the completion barrier,
        // so the cancel decision has already been taken when the assertion runs.
        assertTrue(Triple(contact, 1L, 1000L) in packetRepository.lastReadUpdates)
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
