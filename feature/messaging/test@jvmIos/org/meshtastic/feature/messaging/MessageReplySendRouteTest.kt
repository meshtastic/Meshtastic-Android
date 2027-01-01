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
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.meshtastic.core.model.ContactKey
import org.meshtastic.core.model.DataPacket
import org.meshtastic.core.model.DatabaseSource
import org.meshtastic.core.model.DraftClear
import org.meshtastic.core.model.MessageStatus
import org.meshtastic.core.model.QuickChatAction
import org.meshtastic.core.repository.ActiveConversationTracker
import org.meshtastic.core.repository.PersistedPacketId
import org.meshtastic.core.repository.TransparentModeController
import org.meshtastic.core.repository.usecase.SendMessageOutcome
import org.meshtastic.core.repository.usecase.SendMessageUseCase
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
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * The reply send route through the real [MessageScreen] event boundary: a captured reply's packet id rides on the send,
 * the target clears after it, a superseding database's same-id row can never re-adopt it, a same-database reload keeps
 * it, and recreation starts clean.
 *
 * The reply target is screen-lifetime state on purpose: a database token is ephemeral, so nothing about the reply is
 * saved or restored — a process restart or a screen recreation sends plain, never against a reused row.
 */
@OptIn(ExperimentalTestApi::class, ExperimentalCoroutinesApi::class)
class MessageReplySendRouteTest {

    private val nodeRepository = FakeNodeRepository()
    private val packetRepository = FakePacketRepository()
    private val connectionStateProvider = FakeServiceRepository()
    private val sendMessageUseCase = FakeSendMessageUseCase(packetRepository)
    private val viewModelStore = ViewModelStore()

    // Paging presents its pages on the main dispatcher.
    @BeforeTest fun setMain() = Dispatchers.setMain(UnconfinedTestDispatcher())

    // Clear the test-owned store while Main is still set so the ViewModel's persistent viewModelScope collectors
    // cancel before resetMain removes the dispatcher they were launched on.
    @AfterTest
    fun resetMain() {
        viewModelStore.clear()
        Dispatchers.resetMain()
    }

    @Test
    fun replySendRouteCarriesTheRowPacketIdAndClearsAfterTheSend() = runComposeUiTest {
        seedConversation()
        val viewModel = buildViewModel()
        show(viewModel)
        waitUntil { onAllNodesWithText(ROW_TEXT).fetchSemanticsNodes().isNotEmpty() }
        waitUntil { viewModel.currentDraftOwner()?.contactKey == CONTACT_KEY }
        val sourceA = assertNotNull(viewModel.currentDraftOwner()).source
        captureReply()

        sendComposerText(FIRST_TEXT)
        waitUntil { sendMessageUseCase.sent.isNotEmpty() }

        assertEquals(
            listOf(FakeSendMessageUseCase.Sent(FIRST_TEXT, CONTACT_KEY, REPLY_PACKET_ID)),
            sendMessageUseCase.sent,
        )
        assertEquals(
            listOf<DatabaseSource?>(sourceA),
            sendMessageUseCase.sentSources,
            "the send must carry its captured source",
        )
        waitUntil { onAllNodesWithContentDescription(CANCEL_REPLY).fetchSemanticsNodes().isEmpty() }

        // The target cleared with the send: the next message is plain.
        sendComposerText(SECOND_TEXT)
        waitUntil { sendMessageUseCase.sent.size == 2 }

        assertEquals(
            listOf(
                FakeSendMessageUseCase.Sent(FIRST_TEXT, CONTACT_KEY, REPLY_PACKET_ID),
                FakeSendMessageUseCase.Sent(SECOND_TEXT, CONTACT_KEY, null),
            ),
            sendMessageUseCase.sent,
        )
        assertEquals(listOf<DatabaseSource?>(sourceA, sourceA), sendMessageUseCase.sentSources)
    }

