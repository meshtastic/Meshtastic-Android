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

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.isDisplayed
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.paging.PagingData
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.meshtastic.core.model.DataPacket
import org.meshtastic.core.model.DatabaseSource
import org.meshtastic.core.model.Message
import org.meshtastic.core.model.MessageStatus
import org.meshtastic.core.model.Node
import org.meshtastic.core.repository.ActiveConversationTracker
import org.meshtastic.core.repository.PacketRepository
import org.meshtastic.core.repository.PersistedPacketId
import org.meshtastic.core.repository.TransparentModeController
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
import org.meshtastic.feature.messaging.translation.DownloadResult
import org.meshtastic.feature.messaging.translation.MessageTranslationService
import org.meshtastic.feature.messaging.translation.TranslationResult
import org.meshtastic.sdk.ConnectionState
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Read acknowledgements and the two database-scoped scroll guards through the real [MessageScreen]:
 *
 * - auto-read acknowledges the visible unread remote row's own uuid/timestamp/source after its debounce, including
 *   after a same-sized handoff and across pause/resume;
 * - first-unread opening scroll and search-result scroll reject rows from a generation other than the published one and
 *   settle on the matching row once the published token and loaded rows converge.
 */
@OptIn(ExperimentalTestApi::class, ExperimentalCoroutinesApi::class)
class MessageReadScrollUiTest {

    private val nodeRepository = FakeNodeRepository()
    private val packetRepository = FakePacketRepository()
    private val connectionStateProvider = FakeServiceRepository()
    private val sendMessageUseCase = FakeSendMessageUseCase()
    private val viewModelStore = ViewModelStore()
    private val mainDispatcher = UnconfinedTestDispatcher()
    private val ourNode = TestDataFactory.createTestNode(num = OUR_NODE_NUM, userId = OUR_USER_ID)
    private val remoteNode =
        TestDataFactory.createTestNode(
            num = REMOTE_NODE_NUM,
            userId = REMOTE_USER_ID,
            longName = "Remote Node",
            shortName = "R",
        )
    private lateinit var sourceA: DatabaseSource

    // Paging presents its pages on the main dispatcher.
    @BeforeTest
    fun setMain() {
        Dispatchers.setMain(mainDispatcher)
        sourceA = DatabaseSource()
        packetRepository.publishMessageSource(sourceA)
    }

    // Clear the test-owned store while Main is still set so the ViewModel's persistent viewModelScope collectors
    // cancel before resetMain removes the dispatcher they were launched on.
    @AfterTest
    fun resetMain() {
        viewModelStore.clear()
        Dispatchers.resetMain()
    }

    @Test
    fun resumedScreenAcknowledgesTheVisibleUnreadRemoteRowWithItsOwnIdentityAndSource() = runComposeUiTest {
        seedNodes()
        packetRepository.seedPacket(
            PersistedPacketId(OUR_NODE_NUM, 3L),
            CONTACT_KEY,
            receivedPacket(packetId = 3, text = LOCAL_UNREAD_TEXT, from = OUR_USER_ID),
            receivedTime = 3_000L,
            read = false,
        )
        packetRepository.seedPacket(
            PersistedPacketId(0, 2L),
            CONTACT_KEY,
            receivedPacket(packetId = 2, text = NEWER_READ_TEXT),
            receivedTime = 2_000L,
            read = true,
        )
        packetRepository.seedPacket(
            PersistedPacketId(0, 1L),
            CONTACT_KEY,
            receivedPacket(packetId = 1, text = UNREAD_TEXT),
            receivedTime = 1_000L,
            read = false,
        )
        val viewModel = buildViewModel()
        show(viewModel, ControllableLifecycleOwner(Lifecycle.State.RESUMED))

        waitUntil { onAllNodesWithText(UNREAD_TEXT).fetchSemanticsNodes().isNotEmpty() }
        onNodeWithText(UNREAD_TEXT).assertIsDisplayed()
        waitUntil(timeoutMillis = 5_000) { packetRepository.readAcknowledgments.isNotEmpty() }

        val ack = packetRepository.readAcknowledgments.single()
        assertEquals(CONTACT_KEY, ack.contact)
        assertEquals(1L, ack.messageUuid)
        assertEquals(1_000L, ack.lastReadTimestamp)
        assertSame(sourceA, ack.source)
        assertTrue(ack.applied)
        assertEquals(listOf(CONTACT_KEY to 1_000L), packetRepository.clearUnreadCountCalls)
        assertEquals(listOf(Triple(CONTACT_KEY, 1L, 1_000L)), packetRepository.lastReadUpdates)
    }

