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
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.text.AnnotatedString
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.meshtastic.core.model.ContactKey
import org.meshtastic.core.model.DataPacket
import org.meshtastic.core.model.DatabaseSource
import org.meshtastic.core.model.DraftClear
import org.meshtastic.core.model.MessageStatus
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
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The composer owns one database generation at a time: a publication resets the field before its draft is read, typing
 * while that read is held survives it, and a reset or restore never writes the superseded database's text — including a
 * programmatic blank — into the replacement.
 */
@OptIn(ExperimentalTestApi::class, ExperimentalCoroutinesApi::class)
class MessageDraftHandoffUiTest {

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
    fun typingWhileTheReplacementDraftIsHeldSurvivesAndNeverSendsOrWritesTheOldDraft() = runComposeUiTest {
        seedConversation()
        packetRepository.seedDraft(CONTACT_KEY, OLD_DRAFT)
        val viewModel = buildViewModel()
        show(viewModel)
        waitUntil { fieldText() == OLD_DRAFT }

        val gate = CompletableDeferred<Unit>()
        packetRepository.holdDraftReads = gate
        val sourceB = DatabaseSource()
        packetRepository.seedDraft(CONTACT_KEY, REPLACEMENT_DRAFT, sourceB)
        packetRepository.publishMessageSource(sourceB)

        // Ownership resets immediately on the publication, before the replacement draft read completes.
        waitUntil {
            fieldText().isEmpty() && viewModel.messageSource.value == sourceB && packetRepository.startedDraftReads >= 2
        }
        waitForIdle()
        assertEquals(emptyList(), packetRepository.draftWrites, "the handoff reset must not write a blank draft")

        // Typing under B happens while B's stored draft read is still held.
        replaceComposerText("typed in B")
        assertEquals("typed in B", fieldText())
        waitUntil { viewModel.draftMessage.value == "typed in B" }

        gate.complete(Unit)
        waitUntil { packetRepository.completedDraftReads >= 2 }
        waitForIdle()
        assertEquals("typed in B", fieldText(), "the delayed stored draft must not overwrite B's typed text")
        assertEquals("typed in B", viewModel.draftMessage.value)
        assertEquals("typed in B", viewModel.draftRestore.value?.text)
        assertFalse(viewModel.draftRestore.value?.reset ?: true)

        clickSend()
        waitUntil { sendMessageUseCase.sent.isNotEmpty() }
        assertEquals(listOf(FakeSendMessageUseCase.Sent("typed in B", CONTACT_KEY, null)), sendMessageUseCase.sent)
        assertTrue(sendMessageUseCase.sent.none { it.text.contains(OLD_DRAFT) || it.text.contains(REPLACEMENT_DRAFT) })

        waitUntil { packetRepository.draftWrites.any { it.source == sourceB && it.draft.isEmpty() && it.applied } }
        assertTrue(packetRepository.draftWrites.none { it.draft == OLD_DRAFT || it.draft == REPLACEMENT_DRAFT })
        assertTrue(
            packetRepository.draftWrites.all { it.source == sourceB },
            "no write may carry the superseded source",
        )
    }

    @Test
    fun aHandoffWithoutEditsLoadsTheDelayedReplacementDraftWithoutWritingABlank() = runComposeUiTest {
        seedConversation()
        packetRepository.seedDraft(CONTACT_KEY, OLD_DRAFT)
        val viewModel = buildViewModel()
        show(viewModel)
        waitUntil { fieldText() == OLD_DRAFT }

        val gate = CompletableDeferred<Unit>()
        packetRepository.holdDraftReads = gate
        val sourceB = DatabaseSource()
        packetRepository.seedDraft(CONTACT_KEY, REPLACEMENT_DRAFT, sourceB)
        packetRepository.publishMessageSource(sourceB)
        waitUntil {
            fieldText().isEmpty() && viewModel.messageSource.value == sourceB && packetRepository.startedDraftReads >= 2
        }
        waitForIdle()
        assertEquals(emptyList(), packetRepository.draftWrites, "the handoff reset must not clear B's stored draft")

        gate.complete(Unit)
        waitUntil { packetRepository.completedDraftReads >= 2 }
        waitUntil { fieldText() == REPLACEMENT_DRAFT }
        assertTrue(packetRepository.draftWrites.isEmpty(), "the replacement draft loads without writing a blank")
    }

    @Test
    fun anInitialPrefillSurvivesTheInitialLoadAndRecreationButNotASourceHandoff() = runComposeUiTest {
        seedConversation()
        packetRepository.seedDraft(CONTACT_KEY, OLD_DRAFT)
        val initialGate = CompletableDeferred<Unit>()
        packetRepository.holdDraftReads = initialGate
        val generation = mutableStateOf(0)
        val viewModel = buildViewModel()
        show(viewModel, initialText = PREFILL, generation = generation)

        waitUntil { fieldText() == PREFILL }
        waitUntil { packetRepository.startedDraftReads >= 1 }
        initialGate.complete(Unit)
        waitUntil { packetRepository.completedDraftReads >= 1 }
        waitUntil { viewModel.draftMessage.value == PREFILL }
        waitForIdle()
        assertEquals(PREFILL, fieldText(), "the first load must not replace an initial prefill")

        // Recreation must restore the prefill the view model now owns instead of the older stored draft.
        generation.value++
        waitUntil { fieldText() == PREFILL }
        assertEquals(PREFILL, viewModel.draftMessage.value)

        val handoffGate = CompletableDeferred<Unit>()
        packetRepository.holdDraftReads = handoffGate
        val sourceB = DatabaseSource()
        packetRepository.seedDraft(CONTACT_KEY, REPLACEMENT_DRAFT, sourceB)
        packetRepository.publishMessageSource(sourceB)

        waitUntil {
            fieldText().isEmpty() && viewModel.messageSource.value == sourceB && packetRepository.startedDraftReads >= 2
        }
        waitForIdle()
        assertEquals(
            emptyList(),
            packetRepository.draftWrites,
            "the handoff reset must not persist the cleared prefill",
        )

        handoffGate.complete(Unit)
        waitUntil { packetRepository.completedDraftReads >= 2 }
        waitUntil { fieldText() == REPLACEMENT_DRAFT }
    }