    @Test
    fun supersedingDatabasePublishingDropsTheReplyAndTheSendIsPlain() = runComposeUiTest {
        seedConversation()
        show(buildViewModel())
        waitUntil { onAllNodesWithText(ROW_TEXT).fetchSemanticsNodes().isNotEmpty() }
        captureReply()

        // The replacement database republishes the same packet id under a fresh token: the held target is refused
        // instead of re-scoped, and the send is plain even though a same-id row is still on screen.
        val sourceB = DatabaseSource()
        packetRepository.publishMessageSource(sourceB)
        waitUntil { onAllNodesWithContentDescription(CANCEL_REPLY).fetchSemanticsNodes().isEmpty() }

        sendComposerText(FIRST_TEXT)
        waitUntil { sendMessageUseCase.sent.isNotEmpty() }

        assertEquals(
            listOf(FakeSendMessageUseCase.Sent(FIRST_TEXT, CONTACT_KEY, null)),
            sendMessageUseCase.sent,
        )
        assertEquals(
            listOf<DatabaseSource?>(sourceB),
            sendMessageUseCase.sentSources,
            "the plain send must ride the replacement token",
        )
    }

    @Test
    fun sameDatabaseReloadKeepsTheReplyTarget() = runComposeUiTest {
        seedConversation()
        show(buildViewModel())
        waitUntil { onAllNodesWithText(ROW_TEXT).fetchSemanticsNodes().isNotEmpty() }
        captureReply()

        // A same-database reload presents new row instances under the re-carried token: the reply survives it.
        packetRepository.seedPacket(
            PersistedPacketId(0, 2L),
            CONTACT_KEY,
            receivedPacket(OTHER_PACKET_ID, OTHER_ROW_TEXT),
            receivedTime = 2_000L,
        )
        waitForIdle()
        onNodeWithContentDescription(CANCEL_REPLY).assertIsDisplayed()

        sendComposerText(FIRST_TEXT)
        waitUntil { sendMessageUseCase.sent.isNotEmpty() }

        assertEquals(
            listOf(FakeSendMessageUseCase.Sent(FIRST_TEXT, CONTACT_KEY, REPLY_PACKET_ID)),
            sendMessageUseCase.sent,
        )
    }

    @Test
    fun reselectedReplyTargetSurvivesAnEarlierSendsAcceptance() = runComposeUiTest {
        seedConversation()
        val scripted = scriptedSend()
        val sendGate = CompletableDeferred<Unit>()
        scripted.gates += sendGate
        val viewModel = buildViewModel(sendUseCase = scripted)
        show(viewModel)
        waitUntil { onAllNodesWithText(ROW_TEXT).fetchSemanticsNodes().isNotEmpty() }
        waitUntil { viewModel.currentDraftOwner()?.contactKey == CONTACT_KEY }
        val sourceA = assertNotNull(viewModel.currentDraftOwner()).source
        captureReply()

        replaceComposerText(FIRST_TEXT)
        waitUntil { viewModel.draftMessage.value == FIRST_TEXT }
        waitForIdle()
        clickComposerSend()
        waitUntil { scripted.sent.size == 1 }
        assertEquals(
            listOf(ScriptedSendMessageUseCase.Sent(FIRST_TEXT, CONTACT_KEY, REPLY_PACKET_ID, sourceA)),
            scripted.sent,
        )

        // While the first send is suspended, the snippet is cleared and the same row is re-selected: equal values
        // form a new selection, and the suspended send's acceptance must leave the newer selection alone.
        // The snippet's own X and the sheet's Reply act through their semantics actions: injected clicks at the
        // snippet's coordinates are unreliable once the composer holds text, the same reason the send button is
        // addressed in the unmerged tree.
        onNodeWithContentDescription(CANCEL_REPLY).performSemanticsAction(SemanticsActions.OnClick)
        waitUntil { onAllNodesWithContentDescription(CANCEL_REPLY).fetchSemanticsNodes().isEmpty() }
        // The queued send quotes the same row in its reply header, so select the original bubble by its long-press
        // action instead of by text alone.
        onNode(hasText(ROW_TEXT) and SemanticsMatcher.keyIsDefined(SemanticsActions.OnLongClick)).performTouchInput {
            doubleClick()
        }
        waitUntil { onAllNodesWithContentDescription(MORE_ACTIONS_LABEL).fetchSemanticsNodes().isNotEmpty() }
        onNodeWithContentDescription(MORE_ACTIONS_LABEL).performSemanticsAction(SemanticsActions.OnClick)
        waitUntil { onAllNodesWithText(REPLY_LABEL).fetchSemanticsNodes().isNotEmpty() }
        onNodeWithText(REPLY_LABEL).performSemanticsAction(SemanticsActions.OnClick)
        waitUntil { onAllNodesWithContentDescription(CANCEL_REPLY).fetchSemanticsNodes().isNotEmpty() }

        sendGate.complete(Unit)
        waitUntil { scripted.finished.size == 1 }
        waitUntil { fieldText().isEmpty() }
        waitForIdle()
        onNodeWithContentDescription(CANCEL_REPLY).assertIsDisplayed()

        sendComposerText(SECOND_TEXT)
        waitUntil { scripted.sent.size == 2 }
        assertEquals(
            listOf(
                ScriptedSendMessageUseCase.Sent(FIRST_TEXT, CONTACT_KEY, REPLY_PACKET_ID, sourceA),
                ScriptedSendMessageUseCase.Sent(SECOND_TEXT, CONTACT_KEY, REPLY_PACKET_ID, sourceA),
            ),
            scripted.sent,
        )
    }