    @Test
    fun aHandoffWhilePausedAcknowledgesOnlyTheReplacementRowAfterResume() = runComposeUiTest {
        seedNodes()
        packetRepository.seedPacket(
            PersistedPacketId(0, 1L),
            CONTACT_KEY,
            receivedPacket(packetId = 1, text = UNREAD_TEXT),
            receivedTime = 1_000L,
            read = false,
        )
        val lifecycleOwner = ControllableLifecycleOwner(Lifecycle.State.STARTED)
        val viewModel = buildViewModel()
        show(viewModel, lifecycleOwner)

        waitUntil { onAllNodesWithText(UNREAD_TEXT).fetchSemanticsNodes().isNotEmpty() }
        waitUntil { viewModel.hasUnreadMessages.value == true }
        settleDebounce()
        assertTrue(packetRepository.readAcknowledgments.isEmpty(), "a paused screen must not acknowledge reads")

        val sourceB = DatabaseSource()
        packetRepository.publishMessageSource(sourceB)
        waitUntil { viewModel.messageSource.value === sourceB }
        settleDebounce()
        assertTrue(
            packetRepository.readAcknowledgments.isEmpty(),
            "a paused screen must not acknowledge the replacement database either",
        )

        runOnUiThread { lifecycleOwner.moveTo(Lifecycle.State.RESUMED) }
        waitUntil(timeoutMillis = 5_000) { packetRepository.readAcknowledgments.isNotEmpty() }

        val ack = packetRepository.readAcknowledgments.single()
        assertEquals(CONTACT_KEY, ack.contact)
        assertEquals(1L, ack.messageUuid)
        assertEquals(1_000L, ack.lastReadTimestamp)
        assertSame(sourceB, ack.source)
        assertTrue(ack.applied)
        assertEquals(listOf(CONTACT_KEY to 1_000L), packetRepository.clearUnreadCountCalls)
        assertEquals(listOf(Triple(CONTACT_KEY, 1L, 1_000L)), packetRepository.lastReadUpdates)
    }

    @Test
    fun sameSizedHandoffLoadedAheadWaitsForItsPublication() = runComposeUiTest {
        seedNodes()
        val scripted = ScriptedPacketRepository(packetRepository)
        val rowsA =
            handoffRows(
                sourceA,
                unreadTime = 1_000L,
                newestTime = 2_000L,
                newestText = "newest in A",
                unreadText = UNREAD_TEXT_IN_A,
            )
        val sourceB = DatabaseSource()
        val rowsB =
            handoffRows(
                sourceB,
                unreadTime = 3_000L,
                newestTime = 4_000L,
                newestText = "newest in B",
                unreadText = UNREAD_TEXT_IN_B,
            )
        scripted.pagedRows.value = rowsA
        val viewModel = buildViewModel(scripted)
        show(viewModel, ControllableLifecycleOwner(Lifecycle.State.RESUMED))

        waitUntil { onAllNodesWithText(UNREAD_TEXT_IN_A).fetchSemanticsNodes().isNotEmpty() }
        onNodeWithText(UNREAD_TEXT_IN_A).assertIsDisplayed()
        waitUntil(timeoutMillis = 5_000) { packetRepository.readAcknowledgments.size == 1 }
        assertAck(0, uuid = TARGET_UUID, timestamp = 1_000L, source = sourceA)

        // Same-sized, same-index rows move to B before the published token: B's unread row must wait for B.
        scripted.pagedRows.value = rowsB
        waitUntil { onAllNodesWithText(UNREAD_TEXT_IN_B).fetchSemanticsNodes().isNotEmpty() }
        settleDebounce()
        assertEquals(1, packetRepository.readAcknowledgments.size, "loaded-ahead rows wait for their publication")

        packetRepository.publishMessageSource(sourceB)
        waitUntil { viewModel.messageSource.value === sourceB }
        waitUntil(timeoutMillis = 5_000) { packetRepository.readAcknowledgments.size == 2 }
        assertAck(1, uuid = TARGET_UUID, timestamp = 3_000L, source = sourceB)
        assertEquals(listOf(CONTACT_KEY to 1_000L, CONTACT_KEY to 3_000L), packetRepository.clearUnreadCountCalls)
        assertEquals(
            listOf(Triple(CONTACT_KEY, TARGET_UUID, 1_000L), Triple(CONTACT_KEY, TARGET_UUID, 3_000L)),
            packetRepository.lastReadUpdates,
        )
    }