    @Test
    fun aHeldSendClickFromThePreviousSourceIsRefusedAfterASourcePublication() = runComposeUiTest {
        seedConversation()
        val viewModel = buildViewModel()
        show(viewModel)
        waitUntil { viewModel.draftRestore.value?.contactKey == CONTACT_KEY }
        replaceComposerText("text from A")
        waitUntil { viewModel.draftMessage.value == "text from A" }
        waitForIdle()
        val staleSendAction = assertNotNull(sendAction())
        val sourceB = DatabaseSource()

        // Publish the replacement and invoke the already-enabled send action in one UI task, before recomposition or
        // the publication effects can replace the field or clear the source A state.
        runOnUiThread {
            packetRepository.publishMessageSource(sourceB)
            staleSendAction()
        }
        waitForIdle()
        assertTrue(sendMessageUseCase.sent.isEmpty(), "a send captured under the superseded source must be refused")
        assertTrue(packetRepository.draftWrites.none { it.draft == "text from A" && it.source == sourceB })
    }

    @Test
    fun sendButtonAndEnterShareOnePendingSubmission() = runComposeUiTest {
        seedConversation()
        val scripted = scriptedSend()
        val sendGate = CompletableDeferred<Unit>()
        scripted.gates += sendGate
        val viewModel = buildViewModel(scripted)
        show(viewModel)
        waitUntil { viewModel.draftRestore.value?.contactKey == CONTACT_KEY }
        val sourceA = assertNotNull(viewModel.currentDraftOwner()).source
        replaceComposerText("hello")
        waitUntil { viewModel.draftMessage.value == "hello" }
        waitForIdle()

        clickSendButton()
        waitUntil { scripted.sent.size == 1 }
        pressEnterToSend()
        waitForIdle()
        assertEquals(1, scripted.sent.size, "Enter must not submit the pending draft again")
        assertEquals("hello", fieldText())

        sendGate.complete(Unit)
        waitUntil { fieldText().isEmpty() }
        waitForIdle()
        assertEquals(listOf(ScriptedSendMessageUseCase.Sent("hello", CONTACT_KEY, null, sourceA)), scripted.sent)
        waitUntil { viewModel.draftMessage.value == "" }
    }

    @Test
    fun enterAndSendButtonShareOnePendingSubmission() = runComposeUiTest {
        seedConversation()
        val scripted = scriptedSend()
        val sendGate = CompletableDeferred<Unit>()
        scripted.gates += sendGate
        val viewModel = buildViewModel(scripted)
        show(viewModel)
        waitUntil { viewModel.draftRestore.value?.contactKey == CONTACT_KEY }
        val sourceA = assertNotNull(viewModel.currentDraftOwner()).source
        replaceComposerText("hello")
        waitUntil { viewModel.draftMessage.value == "hello" }
        waitForIdle()

        pressEnterToSend()
        waitUntil { scripted.sent.size == 1 }
        clickSendButton()
        waitForIdle()
        assertEquals(1, scripted.sent.size, "Send must not submit the pending draft again")
        assertEquals("hello", fieldText())

        sendGate.complete(Unit)
        waitUntil { fieldText().isEmpty() }
        waitForIdle()
        assertEquals(listOf(ScriptedSendMessageUseCase.Sent("hello", CONTACT_KEY, null, sourceA)), scripted.sent)
        waitUntil { viewModel.draftMessage.value == "" }
    }

    @Test
    fun refusalReleasesThePendingSubmissionForRetry() = runComposeUiTest {
        seedConversation()
        sendMessageUseCase.outcome = SendMessageOutcome.Refused
        val viewModel = buildViewModel()
        show(viewModel)
        waitUntil { viewModel.draftRestore.value?.contactKey == CONTACT_KEY }
        val sourceA = assertNotNull(viewModel.currentDraftOwner()).source
        replaceComposerText("hello")
        waitUntil { viewModel.draftMessage.value == "hello" }
        waitForIdle()

        clickSendButton()
        waitForIdle()
        assertEquals(1, sendMessageUseCase.sent.size)
        assertEquals("hello", fieldText())
        assertEquals("hello", viewModel.draftMessage.value)

        sendMessageUseCase.outcome = SendMessageOutcome.Queued(1)
        clickSendButton()
        waitUntil { fieldText().isEmpty() }
        waitForIdle()
        assertEquals(2, sendMessageUseCase.sent.size)
        assertEquals(listOf<DatabaseSource?>(sourceA, sourceA), sendMessageUseCase.sentSources)
        waitUntil { viewModel.draftMessage.value == "" }
    }

    @Test
    fun failureAndCancellationReleaseThePendingSubmissionForRetry() = runComposeUiTest {
        seedConversation()
        val viewModel = buildViewModel()
        show(viewModel)
        waitUntil { viewModel.draftRestore.value?.contactKey == CONTACT_KEY }
        val sourceA = assertNotNull(viewModel.currentDraftOwner()).source
        replaceComposerText("hello")
        waitUntil { viewModel.draftMessage.value == "hello" }
        waitForIdle()

        sendMessageUseCase.failure = IllegalStateException("send failed")
        clickSendButton()
        waitForIdle()
        assertEquals(1, sendMessageUseCase.sent.size)
        assertEquals("hello", fieldText())
        assertEquals("hello", viewModel.draftMessage.value)
        sendMessageUseCase.failure = null
        clickSendButton()
        waitUntil { fieldText().isEmpty() }
        waitForIdle()
        assertEquals(2, sendMessageUseCase.sent.size)
        waitUntil { viewModel.draftMessage.value == "" }

        replaceComposerText("cancelled")
        waitUntil { viewModel.draftMessage.value == "cancelled" }
        waitForIdle()
        sendMessageUseCase.failure = CancellationException("cancelled")
        clickSendButton()
        waitForIdle()
        assertEquals(3, sendMessageUseCase.sent.size)
        assertEquals("cancelled", fieldText())
        assertEquals("cancelled", viewModel.draftMessage.value)
        sendMessageUseCase.failure = null
        clickSendButton()
        waitUntil { fieldText().isEmpty() }
        waitForIdle()
        assertEquals(4, sendMessageUseCase.sent.size)
        assertEquals(listOf<DatabaseSource?>(sourceA, sourceA, sourceA, sourceA), sendMessageUseCase.sentSources)
        waitUntil { viewModel.draftMessage.value == "" }
    }