    @Test
    fun quickChatInstantActionsSendPlainWithoutClearingTheDraftOrReplyTarget() = runComposeUiTest {
        seedConversation()
        val scripted = scriptedSend()
        val firstQuickGate = CompletableDeferred<Unit>()
        val secondQuickGate = CompletableDeferred<Unit>()
        val composerGate = CompletableDeferred<Unit>()
        scripted.gates += firstQuickGate
        scripted.gates += secondQuickGate
        scripted.gates += composerGate
        val viewModel =
            buildViewModel(
                sendUseCase = scripted,
                quickChatActions =
                listOf(
                    QuickChatAction(
                        uuid = 1L,
                        name = QUICK_ONE_LABEL,
                        message = QUICK_TEXT,
                        mode = QuickChatAction.Mode.Instant,
                        position = 0,
                    ),
                    QuickChatAction(
                        uuid = 2L,
                        name = QUICK_TWO_LABEL,
                        message = OTHER_QUICK_TEXT,
                        mode = QuickChatAction.Mode.Instant,
                        position = 1,
                    ),
                ),
                showQuickChatEnabled = true,
            )
        show(viewModel)
        waitUntil { onAllNodesWithText(ROW_TEXT).fetchSemanticsNodes().isNotEmpty() }
        waitUntil { viewModel.currentDraftOwner()?.contactKey == CONTACT_KEY }
        val sourceA = assertNotNull(viewModel.currentDraftOwner()).source
        captureReply()
        waitUntil { onAllNodesWithText(QUICK_ONE_LABEL).fetchSemanticsNodes().isNotEmpty() }
        replaceComposerText(QUICK_TEXT)
        waitUntil { viewModel.draftMessage.value == QUICK_TEXT }
        waitForIdle()

        onNodeWithText(QUICK_ONE_LABEL).assertIsEnabled().performSemanticsAction(SemanticsActions.OnClick)
        waitUntil { scripted.sent.size == 1 }
        // A distinct quick action is its own plain send, not a submission of the composer draft.
        onNodeWithText(QUICK_TWO_LABEL).assertIsEnabled().performSemanticsAction(SemanticsActions.OnClick)
        waitUntil { scripted.sent.size == 2 }
        assertEquals(
            listOf(
                ScriptedSendMessageUseCase.Sent(QUICK_TEXT, CONTACT_KEY, null, sourceA),
                ScriptedSendMessageUseCase.Sent(OTHER_QUICK_TEXT, CONTACT_KEY, null, sourceA),
            ),
            scripted.sent,
        )
        assertEquals(QUICK_TEXT, fieldText(), "quick chat must not consume an equal composer draft")
        assertEquals(QUICK_TEXT, viewModel.draftMessage.value)
        onNodeWithContentDescription(CANCEL_REPLY).assertIsDisplayed()

        secondQuickGate.complete(Unit)
        firstQuickGate.complete(Unit)
        waitUntil { scripted.finished.size == 2 }
        waitForIdle()
        assertEquals(QUICK_TEXT, fieldText(), "an accepted quick chat must not clear an equal composer draft")
        assertEquals(QUICK_TEXT, viewModel.draftMessage.value)
        onNodeWithContentDescription(CANCEL_REPLY).assertIsDisplayed()

        clickComposerSend()
        waitUntil { scripted.sent.size == 3 }
        assertEquals(
            ScriptedSendMessageUseCase.Sent(QUICK_TEXT, CONTACT_KEY, REPLY_PACKET_ID, sourceA),
            scripted.sent.last(),
        )
        assertEquals(QUICK_TEXT, fieldText(), "the composer keeps its draft until the send is accepted")
        onNodeWithContentDescription(CANCEL_REPLY).assertIsDisplayed()

        composerGate.complete(Unit)
        waitUntil { scripted.finished.size == 3 }
        waitUntil { fieldText().isEmpty() }
        waitUntil { onAllNodesWithContentDescription(CANCEL_REPLY).fetchSemanticsNodes().isEmpty() }
        waitUntil { viewModel.draftMessage.value == "" }
        waitForIdle()
        assertEquals(QUICK_TEXT, scripted.sent.last().text)
    }