    @Test
    fun sameSizedHandoffPublishedAheadWaitsForItsRows() = runComposeUiTest {
        seedNodes()
        val scripted = ScriptedPacketRepository(packetRepository)
        val rowsA =
            handoffRows(
                sourceA,
                unreadTime = 1_000L,
                newestTime = 2_000L,
                newestText = "newest in A",
                unreadText = UNREAD_TEXT_IN_A,
            )
        val sourceB = DatabaseSource()
        val rowsB =
            handoffRows(
                sourceB,
                unreadTime = 3_000L,
                newestTime = 4_000L,
                newestText = "newest in B",
                unreadText = UNREAD_TEXT_IN_B,
            )
        scripted.pagedRows.value = rowsA
        val viewModel = buildViewModel(scripted)
        show(viewModel, ControllableLifecycleOwner(Lifecycle.State.RESUMED))

        waitUntil { onAllNodesWithText(UNREAD_TEXT_IN_A).fetchSemanticsNodes().isNotEmpty() }
        waitUntil(timeoutMillis = 5_000) { packetRepository.readAcknowledgments.size == 1 }
        assertAck(0, uuid = TARGET_UUID, timestamp = 1_000L, source = sourceA)

        // Publication moves to B before the same-sized rows replace A's: stale A rows must not ack against B.
        packetRepository.publishMessageSource(sourceB)
        waitUntil { viewModel.messageSource.value === sourceB }
        settleDebounce()
        assertEquals(1, packetRepository.readAcknowledgments.size, "published-ahead rows wait for their generation")

        scripted.pagedRows.value = rowsB
        waitUntil { onAllNodesWithText(UNREAD_TEXT_IN_B).fetchSemanticsNodes().isNotEmpty() }
        waitUntil(timeoutMillis = 5_000) { packetRepository.readAcknowledgments.size == 2 }
        assertAck(1, uuid = TARGET_UUID, timestamp = 3_000L, source = sourceB)
        assertEquals(listOf(CONTACT_KEY to 1_000L, CONTACT_KEY to 3_000L), packetRepository.clearUnreadCountCalls)
        assertEquals(
            listOf(Triple(CONTACT_KEY, TARGET_UUID, 1_000L), Triple(CONTACT_KEY, TARGET_UUID, 3_000L)),
            packetRepository.lastReadUpdates,
        )
    }