    @Test
    fun lateAcceptancePreservesANewerEditAndDoesNotReleaseItsReservation() = runComposeUiTest {
        seedConversation()
        val scripted = scriptedSend()
        val firstGate = CompletableDeferred<Unit>()
        val secondGate = CompletableDeferred<Unit>()
        scripted.gates += firstGate
        scripted.gates += secondGate
        val viewModel = buildViewModel(scripted)
        show(viewModel)
        waitUntil { viewModel.draftRestore.value?.contactKey == CONTACT_KEY }
        replaceComposerText("first")
        waitUntil { viewModel.draftMessage.value == "first" }
        waitForIdle()

        clickSendButton()
        waitUntil { scripted.sent.size == 1 }
        replaceComposerText("second")
        waitUntil { viewModel.draftMessage.value == "second" }
        waitForIdle()
        clickSendButton()
        waitUntil { scripted.sent.size == 2 }

        firstGate.complete(Unit)
        waitUntil { scripted.finished.size == 1 }
        waitForIdle()
        assertEquals("second", fieldText(), "a late acceptance must not clear the newer edit")
        assertEquals("second", viewModel.draftMessage.value)
        clickSendButton()
        waitForIdle()
        assertEquals(2, scripted.sent.size, "a late completion must not release the newer reservation")

        secondGate.complete(Unit)
        waitUntil { scripted.finished.size == 2 }
        waitUntil { fieldText().isEmpty() }
        waitForIdle()
        assertEquals(listOf("first", "second"), scripted.sent.map { it.text })
        waitUntil { viewModel.draftMessage.value == "" }
    }

    @Test
    fun initialPrefillAcceptanceClearsAfterSameSourceOwnershipAdoption() = runComposeUiTest {
        seedConversation()
        packetRepository.seedDraft(CONTACT_KEY, REPLACEMENT_DRAFT)
        val initialGate = CompletableDeferred<Unit>()
        packetRepository.holdDraftReads = initialGate
        val scripted = scriptedSend()
        val sendGate = CompletableDeferred<Unit>()
        scripted.gates += sendGate
        val viewModel = buildViewModel(scripted)
        show(viewModel, initialText = PREFILL)
        waitUntil { fieldText() == PREFILL }
        waitUntil { packetRepository.startedDraftReads >= 1 }
        val sourceA = assertNotNull(viewModel.currentDraftOwner()).source
        // The held read stays held; only later reads — including the send's own prior-resolution read — proceed.
        packetRepository.holdDraftReads = null

        clickSendButton()
        waitUntil { scripted.sent.size == 1 }
        assertEquals(PREFILL, fieldText())

        initialGate.complete(Unit)
        waitUntil { packetRepository.completedDraftReads >= 1 }
        waitUntil { viewModel.draftMessage.value == PREFILL }
        waitForIdle()
        assertEquals(PREFILL, fieldText(), "initial same-source ownership adoption keeps the pending prefill")

        sendGate.complete(Unit)
        waitUntil { scripted.finished.size == 1 }
        waitUntil { fieldText().isEmpty() }
        waitUntil { viewModel.draftMessage.value == "" }
        waitUntil { packetRepository.draftWrites.any { it.source == sourceA && it.draft.isEmpty() && it.applied } }
        assertTrue(
            packetRepository.draftWrites.none { it.draft == PREFILL && it.applied },
            "restore-first acceptance must not save the consumed prefill back as a draft",
        )
        assertEquals(listOf(ScriptedSendMessageUseCase.Sent(PREFILL, CONTACT_KEY, null, sourceA)), scripted.sent)
    }

    @Test
    fun acceptedPrefillDoesNotReturnWhenTheStoredDraftPublishesBeforeAcceptance() = runComposeUiTest {
        seedConversation()
        packetRepository.seedDraft(CONTACT_KEY, REPLACEMENT_DRAFT)
        val initialGate = CompletableDeferred<Unit>()
        packetRepository.holdDraftReads = initialGate
        val scripted = scriptedSend()
        val sendGate = CompletableDeferred<Unit>()
        scripted.gates += sendGate
        val viewModel = buildViewModel(scripted)
        show(viewModel, initialText = PREFILL)
        waitUntil { fieldText() == PREFILL }
        waitUntil { packetRepository.startedDraftReads >= 1 }
        // The held read stays held; only later reads — including the send's own prior-resolution read — proceed.
        packetRepository.holdDraftReads = null

        clickSendButton()
        waitUntil { scripted.sent.size == 1 }

        val publication = CompletableDeferred<Unit>()
        val observer =
            CoroutineScope(Dispatchers.Default).launch {
                viewModel.draftRestore
                    .filter { it?.contactKey == CONTACT_KEY && it?.prefill == PREFILL && it?.text == REPLACEMENT_DRAFT }
                    .first()
                publication.complete(Unit)
            }
        try {
            // Publish the stored-draft restore first; its UI effect has not run until the test pumps frames.
            runOnUiThread { initialGate.complete(Unit) }
            runBlocking { withTimeout(5_000L) { publication.await() } }
            assertEquals(REPLACEMENT_DRAFT, viewModel.draftMessage.value)
            assertEquals(PREFILL, viewModel.draftRestore.value?.prefill)

            // Accept the send before any composition applies that restore.
            runOnUiThread { sendGate.complete(Unit) }
            waitUntil { scripted.finished.size == 1 }
            waitUntil { fieldText().isEmpty() && viewModel.draftMessage.value == "" }
            waitForIdle()

            assertEquals(
                "",
                fieldText(),
                "the accepted prefill must not reappear from the pending stored-draft restore",
            )
            assertEquals("", viewModel.draftMessage.value, "the view model draft must end empty")
            assertNull(viewModel.draftRestore.value?.prefill, "the consumed prefill must stay consumed")
            assertTrue(
                packetRepository.draftWrites.none { it.draft == PREFILL && it.applied },
                "the consumed prefill must not be saved as the draft",
            )
        } finally {
            initialGate.complete(Unit)
            sendGate.complete(Unit)
            observer.cancel()
        }
    }