    @Test
    fun quickChatRefusalAndConnectionOrSourceStalenessKeepTheDraftAndReplyTarget() = runComposeUiTest {
        seedConversation()
        sendMessageUseCase.outcome = SendMessageOutcome.Refused
        val viewModel =
            buildViewModel(
                quickChatActions =
                listOf(
                    QuickChatAction(
                        uuid = 1L,
                        name = QUICK_ONE_LABEL,
                        message = QUICK_TEXT,
                        mode = QuickChatAction.Mode.Instant,
                        position = 0,
                    ),
                ),
                showQuickChatEnabled = true,
            )
        show(viewModel)
        waitUntil { onAllNodesWithText(ROW_TEXT).fetchSemanticsNodes().isNotEmpty() }
        waitUntil { viewModel.currentDraftOwner()?.contactKey == CONTACT_KEY }
        captureReply()
        waitUntil { onAllNodesWithText(QUICK_ONE_LABEL).fetchSemanticsNodes().isNotEmpty() }
        replaceComposerText(KEPT_DRAFT)
        waitUntil { viewModel.draftMessage.value == KEPT_DRAFT }
        waitForIdle()

        onNodeWithText(QUICK_ONE_LABEL).assertIsEnabled().performSemanticsAction(SemanticsActions.OnClick)
        waitUntil { sendMessageUseCase.sent.size == 1 }
        waitForIdle()
        assertEquals(listOf(FakeSendMessageUseCase.Sent(QUICK_TEXT, CONTACT_KEY, null)), sendMessageUseCase.sent)
        assertEquals(KEPT_DRAFT, fieldText(), "a refused quick chat must not consume the composer draft")
        assertEquals(KEPT_DRAFT, viewModel.draftMessage.value)
        onNodeWithContentDescription(CANCEL_REPLY).assertIsDisplayed()

        val connectedAction =
            assertNotNull(
                onNodeWithText(QUICK_ONE_LABEL)
                    .assertIsEnabled()
                    .fetchSemanticsNode()
                    .config[SemanticsActions.OnClick]
                    .action,
            )
        runOnUiThread {
            connectionStateProvider.setConnectionState(ConnectionState.Disconnected)
            connectedAction()
        }
        waitForIdle()
        assertEquals(1, sendMessageUseCase.sent.size, "a disconnected radio refuses the quick action")
        assertEquals(KEPT_DRAFT, fieldText())
        onNodeWithContentDescription(CANCEL_REPLY).assertIsDisplayed()

        connectionStateProvider.setConnectionState(ConnectionState.Connected)
        waitForIdle()
        val sourceAAction =
            assertNotNull(
                onNodeWithText(QUICK_ONE_LABEL)
                    .assertIsEnabled()
                    .fetchSemanticsNode()
                    .config[SemanticsActions.OnClick]
                    .action,
            )
        val sourceB = DatabaseSource()
        runOnUiThread {
            packetRepository.publishMessageSource(sourceB)
            sourceAAction()
        }
        waitForIdle()
        assertEquals(1, sendMessageUseCase.sent.size, "a click captured under the superseded source is refused")
        assertTrue(packetRepository.draftWrites.none { it.source == sourceB && it.draft == QUICK_TEXT })
    }