    @Test
    fun unrelatedRowUpdateDoesNotReAckAReadGeneration() = runComposeUiTest {
        seedNodes()
        val scripted = ScriptedPacketRepository(packetRepository)
        val rowsA =
            handoffRows(
                sourceA,
                unreadTime = 1_000L,
                newestTime = 2_000L,
                newestText = "newest in A",
                unreadText = UNREAD_TEXT_IN_A,
            )
        scripted.pagedRows.value = rowsA
        val viewModel = buildViewModel(scripted)
        show(viewModel, ControllableLifecycleOwner(Lifecycle.State.RESUMED))

        waitUntil { onAllNodesWithText(UNREAD_TEXT_IN_A).fetchSemanticsNodes().isNotEmpty() }
        waitUntil(timeoutMillis = 5_000) { packetRepository.readAcknowledgments.size == 1 }
        assertAck(0, uuid = TARGET_UUID, timestamp = 1_000L, source = sourceA)

        scripted.pagedRows.value = rowsA.map { row ->
            if (row.uuid == TARGET_UUID) row.copy(text = "$UNREAD_TEXT_IN_A updated") else row
        }
        waitUntil { onAllNodesWithText("$UNREAD_TEXT_IN_A updated").fetchSemanticsNodes().isNotEmpty() }
        settleDebounce()
        assertEquals(1, packetRepository.readAcknowledgments.size, "an unrelated row update must not re-ack")
        assertEquals(listOf(CONTACT_KEY to 1_000L), packetRepository.clearUnreadCountCalls)
        assertEquals(listOf(Triple(CONTACT_KEY, TARGET_UUID, 1_000L)), packetRepository.lastReadUpdates)
    }

    @Test
    fun firstUnreadScrollRejectsStaleGenerationRowsAndScrollsToThePublishedMatchingRow() = runComposeUiTest {
        seedNodes()
        val staleSource = DatabaseSource()
        packetRepository.seedPacket(
            PersistedPacketId(0, TARGET_UUID),
            CONTACT_KEY,
            receivedPacket(packetId = TARGET_UUID.toInt(), text = "anchor"),
            receivedTime = 500L,
            read = false,
        )
        val sourceB = DatabaseSource()
        packetRepository.pinUnreadAnchorSource(staleSource)
        val scripted = ScriptedPacketRepository(packetRepository)
        scripted.pagedRows.value =
            pagedRows(targetIndex = 30, targetUuid = TARGET_UUID, source = sourceA, targetText = STALE_TARGET_TEXT)
        val lifecycleOwner = ControllableLifecycleOwner(Lifecycle.State.STARTED)
        val viewModel = buildViewModel(scripted)
        show(viewModel, lifecycleOwner)

        waitUntil { onAllNodesWithText(ROW_ZERO_TEXT).fetchSemanticsNodes().isNotEmpty() }
        waitUntil { viewModel.hasUnreadMessages.value == true }
        assertTrue(
            viewModel.firstUnreadMessageUuid.value == null,
            "the stale anchor must remain withheld while the published token is still A",
        )
        assertRowNotDisplayed(STALE_TARGET_TEXT)

        // Publish B while the anchor lands for B and the loaded page still carries stale A rows with the same uuid.
        packetRepository.pinUnreadAnchorSource(sourceB)
        packetRepository.publishMessageSource(sourceB)
        waitUntil {
            viewModel.messageSource.value === sourceB && viewModel.firstUnreadMessageUuid.value == TARGET_UUID
        }
        // The guard rejects the stale A row; the effect instead takes its deeper-page fallback to the oldest row.
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithText(OLDEST_TEXT_A).fetchSemanticsNodes().isNotEmpty() }
        settleScroll()
        onNodeWithText(OLDEST_TEXT_A).assertIsDisplayed()
        assertRowNotDisplayed(STALE_TARGET_TEXT, "a stale-generation row with the matching uuid must not scroll")