    @Test
    fun newerEditBackToTheInitialPrefillTextSurvivesItsPendingAcceptance() = runComposeUiTest {
        seedConversation()
        packetRepository.seedDraft(CONTACT_KEY, REPLACEMENT_DRAFT)
        val initialGate = CompletableDeferred<Unit>()
        packetRepository.holdDraftReads = initialGate
        val scripted = scriptedSend()
        val sendGate = CompletableDeferred<Unit>()
        scripted.gates += sendGate
        val viewModel = buildViewModel(scripted)
        show(viewModel, initialText = PREFILL)
        waitUntil { fieldText() == PREFILL }
        waitUntil { packetRepository.startedDraftReads >= 1 }
        // The held read stays held; only later reads — including the send's own prior-resolution read — proceed.
        packetRepository.holdDraftReads = null

        clickSendButton()
        waitUntil { scripted.sent.size == 1 }
        waitUntil { packetRepository.admittedSaves.size == 1 }
        val blankWritesAfterAdmission = packetRepository.draftWrites.count { it.draft.isEmpty() && it.applied }
        initialGate.complete(Unit)
        waitUntil { packetRepository.completedDraftReads >= 1 }
        waitUntil { viewModel.draftMessage.value == PREFILL }
        waitForIdle()

        replaceComposerText("changed")
        waitUntil { viewModel.draftMessage.value == "changed" }
        waitForIdle()
        replaceComposerText(PREFILL)
        waitUntil { viewModel.draftMessage.value == PREFILL }
        waitForIdle()

        sendGate.complete(Unit)
        waitUntil { scripted.finished.size == 1 }
        waitForIdle()
        assertEquals(PREFILL, fieldText(), "a newer edit back to the same text must not be cleared as the sent prefill")
        assertEquals(PREFILL, viewModel.draftMessage.value)
        assertEquals(
            blankWritesAfterAdmission,
            packetRepository.draftWrites.count { it.draft.isEmpty() && it.applied },
            "acceptance must not add another blank write over the newer edit",
        )
    }

    @Test
    fun whitespaceEditTypedBeforeTheLatePrefillRestoreSurvivesTheAcceptedSend() = runComposeUiTest {
        assertWhitespaceEditAfterSubmitSurvives(editBeforeRestore = true)
    }

    @Test
    fun whitespaceEditTypedBeforeTheSendAcceptanceSurvivesTheAcceptedSend() = runComposeUiTest {
        assertWhitespaceEditAfterSubmitSurvives(editBeforeRestore = false)
    }

    /**
     * Submits the prefill, then appends whitespace in one UI task before the snapshot collector can drain it. The edit
     * races either the late stored-draft restore ([editBeforeRestore]) or the send's acceptance; in both orderings the
     * restored field and the view model's draft must still agree on the edited text.
     */
    private fun ComposeUiTest.assertWhitespaceEditAfterSubmitSurvives(editBeforeRestore: Boolean) {
        seedConversation()
        packetRepository.seedDraft(CONTACT_KEY, REPLACEMENT_DRAFT)
        val initialGate = CompletableDeferred<Unit>()
        packetRepository.holdDraftReads = initialGate
        val scripted = scriptedSend()
        val sendGate = CompletableDeferred<Unit>()
        scripted.gates += sendGate
        val viewModel = buildViewModel(scripted)
        show(viewModel, initialText = PREFILL)
        waitUntil { fieldText() == PREFILL }
        waitUntil { packetRepository.startedDraftReads >= 1 }
        // The held read stays held; only later reads — including the send's own prior-resolution read — proceed.
        packetRepository.holdDraftReads = null

        clickSendButton()
        waitUntil { scripted.sent.size == 1 }
        waitUntil { packetRepository.admittedSaves.size == 1 }
        val blankWritesAfterAdmission = packetRepository.draftWrites.count { it.draft.isEmpty() && it.applied }

        val setFieldText =
            assertNotNull(
                onNode(hasSetTextAction()).fetchSemanticsNode().config[SemanticsActions.SetText].action,
            )
        runOnUiThread {
            setFieldText(AnnotatedString("$PREFILL "))
            if (editBeforeRestore) {
                initialGate.complete(Unit)
            } else {
                sendGate.complete(Unit)
            }
        }
        if (editBeforeRestore) {
            waitUntil { viewModel.draftMessage.value == "$PREFILL " }
            waitForIdle()
        } else {
            waitUntil { scripted.finished.size == 1 }
            waitForIdle()
            assertEquals(
                "$PREFILL ",
                fieldText(),
                "acceptance before the restore or collector drains must not clear the pending whitespace edit",
            )
            initialGate.complete(Unit)
            waitUntil { viewModel.draftMessage.value == "$PREFILL " }
            waitForIdle()
        }
        assertEquals("$PREFILL ", fieldText(), "the restored field must keep the edited text")
        assertEquals("$PREFILL ", viewModel.draftMessage.value, "the restored field and draft must agree")

        sendGate.complete(Unit)
        waitUntil { scripted.finished.size == 1 }
        waitForIdle()
        assertEquals(
            "$PREFILL ",
            fieldText(),
            "a whitespace edit typed after submission must survive the accepted send",
        )
        assertEquals("$PREFILL ", viewModel.draftMessage.value)
        if (editBeforeRestore) {
            assertEquals(
                blankWritesAfterAdmission,
                packetRepository.draftWrites.count { it.draft.isEmpty() && it.applied },
                "acceptance must not add another blank write over the newer whitespace edit",
            )
        }
    }

    @Test
    fun sourceHandoffDuringAnInitialPrefillSendPreservesTheReplacementComposer() = runComposeUiTest {
        seedConversation()
        packetRepository.seedDraft(CONTACT_KEY, OLD_DRAFT)
        val gate = CompletableDeferred<Unit>()
        packetRepository.holdDraftReads = gate
        val scripted = scriptedSend()
        val sendGate = CompletableDeferred<Unit>()
        scripted.gates += sendGate
        val viewModel = buildViewModel(scripted)
        show(viewModel, initialText = PREFILL)
        waitUntil { fieldText() == PREFILL }
        waitUntil { packetRepository.startedDraftReads >= 1 }
        // The held read stays held; only later reads — including the send's own prior-resolution read — proceed.
        packetRepository.holdDraftReads = null

        clickSendButton()
        waitUntil { scripted.sent.size == 1 }
        val sourceB = DatabaseSource()
        packetRepository.seedDraft(CONTACT_KEY, REPLACEMENT_DRAFT, sourceB)
        packetRepository.publishMessageSource(sourceB)
        waitUntil { packetRepository.startedDraftReads >= 2 }
        gate.complete(Unit)
        waitUntil { packetRepository.completedDraftReads >= 2 }
        waitUntil { fieldText() == REPLACEMENT_DRAFT && viewModel.draftMessage.value == REPLACEMENT_DRAFT }
        waitForIdle()

        sendGate.complete(Unit)
        waitUntil { scripted.finished.size == 1 }
        waitForIdle()
        assertEquals(
            REPLACEMENT_DRAFT,
            fieldText(),
            "a source handoff must not let the old send clear the replacement",
        )
        assertEquals(REPLACEMENT_DRAFT, viewModel.draftMessage.value)
        assertTrue(packetRepository.draftWrites.none { it.source == sourceB && it.draft.isEmpty() && it.applied })
    }