    @Test
    fun appendingQuickChatEditsTheDraftAndTheNextComposerSendStillReplies() = runComposeUiTest {
        seedConversation()
        val viewModel =
            buildViewModel(
                quickChatActions =
                listOf(
                    QuickChatAction(
                        uuid = 1L,
                        name = QUICK_APPEND_LABEL,
                        message = APPEND_TEXT,
                        mode = QuickChatAction.Mode.Append,
                        position = 0,
                    ),
                ),
                showQuickChatEnabled = true,
            )
        show(viewModel)
        waitUntil { onAllNodesWithText(ROW_TEXT).fetchSemanticsNodes().isNotEmpty() }
        waitUntil { viewModel.currentDraftOwner()?.contactKey == CONTACT_KEY }
        captureReply()
        waitUntil { onAllNodesWithText(QUICK_APPEND_LABEL).fetchSemanticsNodes().isNotEmpty() }

        onNodeWithText(QUICK_APPEND_LABEL).performClick()
        waitUntil { fieldText() == APPEND_TEXT }
        waitUntil { viewModel.draftMessage.value == APPEND_TEXT }
        waitForIdle()

        clickComposerSend()
        waitUntil { sendMessageUseCase.sent.isNotEmpty() }
        assertEquals(
            listOf(FakeSendMessageUseCase.Sent(APPEND_TEXT, CONTACT_KEY, REPLY_PACKET_ID)),
            sendMessageUseCase.sent,
        )
        waitUntil { fieldText().isEmpty() }
        waitUntil { onAllNodesWithContentDescription(CANCEL_REPLY).fetchSemanticsNodes().isEmpty() }
    }