        // Once B's rows replace A's (same size/count, target at a different index), the matching row is opened.
        scripted.pagedRows.value =
            pagedRows(
                targetIndex = 25,
                targetUuid = TARGET_UUID,
                source = sourceB,
                targetText = MATCHING_TARGET_TEXT,
                oldestText = OLDEST_TEXT_B,
            )
        waitUntil(timeoutMillis = 5_000) {
            onAllNodesWithText(MATCHING_TARGET_TEXT).fetchSemanticsNodes().isNotEmpty()
        }
        settleScroll()
        onNodeWithText(MATCHING_TARGET_TEXT).assertIsDisplayed()
        assertRowNotDisplayed(OLDEST_TEXT_B, "the matching row must replace the deeper-page fallback scroll")
        assertRowNotDisplayed("row 30", "the stale generation's index must not be reused for the matching uuid")
    }

    @Test
    fun searchScrollWaitsForTheTargetsOwnPublicationBeforeScrollingToTheReusedUuidRow() = runComposeUiTest {
        seedNodes()
        val sourceB = DatabaseSource()
        val scripted = ScriptedPacketRepository(packetRepository)
        scripted.searchResults.value =
            listOf(rowMessage(uuid = TARGET_UUID, source = sourceB, receivedTime = 20_000L, text = "needle result"))
        scripted.pagedRows.value =
            pagedRows(targetIndex = 35, targetUuid = TARGET_UUID, source = sourceB, targetText = SEARCH_TARGET_TEXT)
        val viewModel = buildViewModel(scripted)
        show(viewModel, ControllableLifecycleOwner(Lifecycle.State.RESUMED))

        waitUntil { onAllNodesWithText(ROW_ZERO_TEXT).fetchSemanticsNodes().isNotEmpty() }
        runOnUiThread {
            viewModel.toggleSearch()
            viewModel.setSearchQuery(SEARCH_QUERY)
        }
        mainDispatcher.scheduler.advanceTimeBy(SEARCH_DEBOUNCE_MILLIS)
        mainDispatcher.scheduler.runCurrent()
        waitUntil {
            viewModel.currentSearchResult.value?.let { it.uuid == TARGET_UUID && it.source === sourceB } == true
        }
        settleDebounce()
        assertRowNotDisplayed(
            SEARCH_TARGET_TEXT,
            "a result ahead of the published token must not scroll to the colliding loaded row",
        )
        onNodeWithText(ROW_ZERO_TEXT).assertIsDisplayed()

        packetRepository.publishMessageSource(sourceB)
        waitUntil(timeoutMillis = 5_000) {
            onAllNodesWithText(SEARCH_TARGET_TEXT).fetchSemanticsNodes().isNotEmpty()
        }
        settleScroll()
        onNodeWithText(SEARCH_TARGET_TEXT).assertIsDisplayed()
        assertRowNotDisplayed(ROW_ZERO_TEXT)
    }

    @Test
    fun searchScrollRejectsAStaleSourceRowAndConvergesWhenTheMatchingSameSizedRowsArrive() = runComposeUiTest {
        seedNodes()
        val sourceB = DatabaseSource()
        val staleSource = DatabaseSource()
        val scripted = ScriptedPacketRepository(packetRepository)
        packetRepository.publishMessageSource(sourceB)
        scripted.searchResults.value =
            listOf(rowMessage(uuid = TARGET_UUID, source = sourceB, receivedTime = 20_000L, text = "needle result"))
        scripted.pagedRows.value =
            pagedRows(
                targetIndex = 30,
                targetUuid = TARGET_UUID,
                source = staleSource,
                targetText = STALE_TARGET_TEXT,
            )
        val viewModel = buildViewModel(scripted)
        show(viewModel, ControllableLifecycleOwner(Lifecycle.State.RESUMED))

        waitUntil { onAllNodesWithText(ROW_ZERO_TEXT).fetchSemanticsNodes().isNotEmpty() }
        runOnUiThread {
            viewModel.toggleSearch()
            viewModel.setSearchQuery(SEARCH_QUERY)
        }
        mainDispatcher.scheduler.advanceTimeBy(SEARCH_DEBOUNCE_MILLIS)
        mainDispatcher.scheduler.runCurrent()
        waitUntil {
            viewModel.currentSearchResult.value?.let { it.uuid == TARGET_UUID && it.source === sourceB } == true
        }
        settleDebounce()
        assertRowNotDisplayed(
            STALE_TARGET_TEXT,
            "a matching result must not scroll to a stale-generation row that reused its uuid",
        )
        onNodeWithText(ROW_ZERO_TEXT).assertIsDisplayed()

        // Same target and published token; only the loaded rows replace stale A rows with B rows at another index.
        scripted.pagedRows.value =
            pagedRows(
                targetIndex = 50,
                targetUuid = TARGET_UUID,
                source = sourceB,
                targetText = MATCHING_TARGET_TEXT,
            )
        waitUntil(timeoutMillis = 5_000) {
            onAllNodesWithText(MATCHING_TARGET_TEXT).fetchSemanticsNodes().isNotEmpty()
        }
        settleScroll()
        onNodeWithText(MATCHING_TARGET_TEXT).assertIsDisplayed()
        assertRowNotDisplayed(ROW_ZERO_TEXT, "the converged matching row must receive the scroll")
    }

    @Test
    fun newerRowPrependDoesNotPullTheUserBackFromAScrolledAwaySearchResult() = runComposeUiTest {
        seedNodes()
        val scripted = ScriptedPacketRepository(packetRepository)
        scripted.searchResults.value =
            listOf(rowMessage(uuid = TARGET_UUID, source = sourceA, receivedTime = 20_000L, text = "needle result"))
        scripted.pagedRows.value =
            pagedRows(targetIndex = 30, targetUuid = TARGET_UUID, source = sourceA, targetText = SEARCH_TARGET_TEXT)
        val viewModel = buildViewModel(scripted)
        show(viewModel, ControllableLifecycleOwner(Lifecycle.State.RESUMED))

        waitUntil { onAllNodesWithText(ROW_ZERO_TEXT).fetchSemanticsNodes().isNotEmpty() }
        runOnUiThread {
            viewModel.toggleSearch()
            viewModel.setSearchQuery(SEARCH_QUERY)
        }
        mainDispatcher.scheduler.advanceTimeBy(SEARCH_DEBOUNCE_MILLIS)
        mainDispatcher.scheduler.runCurrent()
        waitUntil {
            viewModel.currentSearchResult.value?.let { it.uuid == TARGET_UUID && it.source === sourceA } == true
        }
        settleDebounce()
        // The published matching row receives exactly one scroll when the target is captured.
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithText(SEARCH_TARGET_TEXT).fetchSemanticsNodes().isNotEmpty() }
        settleScroll()
        onNodeWithText(SEARCH_TARGET_TEXT).assertIsDisplayed()

        // The user scrolls away from the result toward the oldest rows.
        repeat(6) {
            onRoot().performTouchInput {
                down(center)
                moveTo(center.copy(y = center.y + 500f))
                up()
            }
            waitForIdle()
        }
        settleScroll()
        onNodeWithText(OLDEST_TEXT_A).assertIsDisplayed()
        assertRowNotDisplayed(
            SEARCH_TARGET_TEXT,
            "the user must be able to scroll away from the displayed search result",
        )

        // A newer row prepends while the same target stays published: every index shifts, and the scroll effect must
        // neither restart nor repeat — the user stays at the rows they scrolled to instead of being pulled back.
        scripted.pagedRows.value =
            listOf(rowMessage(uuid = 999L, source = sourceA, receivedTime = 30_000L, text = NEWER_ROW_TEXT)) +
            scripted.pagedRows.value
        settleScroll()
        onNodeWithText(OLDEST_TEXT_A).assertIsDisplayed()
        assertRowNotDisplayed(
            SEARCH_TARGET_TEXT,
            "an index shift from a newer row must not pull the user back to the search result",
        )
    }

    private fun ComposeUiTest.settleDebounce() {
        repeat(2) {
            mainClock.advanceTimeBy(DEBOUNCE_SETTLE_MILLIS)
            waitForIdle()
        }
    }

    private fun ComposeUiTest.settleScroll() {
        repeat(2) {
            mainClock.advanceTimeBy(DEBOUNCE_SETTLE_MILLIS)
            waitForIdle()
        }
    }

    private fun ComposeUiTest.assertRowNotDisplayed(text: String, message: String = "row must not be displayed") {
        if (onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()) {
            assertFalse(onNodeWithText(text).isDisplayed(), message)
        }
    }

    private fun assertAck(index: Int, uuid: Long, timestamp: Long, source: DatabaseSource) {
        val ack = packetRepository.readAcknowledgments[index]
        assertEquals(CONTACT_KEY, ack.contact)
        assertEquals(uuid, ack.messageUuid)
        assertEquals(timestamp, ack.lastReadTimestamp)
        assertSame(source, ack.source)
        assertTrue(ack.applied)
    }

    private fun ComposeUiTest.show(viewModel: MessageViewModel, lifecycleOwner: LifecycleOwner) = setContent {
        CompositionLocalProvider(LocalLifecycleOwner provides lifecycleOwner) {
            MaterialTheme {
                MessageScreen(
                    contactKey = CONTACT_KEY,
                    message = "",
                    viewModel = viewModel,
                    navigateToNodeDetails = {},
                    navigateToQuickChatOptions = {},
                    navigateToFilterSettings = {},
                    onNavigateBack = {},
                )
            }
        }
    }

    private fun buildViewModel(repository: PacketRepository = packetRepository): MessageViewModel {
        connectionStateProvider.setConnectionState(ConnectionState.Connected)
        return MessageViewModel(
            savedStateHandle = SavedStateHandle(mapOf("contactKey" to CONTACT_KEY)),
            nodeRepository = nodeRepository,
            radioConfigRepository = FakeRadioConfigRepository(),
            quickChatActionRepository = FakeQuickChatActionRepository(),
            connectionStateProvider = connectionStateProvider,
            messagingController = FakeMessagingController(),
            packetRepository = repository,
            uiPrefs = FakeUiPrefs().apply { showQuickChat.value = false },
            customEmojiPrefs = FakeCustomEmojiPrefs(),
            homoglyphEncodingPrefs = FakeHomoglyphPrefs(),
            filterPrefs = FakeFilterPrefs(),
            meshNotificationManager = FakeMeshNotificationManager(),
            activeConversationTracker = ActiveConversationTracker(),
            sendMessageUseCase = sendMessageUseCase,
            messageTranslationService = ScreenTranslationService(),
            snackbarManager = SnackbarManager(),
            transparentModeController =
            TransparentModeController(
                FakeRadioConfigRepository(),
                FakeServiceRepository(),
                FakeRadioController(),
                FakeNodeManager(),
                TestScope(),
            ),
        )
            .also { viewModelStore.put("MessageReadScrollUiTest", it) }
    }

    private fun seedNodes() {
        nodeRepository.setOurNode(ourNode)
        nodeRepository.setNodes(listOf(ourNode, remoteNode))
    }

    private fun receivedPacket(packetId: Int, text: String, from: String = REMOTE_USER_ID) =
        DataPacket(to = CONTACT_KEY, channel = 0, text = text).apply {
            id = packetId
            this.from = from
        }

    private fun rowMessage(
        uuid: Long,
        source: DatabaseSource?,
        receivedTime: Long,
        text: String,
        read: Boolean = true,
        node: Node = remoteNode,
    ) = Message(
        text = text,
        time = "10:00",
        fromLocal = false,
        status = MessageStatus.RECEIVED,
        snr = 2.5f,
        rssi = -90,
        hopsAway = 0,
        uuid = uuid,
        receivedTime = receivedTime,
        node = node,
        read = read,
        routingError = 0,
        packetId = uuid.toInt(),
        emojis = emptyList(),
        replyId = null,
        viaMqtt = false,
        source = source,
    )

    private fun handoffRows(
        source: DatabaseSource,
        unreadTime: Long,
        newestTime: Long,
        newestText: String,
        unreadText: String,
    ) = listOf(
        rowMessage(
            uuid = OTHER_UUID,
            source = source,
            receivedTime = newestTime,
            text = newestText,
            read = true,
        ),
        rowMessage(
            uuid = TARGET_UUID,
            source = source,
            receivedTime = unreadTime,
            text = unreadText,
            read = false,
        ),
    )

    private fun pagedRows(
        targetIndex: Int,
        targetUuid: Long,
        source: DatabaseSource,
        targetText: String,
        oldestText: String = OLDEST_TEXT_A,
    ) = List(ROW_COUNT) { index ->
        if (index == targetIndex) {
            rowMessage(
                uuid = targetUuid,
                source = source,
                receivedTime = 20_000L + index,
                text = targetText,
                read = true,
            )
        } else {
            rowMessage(
                uuid = BASE_UUID + index,
                source = source,
                receivedTime = 1_000L + index,
                text = if (index == ROW_COUNT - 1) oldestText else "row $index",
                read = true,
            )
        }
    }

    /**
     * Delegates every production call to [FakePacketRepository] except the two flows that need controlled generation
     * mismatches for the screen guards: paged rows and search results.
     */
    private class ScriptedPacketRepository(delegate: FakePacketRepository) : PacketRepository by delegate {
        val pagedRows = MutableStateFlow<List<Message>>(emptyList())
        val searchResults = MutableStateFlow<List<Message>>(emptyList())

        override fun getMessagesFromPaged(
            contactKey: String,
            showFiltered: Boolean,
            getNode: suspend (String?) -> Node,
        ): Flow<PagingData<Message>> = pagedRows.map { PagingData.from<Message>(it) }

        override fun searchMessages(
            query: String,
            contactKey: String?,
            getNode: (String?) -> Node,
        ): Flow<List<Message>> = searchResults
    }

    private class ControllableLifecycleOwner(initial: Lifecycle.State) : LifecycleOwner {
        override val lifecycle: LifecycleRegistry =
            LifecycleRegistry.createUnsafe(this).apply { currentState = initial }

        fun moveTo(state: Lifecycle.State) {
            lifecycle.currentState = state
        }
    }

    private class ScreenTranslationService : MessageTranslationService {
        override suspend fun translate(text: String, targetLocale: String): TranslationResult =
            TranslationResult.Unavailable

        override suspend fun isLanguageAvailable(locale: String): Boolean = false

        override suspend fun downloadLanguageModels(languageTags: List<String>): DownloadResult = DownloadResult.Success
    }

    private companion object {
        const val CONTACT_KEY = "0!12345678"
        const val OUR_NODE_NUM = 1
        const val OUR_USER_ID = "!00000001"
        const val REMOTE_NODE_NUM = 0x12345678
        const val REMOTE_USER_ID = "!12345678"
        const val TARGET_UUID = 77L
        const val OTHER_UUID = 88L
        const val BASE_UUID = 1_000L
        const val ROW_COUNT = 60
        const val DEBOUNCE_SETTLE_MILLIS = 600L
        const val SEARCH_DEBOUNCE_MILLIS = 300L
        const val SEARCH_QUERY = "needle"
        const val UNREAD_TEXT = "unread remote"
        const val LOCAL_UNREAD_TEXT = "local unread"
        const val NEWER_READ_TEXT = "newer read"
        const val UNREAD_TEXT_IN_A = "unread in A"
        const val UNREAD_TEXT_IN_B = "unread in B"
        const val ROW_ZERO_TEXT = "row 0"
        const val STALE_TARGET_TEXT = "stale target"
        const val MATCHING_TARGET_TEXT = "matching target"
        const val SEARCH_TARGET_TEXT = "source B search target"
        const val NEWER_ROW_TEXT = "newer incoming row"
        const val OLDEST_TEXT_A = "oldest row"
        const val OLDEST_TEXT_B = "oldest row B"
    }
}