    @Test
    fun acceptedDraftDoesNotReturnAfterSourceBThenBackToSourceA() = runComposeUiTest {
        seedConversation()
        packetRepository.seedDraft(CONTACT_KEY, OLD_DRAFT)
        val scripted = scriptedSend()
        val sendGate = CompletableDeferred<Unit>()
        scripted.gates += sendGate
        val viewModel = buildViewModel(scripted)
        show(viewModel)
        waitUntil { fieldText() == OLD_DRAFT }
        val sourceA = assertNotNull(viewModel.currentDraftOwner()).source
        replaceComposerText("sent in A")
        waitUntil { viewModel.draftMessage.value == "sent in A" }
        waitForIdle()

        clickSendButton()
        waitUntil { scripted.sent.size == 1 }
        val sourceB = DatabaseSource()
        packetRepository.seedDraft(CONTACT_KEY, REPLACEMENT_DRAFT, sourceB)
        packetRepository.publishMessageSource(sourceB)
        waitUntil {
            viewModel.messageSource.value == sourceB &&
                fieldText() == REPLACEMENT_DRAFT &&
                viewModel.draftMessage.value == REPLACEMENT_DRAFT
        }
        replaceComposerText("typed in B")
        waitUntil { viewModel.draftMessage.value == "typed in B" }
        waitForIdle()
        val writesBeforeAcceptance = packetRepository.draftWrites.size

        sendGate.complete(Unit)
        waitUntil { scripted.finished.size == 1 }
        waitForIdle()
        assertEquals("typed in B", fieldText(), "accepting A's send must not clear B's composer")
        assertEquals("typed in B", viewModel.draftMessage.value)
        assertTrue(
            packetRepository.draftWrites.none { it.source == sourceB && it.draft.isEmpty() && it.applied },
            "accepting A's send must not clear B's draft",
        )

        packetRepository.publishMessageSource(sourceA)
        waitUntil {
            viewModel.messageSource.value == sourceA && fieldText().isEmpty() && viewModel.draftMessage.value == ""
        }
        assertTrue(
            packetRepository.draftWrites.drop(writesBeforeAcceptance).none {
                it.draft == "sent in A" && it.applied
            },
            "the accepted draft must not be persisted again on return to source A",
        )
        assertEquals(listOf(ScriptedSendMessageUseCase.Sent("sent in A", CONTACT_KEY, null, sourceA)), scripted.sent)
    }

    @Test
    fun acceptedLoadedDraftDoesNotReturnAfterSourceBThenBackToSourceA() = runComposeUiTest {
        seedConversation()
        packetRepository.seedDraft(CONTACT_KEY, OLD_DRAFT)
        val scripted = scriptedSend()
        val sendGate = CompletableDeferred<Unit>()
        scripted.gates += sendGate
        val viewModel = buildViewModel(scripted)
        show(viewModel)
        waitUntil { fieldText() == OLD_DRAFT }
        val sourceA = assertNotNull(viewModel.currentDraftOwner()).source

        clickSendButton()
        waitUntil { scripted.sent.size == 1 }
        val sourceB = DatabaseSource()
        packetRepository.seedDraft(CONTACT_KEY, REPLACEMENT_DRAFT, sourceB)
        packetRepository.publishMessageSource(sourceB)
        waitUntil { viewModel.messageSource.value == sourceB && fieldText() == REPLACEMENT_DRAFT }

        sendGate.complete(Unit)
        waitUntil { scripted.finished.size == 1 }
        waitForIdle()
        assertEquals(REPLACEMENT_DRAFT, fieldText())
        assertEquals(REPLACEMENT_DRAFT, viewModel.draftMessage.value)

        packetRepository.publishMessageSource(sourceA)
        waitUntil {
            viewModel.messageSource.value == sourceA && fieldText().isEmpty() && viewModel.draftMessage.value == ""
        }
    }

    @Test
    fun newerEditInSourceASurvivesLateAcceptanceAfterSourceRoundTrip() = runComposeUiTest {
        seedConversation()
        val scripted = scriptedSend()
        val sendGate = CompletableDeferred<Unit>()
        scripted.gates += sendGate
        val viewModel = buildViewModel(scripted)
        show(viewModel)
        waitUntil { viewModel.draftRestore.value?.contactKey == CONTACT_KEY }
        val sourceA = assertNotNull(viewModel.currentDraftOwner()).source
        replaceComposerText("sent in A")
        waitUntil { viewModel.draftMessage.value == "sent in A" }
        waitForIdle()

        clickSendButton()
        waitUntil { scripted.sent.size == 1 }
        waitUntil { packetRepository.admittedSaves.size == 1 }
        val blankWritesAfterAdmission = packetRepository.draftWrites.count { it.draft.isEmpty() && it.applied }
        val sourceB = DatabaseSource()
        packetRepository.seedDraft(CONTACT_KEY, REPLACEMENT_DRAFT, sourceB)
        packetRepository.publishMessageSource(sourceB)
        waitUntil { viewModel.messageSource.value == sourceB && fieldText() == REPLACEMENT_DRAFT }
        packetRepository.publishMessageSource(sourceA)
        waitUntil {
            viewModel.messageSource.value == sourceA &&
                fieldText() == "sent in A" &&
                viewModel.draftMessage.value == "sent in A"
        }
        replaceComposerText("newer in A")
        waitUntil { viewModel.draftMessage.value == "newer in A" }
        waitForIdle()

        sendGate.complete(Unit)
        waitUntil { scripted.finished.size == 1 }
        waitForIdle()
        assertEquals("newer in A", fieldText(), "a late acceptance must preserve a newer edit in the captured source")
        assertEquals("newer in A", viewModel.draftMessage.value)
        assertEquals(
            blankWritesAfterAdmission,
            packetRepository.draftWrites.count { it.draft.isEmpty() && it.applied },
            "acceptance must not add another blank write over the newer edit",
        )
    }