    @Test
    fun screenRestorationStartsCleanAndTheReplySendIsPlain() = runComposeUiTest {
        seedConversation()
        val viewModel = buildViewModel()
        val harness = SaveRestoreHarness()
        val probe = SaveableProbe()
        setContent {
            MaterialTheme {
                harness.Content {
                    CompositionLocalProvider(LocalLifecycleOwner provides ResumedLifecycleOwner()) {
                        probe.Install()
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
        }
        waitUntil { onAllNodesWithText(ROW_TEXT).fetchSemanticsNodes().isNotEmpty() }
        waitUntil { probe.observed == 0 }
        captureReply()

        // A configuration change saves the saveable state, disposes the composition, and restores it. The probe set
        // before the save must come back from the saved values, proving the cycle really ran both halves; the reply
        // target is plain remember state, so the restored screen starts clean and the still-present same-id row is
        // never re-adopted.
        probe.set(7)
        waitForIdle()
        assertEquals(7, probe.observed)
        harness.saveAndRestore(this)
        waitUntil { onAllNodesWithContentDescription(CANCEL_REPLY).fetchSemanticsNodes().isEmpty() }
        assertEquals(7, probe.observed, "the probe must be restored from saved state, not re-initialized")
        waitForIdle()

        sendComposerText(FIRST_TEXT)
        waitUntil { sendMessageUseCase.sent.isNotEmpty() }

        assertEquals(
            listOf(FakeSendMessageUseCase.Sent(FIRST_TEXT, CONTACT_KEY, null)),
            sendMessageUseCase.sent,
        )
    }

    /** Captures the reply through the row's own UI: the bubble's double-click bar, then the actions sheet's Reply. */
    private fun ComposeUiTest.captureReply() {
        onNodeWithText(ROW_TEXT).performTouchInput { doubleClick() }
        onNodeWithContentDescription(MORE_ACTIONS_LABEL).performClick()
        onNodeWithText(REPLY_LABEL).performClick()
        waitUntil { onAllNodesWithContentDescription(CANCEL_REPLY).fetchSemanticsNodes().isNotEmpty() }
    }

    /** Types [text] into the composer and activates the real send button. */
    private fun ComposeUiTest.sendComposerText(text: String) {
        waitForIdle()
        val field = onNode(hasSetTextAction())
        field.requestFocus()
        waitForIdle()
        field.performTextInput(text)
        waitForIdle()
        field.assertTextContains(text, substring = true)
        // The field merges descendant semantics, so the merged "Send" node is the whole text field and a center
        // click lands in its text area. Address the field's clickable trailing button in the unmerged tree: the
        // innermost clickable node that owns the Send icon and is not the field itself.
        onNode(
            hasClickAction() and
                !hasSetTextAction() and
                hasAnyDescendant(hasContentDescription(SEND_LABEL)) and
                !hasAnyDescendant(hasClickAction()),
            useUnmergedTree = true,
        )
            .assertIsEnabled()
            .performSemanticsAction(SemanticsActions.OnClick)
        waitForIdle()
        assertEquals("", field.fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
    }

    private fun scriptedSend() = ScriptedSendMessageUseCase(packetRepository)

    private fun ComposeUiTest.fieldText(): String =
        onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.EditableText))
            .fetchSemanticsNode()
            .config[SemanticsProperties.EditableText]
            .text

    private fun ComposeUiTest.replaceComposerText(text: String) {
        waitForIdle()
        val field = onNode(hasSetTextAction())
        field.requestFocus()
        waitForIdle()
        field.performTextReplacement(text)
        waitForIdle()
    }

    private fun ComposeUiTest.clickComposerSend() {
        waitForIdle()
        onNode(
            hasClickAction() and
                !hasSetTextAction() and
                hasAnyDescendant(hasContentDescription(SEND_LABEL)) and
                !hasAnyDescendant(hasClickAction()),
            useUnmergedTree = true,
        )
            .assertIsEnabled()
            .performSemanticsAction(SemanticsActions.OnClick)
        waitForIdle()
    }

    private fun ComposeUiTest.show(viewModel: MessageViewModel, generation: MutableState<Int> = mutableStateOf(0)) =
        setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides ResumedLifecycleOwner()) {
                MaterialTheme {
                    key(generation.value) {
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
        }

    private fun buildViewModel(
        sendUseCase: SendMessageUseCase = sendMessageUseCase,
        quickChatActions: List<QuickChatAction> = emptyList(),
        showQuickChatEnabled: Boolean = false,
    ): MessageViewModel {
        connectionStateProvider.setConnectionState(ConnectionState.Connected)
        return MessageViewModel(
            savedStateHandle = SavedStateHandle(mapOf("contactKey" to CONTACT_KEY)),
            nodeRepository = nodeRepository,
            radioConfigRepository = FakeRadioConfigRepository(),
            quickChatActionRepository = FakeQuickChatActionRepository().apply { setActions(quickChatActions) },
            connectionStateProvider = connectionStateProvider,
            messagingController = FakeMessagingController(),
            packetRepository = packetRepository,
            uiPrefs = FakeUiPrefs().apply { this.showQuickChat.value = showQuickChatEnabled },
            customEmojiPrefs = FakeCustomEmojiPrefs(),
            homoglyphEncodingPrefs = FakeHomoglyphPrefs(),
            filterPrefs = FakeFilterPrefs(),
            meshNotificationManager = FakeMeshNotificationManager(),
            activeConversationTracker = ActiveConversationTracker(),
            sendMessageUseCase = sendUseCase,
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
            .also { viewModelStore.put("MessageReplySendRouteTest", it) }
    }

    private fun seedConversation() {
        val ourNode = TestDataFactory.createTestNode(num = OUR_NODE_NUM, userId = OUR_USER_ID)
        nodeRepository.setOurNode(ourNode)
        nodeRepository.setNodes(
            listOf(
                ourNode,
                TestDataFactory.createTestNode(
                    num = REMOTE_NODE_NUM,
                    userId = REMOTE_USER_ID,
                    longName = "Remote Node",
                    shortName = "R",
                ),
            ),
        )
        packetRepository.seedPacket(
            PersistedPacketId(0, 1L),
            CONTACT_KEY,
            receivedPacket(REPLY_PACKET_ID, ROW_TEXT),
            receivedTime = 1_000L,
        )
    }

    private fun receivedPacket(id: Int, text: String) = DataPacket(to = CONTACT_KEY, channel = 0, text = text).apply {
        this.id = id
        from = REMOTE_USER_ID
    }

    private class ScriptedSendMessageUseCase(private val packetRepository: FakePacketRepository? = null) :
        SendMessageUseCase {
        data class Sent(
            val text: String,
            val contactKey: String,
            val replyId: Int?,
            val expectedSource: DatabaseSource?,
        )

        val sent = mutableListOf<Sent>()
        val finished = mutableListOf<Sent>()
        val gates = mutableListOf<CompletableDeferred<Unit>>()

        override suspend fun invoke(
            text: String,
            contactKey: String,
            replyId: Int?,
            expectedSource: DatabaseSource?,
            clearDraftMatching: DraftClear?,
        ): SendMessageOutcome {
            val entry = Sent(text, contactKey, replyId, expectedSource)
            sent += entry
            val result =
                if (expectedSource != null && clearDraftMatching != null && packetRepository != null) {
                    val queued =
                        DataPacket(
                            to = contactKey,
                            channel = ContactKey(contactKey).channelOrNull ?: 0,
                            text = text,
                            replyId = replyId,
                        )
                            .apply {
                                id = 1
                                status = MessageStatus.QUEUED
                            }
                    if (
                        packetRepository.saveQueuedPacketAdmitted(
                            myNodeNum = 0,
                            contactKey = contactKey,
                            packet = queued,
                            receivedTime = 0L,
                            source = expectedSource,
                            clearDraftMatching = clearDraftMatching,
                        ) == null
                    ) {
                        SendMessageOutcome.Refused
                    } else {
                        SendMessageOutcome.Queued(1)
                    }
                } else {
                    SendMessageOutcome.Queued(1)
                }
            gates.removeFirstOrNull()?.await()
            finished += entry
            return result
        }

        override suspend fun resend(uuid: Long, contactKey: String, source: DatabaseSource?): SendMessageOutcome =
            SendMessageOutcome.Refused
    }

    private class ScreenTranslationService : MessageTranslationService {
        override suspend fun translate(text: String, targetLocale: String): TranslationResult =
            TranslationResult.Unavailable

        override suspend fun isLanguageAvailable(locale: String): Boolean = false

        override suspend fun downloadLanguageModels(languageTags: List<String>): DownloadResult = DownloadResult.Success
    }

    private class ResumedLifecycleOwner : LifecycleOwner {
        override val lifecycle: LifecycleRegistry =
            LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.RESUMED }
    }

    private companion object {
        const val CONTACT_KEY = "0!12345678"
        const val OUR_NODE_NUM = 1
        const val OUR_USER_ID = "!00000001"
        const val REMOTE_NODE_NUM = 0x12345678
        const val REMOTE_USER_ID = "!12345678"
        const val REPLY_PACKET_ID = 123
        const val OTHER_PACKET_ID = 124
        const val ROW_TEXT = "message one"
        const val OTHER_ROW_TEXT = "message two"
        const val FIRST_TEXT = "first reply"
        const val SECOND_TEXT = "second message"
        const val QUICK_TEXT = "quick hello"
        const val OTHER_QUICK_TEXT = "quick check-in"
        const val APPEND_TEXT = "appended quick text"
        const val KEPT_DRAFT = "draft kept"
        const val QUICK_ONE_LABEL = "Quick One"
        const val QUICK_TWO_LABEL = "Quick Two"
        const val QUICK_APPEND_LABEL = "Quick Append"
        const val MORE_ACTIONS_LABEL = "More message actions"
        const val REPLY_LABEL = "Reply"
        const val CANCEL_REPLY = "Cancel reply"
        const val SEND_LABEL = "Send"
    }
}