    @Test
    fun clearingTheInitialPrefillDuringAHeldLoadDisarmsTheLoadedDraft() = runComposeUiTest {
        seedConversation()
        packetRepository.seedDraft(CONTACT_KEY, OLD_DRAFT)
        val gate = CompletableDeferred<Unit>()
        packetRepository.holdDraftReads = gate
        val viewModel = buildViewModel()
        show(viewModel, initialText = PREFILL)
        waitUntil { fieldText() == PREFILL }
        waitUntil { packetRepository.startedDraftReads >= 1 }

        replaceComposerText("")
        assertEquals("", fieldText())
        waitUntil { viewModel.draftMessage.value == "" }

        gate.complete(Unit)
        waitUntil { packetRepository.completedDraftReads >= 1 }
        waitForIdle()
        assertEquals("", fieldText(), "a newer clear disarms the delayed load")
        assertEquals("", viewModel.draftMessage.value)
        assertFalse(viewModel.draftRestore.value?.reset ?: true)
    }

    @Test
    fun screenRecreationKeepsAnUnsentDraftAndASourceHandoffStillClearsIt() = runComposeUiTest {
        seedConversation()
        packetRepository.seedDraft(CONTACT_KEY, OLD_DRAFT)
        val generation = mutableStateOf(0)
        val viewModel = buildViewModel()
        show(viewModel, generation = generation)
        waitUntil { fieldText() == OLD_DRAFT }

        replaceComposerText("unsent")
        waitUntil { viewModel.draftMessage.value == "unsent" }
        generation.value++
        waitUntil { fieldText() == "unsent" }

        val gate = CompletableDeferred<Unit>()
        packetRepository.holdDraftReads = gate
        val sourceB = DatabaseSource()
        packetRepository.publishMessageSource(sourceB)
        waitUntil {
            fieldText().isEmpty() && viewModel.messageSource.value == sourceB && packetRepository.startedDraftReads >= 2
        }
        waitForIdle()
        assertTrue(packetRepository.draftWrites.none { it.source == sourceB }, "no old draft may be written into B")

        gate.complete(Unit)
        waitUntil { packetRepository.completedDraftReads >= 2 }
        waitForIdle()
        assertEquals("", fieldText())
    }

    @Test
    fun recreatedScreenCannotResubmitADraftWhoseSendIsStillHeld() = runComposeUiTest {
        seedConversation()
        val scripted = scriptedSend()
        val sendGate = CompletableDeferred<Unit>()
        scripted.gates += sendGate
        val viewModel = buildViewModel(scripted)
        val generation = mutableStateOf(0)
        show(viewModel, generation = generation)
        waitUntil { viewModel.draftRestore.value?.contactKey == CONTACT_KEY }
        replaceComposerText("h")
        waitUntil { viewModel.draftMessage.value == "h" }
        waitForIdle()
        replaceComposerText("he")
        waitUntil { viewModel.draftMessage.value == "he" }
        waitForIdle()
        replaceComposerText("hello")
        waitUntil { viewModel.draftMessage.value == "hello" }
        waitForIdle()

        clickSendButton()
        waitUntil { scripted.sent.size == 1 }
        assertEquals("hello", fieldText())

        generation.value++
        waitUntil { fieldText() == "hello" }
        waitForIdle()

        clickSendButton()
        waitForIdle()
        pressEnterToSend()
        waitForIdle()
        assertEquals(1, scripted.sent.size, "restored unchanged text must not submit the held draft again")

        sendGate.complete(Unit)
        waitUntil { scripted.finished.size == 1 }
        waitUntil { fieldText().isEmpty() }
        waitUntil { viewModel.draftMessage.value == "" }
    }

    @Test
    fun sourceRoundTripAndPendingSendInAnotherSourcePreserveTheHeldDraftReservation() = runComposeUiTest {
        seedConversation()
        packetRepository.seedDraft(CONTACT_KEY, OLD_DRAFT)
        val scripted = scriptedSend()
        val firstGate = CompletableDeferred<Unit>()
        val otherSourceGate = CompletableDeferred<Unit>()
        val newerEditGate = CompletableDeferred<Unit>()
        scripted.gates += firstGate
        scripted.gates += otherSourceGate
        scripted.gates += newerEditGate
        val viewModel = buildViewModel(scripted)
        show(viewModel)
        waitUntil { fieldText() == OLD_DRAFT }
        waitUntil { viewModel.draftMessage.value == OLD_DRAFT }
        val sourceA = assertNotNull(viewModel.currentDraftOwner()).source
        replaceComposerText("held in A")
        waitUntil { viewModel.draftMessage.value == "held in A" }
        waitForIdle()

        clickSendButton()
        waitUntil { scripted.sent.size == 1 }
        assertEquals(ScriptedSendMessageUseCase.Sent("held in A", CONTACT_KEY, null, sourceA), scripted.sent[0])

        val sourceB = DatabaseSource()
        packetRepository.seedDraft(CONTACT_KEY, REPLACEMENT_DRAFT, sourceB)
        packetRepository.publishMessageSource(sourceB)
        waitUntil {
            viewModel.messageSource.value == sourceB &&
                fieldText() == REPLACEMENT_DRAFT &&
                viewModel.draftMessage.value == REPLACEMENT_DRAFT
        }
        replaceComposerText("held in B")
        waitUntil { viewModel.draftMessage.value == "held in B" }
        waitForIdle()
        clickSendButton()
        waitUntil { scripted.sent.size == 2 }
        assertEquals(ScriptedSendMessageUseCase.Sent("held in B", CONTACT_KEY, null, sourceB), scripted.sent[1])

        packetRepository.publishMessageSource(sourceA)
        waitUntil {
            viewModel.messageSource.value == sourceA &&
                fieldText() == "held in A" &&
                viewModel.draftMessage.value == "held in A"
        }
        waitForIdle()
        clickSendButton()
        waitForIdle()
        pressEnterToSend()
        waitForIdle()
        assertEquals(2, scripted.sent.size, "a same-source round trip must keep the held draft reservation")

        replaceComposerText("newer in A")
        waitUntil { viewModel.draftMessage.value == "newer in A" }
        waitForIdle()
        clickSendButton()
        waitUntil { scripted.sent.size == 3 }
        assertEquals(ScriptedSendMessageUseCase.Sent("newer in A", CONTACT_KEY, null, sourceA), scripted.sent[2])

        firstGate.complete(Unit)
        waitUntil { scripted.finished.size == 1 }
        waitForIdle()
        assertEquals("newer in A", fieldText(), "the older acceptance must not clear a newer edit")
        assertEquals("newer in A", viewModel.draftMessage.value)

        newerEditGate.complete(Unit)
        waitUntil { scripted.finished.size == 2 }
        waitUntil { fieldText().isEmpty() }
        waitUntil { viewModel.draftMessage.value == "" }

        packetRepository.publishMessageSource(sourceB)
        waitUntil {
            viewModel.messageSource.value == sourceB &&
                fieldText() == "held in B" &&
                viewModel.draftMessage.value == "held in B"
        }
        waitForIdle()
        clickSendButton()
        waitForIdle()
        pressEnterToSend()
        waitForIdle()
        assertEquals(3, scripted.sent.size, "another draft's completion must not release B's held reservation")

        otherSourceGate.complete(Unit)
        waitUntil { scripted.finished.size == 3 }
        waitUntil { fieldText().isEmpty() }
        waitUntil { viewModel.draftMessage.value == "" }
    }

    @Test
    fun anUnsyncedEditBeforeTheSnapshotCollectorDrainsIsSentAndClearedOnce() = runComposeUiTest {
        seedConversation()
        val scripted = scriptedSend()
        val sendGate = CompletableDeferred<Unit>()
        scripted.gates += sendGate
        val viewModel = buildViewModel(scripted)
        show(viewModel)
        waitUntil { viewModel.draftRestore.value?.contactKey == CONTACT_KEY }
        replaceComposerText("first")
        waitUntil { viewModel.draftMessage.value == "first" }
        waitForIdle()

        val setFieldText =
            assertNotNull(
                onNode(hasSetTextAction()).fetchSemanticsNode().config[SemanticsActions.SetText].action,
            )
        val sendClick = assertNotNull(sendAction())
        runOnUiThread {
            setFieldText(AnnotatedString("unsynced edit"))
            sendClick()
        }
        waitUntil { scripted.sent.size == 1 }
        assertEquals("unsynced edit", scripted.sent[0].text)

        // The snapshot collector drains the edit while the send is held: it must match the same draft revision.
        waitForIdle()
        sendGate.complete(Unit)
        waitUntil { scripted.finished.size == 1 }
        waitUntil { fieldText().isEmpty() }
        waitUntil { viewModel.draftMessage.value == "" }
        assertEquals(1, scripted.sent.size)
    }

    @Test
    fun navigationPrefillSurvivesRecreationThatRacesTheStoredDraftLoad() = runComposeUiTest {
        seedConversation()
        packetRepository.seedDraft(CONTACT_KEY, OLD_DRAFT)
        val initialGate = CompletableDeferred<Unit>()
        packetRepository.holdDraftReads = initialGate
        val generation = mutableStateOf(0)
        val viewModel = buildViewModel()
        show(viewModel, initialText = PREFILL, generation = generation)
        waitUntil { fieldText() == PREFILL }
        waitUntil { packetRepository.startedDraftReads >= 1 }

        // The stored draft publishes and the screen is recreated in one UI task, before any composition applies
        // the load: the untouched navigation prefill is not superseded, so the late stored draft must not
        // replace it and the prefill becomes the model's draft instead.
        runOnUiThread {
            initialGate.complete(Unit)
            generation.value++
        }
        waitUntil { viewModel.draftRestore.value?.contactKey == CONTACT_KEY }
        waitForIdle()
        assertEquals(PREFILL, fieldText(), "the late stored draft must not replace an unconsumed prefill")
        assertEquals(PREFILL, viewModel.draftMessage.value)
        assertFalse(packetRepository.draftWrites.any { it.applied && it.draft == OLD_DRAFT })
    }

    @Test
    fun aClearedPrefillStaysClearedAcrossRecreation() = runComposeUiTest {
        seedConversation()
        packetRepository.seedDraft(CONTACT_KEY, OLD_DRAFT)
        val generation = mutableStateOf(0)
        val viewModel = buildViewModel()
        show(viewModel, initialText = PREFILL, generation = generation)
        waitUntil { fieldText() == PREFILL }
        waitUntil { viewModel.draftMessage.value == PREFILL }

        replaceComposerText("")
        waitUntil { viewModel.draftMessage.value == "" }
        waitForIdle()

        generation.value++
        waitUntil { fieldText().isEmpty() }
        waitForIdle()
        assertEquals("", fieldText(), "a cleared prefill must not come back on recreation")
        assertEquals("", viewModel.draftMessage.value)
        assertEquals("", viewModel.draftRestore.value?.text)
    }

    @Test
    fun typingUnderTheCurrentSourceDuringAHeldLoadNeverLeaksIntoTheReplacement() = runComposeUiTest {
        seedConversation()
        packetRepository.seedDraft(CONTACT_KEY, OLD_DRAFT)
        val viewModel = buildViewModel()
        show(viewModel)
        waitUntil { fieldText() == OLD_DRAFT }
        val sourceA = assertNotNull(viewModel.currentDraftOwner()).source

        // Typing lands under A and the replacement database then publishes while A's follow-up read is held:
        // A's typing is A's business — the replacement installs its own stored draft and nothing typed under A
        // is written into the replacement.
        replaceComposerText("typed in A")
        waitUntil { viewModel.draftMessage.value == "typed in A" }
        val gate = CompletableDeferred<Unit>()
        packetRepository.holdDraftReads = gate
        val sourceB = DatabaseSource()
        packetRepository.seedDraft(CONTACT_KEY, REPLACEMENT_DRAFT, sourceB)
        packetRepository.publishMessageSource(sourceB)
        waitUntil {
            fieldText().isEmpty() && viewModel.messageSource.value == sourceB && packetRepository.startedDraftReads >= 2
        }
        waitForIdle()

        gate.complete(Unit)
        waitUntil { packetRepository.completedDraftReads >= 2 }
        waitUntil { fieldText() == REPLACEMENT_DRAFT }
        assertEquals(REPLACEMENT_DRAFT, viewModel.draftMessage.value)
        assertTrue(
            packetRepository.draftWrites.none { it.source == sourceB },
            "no text typed under the superseded source may be written into the replacement",
        )
    }

    @Test
    fun sameStorageReopenBeforeTheNewGenerationAppliesKeepsAnUndrainedEdit() = runComposeUiTest {
        seedConversation()
        packetRepository.seedDraft(CONTACT_KEY, OLD_DRAFT)
        val viewModel = buildViewModel()
        show(viewModel)
        waitUntil { fieldText() == OLD_DRAFT && viewModel.draftMessage.value == OLD_DRAFT }
        waitForIdle()
        val sourceA = assertNotNull(viewModel.currentDraftOwner()).source
        val setFieldText =
            assertNotNull(
                onNode(hasSetTextAction()).fetchSemanticsNode().config[SemanticsActions.SetText].action,
            )
        var reopened: DatabaseSource? = null

        // The same-storage reopen publication and the field edit land in one UI task, before the collector drains the
        // edit or the composition applies the new generation. The pending edit belongs to that same storage.
        runOnUiThread {
            setFieldText(AnnotatedString("edited before reopen applied"))
            reopened = packetRepository.publishReopenedMessageSource()
        }
        val reopenedSource = assertNotNull(reopened)
        waitUntil {
            fieldText() == "edited before reopen applied" &&
                viewModel.draftMessage.value == "edited before reopen applied" &&
                viewModel.draftRestore.value?.source == reopenedSource
        }
        waitForIdle()
        assertEquals(
            "edited before reopen applied",
            fieldText(),
            "the reopened same-storage generation must not replace an undrained user edit",
        )
        assertEquals("edited before reopen applied", viewModel.draftMessage.value)
        assertEquals("edited before reopen applied", viewModel.draftRestore.value?.text)
        assertTrue(
            packetRepository.draftWrites.none { it.draft == OLD_DRAFT && it.applied },
            "the stale stored draft must not be restored or written over the pending edit",
        )
    }

    @Test
    fun sameStorageReopenAfterTheNewGenerationAppliesKeepsTypingWhileItsLoadIsHeld() = runComposeUiTest {
        seedConversation()
        packetRepository.seedDraft(CONTACT_KEY, OLD_DRAFT)
        val viewModel = buildViewModel()
        show(viewModel)
        waitUntil { fieldText() == OLD_DRAFT && viewModel.draftMessage.value == OLD_DRAFT }
        waitForIdle()
        val sourceA = assertNotNull(viewModel.currentDraftOwner()).source
        val gate = CompletableDeferred<Unit>()
        packetRepository.holdDraftReads = gate

        val reopened = packetRepository.publishReopenedMessageSource()
        waitUntil {
            viewModel.messageSource.value == reopened &&
                viewModel.draftRestore.value?.source == reopened &&
                viewModel.draftRestore.value?.reset == true &&
                fieldText().isEmpty()
        }
        waitForIdle()
        replaceComposerText("typed after reopen reset")
        waitUntil { viewModel.draftMessage.value == "typed after reopen reset" }
        assertFalse(viewModel.draftRestore.value?.reset ?: true)

        gate.complete(Unit)
        waitUntil { packetRepository.completedDraftReads >= 2 }
        waitForIdle()
        assertEquals("typed after reopen reset", fieldText())
        assertEquals("typed after reopen reset", viewModel.draftMessage.value)
        assertEquals("typed after reopen reset", viewModel.draftRestore.value?.text)
        assertTrue(
            packetRepository.draftWrites.none { it.source == reopened && it.draft == OLD_DRAFT && it.applied },
            "a delayed same-storage load must not overwrite typing owned by the reopened generation",
        )
        assertEquals(sourceA.sameStorageKey, reopened.sameStorageKey)
    }

    private fun scriptedSend() = ScriptedSendMessageUseCase(packetRepository)

    private fun ComposeUiTest.fieldText(): String =
        onNode(hasSetTextAction()).fetchSemanticsNode().config[SemanticsProperties.EditableText].text

    private fun ComposeUiTest.replaceComposerText(text: String) {
        onNode(hasSetTextAction()).requestFocus()
        waitForIdle()
        onNode(hasSetTextAction()).performTextReplacement(text)
        waitForIdle()
    }

    private fun ComposeUiTest.sendAction(): (() -> Boolean)? = onNode(
        hasClickAction() and
            !hasSetTextAction() and
            hasAnyDescendant(hasContentDescription(SEND_LABEL)) and
            !hasAnyDescendant(hasClickAction()),
        useUnmergedTree = true,
    )
        .assertIsEnabled()
        .fetchSemanticsNode()
        .config[SemanticsActions.OnClick]
        .action

    private fun ComposeUiTest.clickSendButton() {
        onNode(hasSetTextAction()).requestFocus()
        waitForIdle()
        // The field merges descendant semantics, so address the field's clickable trailing button in the unmerged
        // tree: the innermost clickable node that owns the Send icon and is not the field itself.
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

    private fun ComposeUiTest.clickSend() {
        clickSendButton()
        assertEquals("", fieldText())
    }

    private fun ComposeUiTest.pressEnterToSend() {
        val field = onNode(hasSetTextAction())
        field.requestFocus()
        waitForIdle()
        field.performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
    }

    private fun ComposeUiTest.show(
        viewModel: MessageViewModel,
        initialText: String = "",
        generation: MutableState<Int> = mutableStateOf(0),
    ) = setContent {
        CompositionLocalProvider(LocalLifecycleOwner provides ResumedLifecycleOwner()) {
            MaterialTheme {
                key(generation.value) {
                    MessageScreen(
                        contactKey = CONTACT_KEY,
                        message = initialText,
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

    private fun buildViewModel(sendUseCase: SendMessageUseCase = sendMessageUseCase): MessageViewModel {
        connectionStateProvider.setConnectionState(ConnectionState.Connected)
        return MessageViewModel(
            savedStateHandle = SavedStateHandle(mapOf("contactKey" to CONTACT_KEY)),
            nodeRepository = nodeRepository,
            radioConfigRepository = FakeRadioConfigRepository(),
            quickChatActionRepository = FakeQuickChatActionRepository(),
            connectionStateProvider = connectionStateProvider,
            messagingController = FakeMessagingController(),
            packetRepository = packetRepository,
            uiPrefs = FakeUiPrefs().apply { showQuickChat.value = false },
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
            .also { viewModelStore.put("MessageDraftHandoffUiTest", it) }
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
            DataPacket(to = CONTACT_KEY, channel = 0, text = ROW_TEXT).apply {
                id = PACKET_ID
                from = REMOTE_USER_ID
            },
            receivedTime = 1_000L,
        )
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
        var outcome: SendMessageOutcome = SendMessageOutcome.Queued(1)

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
                if (
                    outcome is SendMessageOutcome.Queued &&
                    expectedSource != null &&
                    clearDraftMatching != null &&
                    packetRepository != null
                ) {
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
                        outcome
                    }
                } else {
                    outcome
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
        const val PACKET_ID = 123
        const val ROW_TEXT = "message one"
        const val OLD_DRAFT = "draft in A"
        const val REPLACEMENT_DRAFT = "stored in B"
        const val PREFILL = "prefill A"
        const val SEND_LABEL = "Send"
    }
}
