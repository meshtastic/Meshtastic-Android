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

import androidx.compose.material3.SnackbarDuration
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import app.cash.turbine.test
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.meshtastic.core.model.DatabaseSource
import org.meshtastic.core.model.Message
import org.meshtastic.core.model.MessageStatus
import org.meshtastic.core.repository.ActiveConversationTracker
import org.meshtastic.core.repository.PacketRepository
import org.meshtastic.core.repository.TransparentModeController
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.UiText
import org.meshtastic.core.resources.translation_failed
import org.meshtastic.core.resources.translation_model_download_failed
import org.meshtastic.core.resources.translation_not_required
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
import org.meshtastic.feature.messaging.translation.TranslationResult
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

private const val SNACKBAR_NOT_REQUIRED = "already-in-your-language"
private const val SNACKBAR_FAILED = "translation-failed"
private const val SNACKBAR_DOWNLOAD_FAILED = "model-download-failed"

/** One [PacketRepository.setMessageTranslation] attempt as forwarded by the view model, and whether it was admitted. */
private data class TranslationAttempt(
    val uuid: Long,
    val translatedText: String,
    val source: DatabaseSource?,
    val applied: Boolean,
)

/** One [PacketRepository.setShowTranslated] attempt as forwarded by the view model, and whether it was admitted. */
private data class ShowTranslatedAttempt(
    val uuid: Long,
    val showTranslated: Boolean,
    val source: DatabaseSource?,
    val applied: Boolean,
)

/**
 * Recording front for the shared fake: the fake itself records only admitted writes, so assertions against it alone
 * would pass even if the view model forwarded nothing at all. This delegates every call to the real fake gate and logs
 * each attempt with the exact source token the view model forwarded and whether that gate applied it, so the tests pin
 * the view model's forwarding instead of the fake's admission alone.
 */
private class RecordingTranslationRepository(private val delegate: FakePacketRepository) :
    PacketRepository by delegate {
    val translationAttempts = mutableListOf<TranslationAttempt>()
    val showTranslatedAttempts = mutableListOf<ShowTranslatedAttempt>()

    override suspend fun setMessageTranslation(uuid: Long, translatedText: String, source: DatabaseSource?) {
        val admittedBefore = delegate.translationWrites.size
        delegate.setMessageTranslation(uuid, translatedText, source)
        translationAttempts +=
            TranslationAttempt(uuid, translatedText, source, delegate.translationWrites.size > admittedBefore)
    }

    override suspend fun setShowTranslated(uuid: Long, showTranslated: Boolean, source: DatabaseSource?) {
        val admittedBefore = delegate.showTranslatedWrites.size
        delegate.setShowTranslated(uuid, showTranslated, source)
        showTranslatedAttempts +=
            ShowTranslatedAttempt(uuid, showTranslated, source, delegate.showTranslatedWrites.size > admittedBefore)
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class MessageViewModelTranslationTest {

    private class RecordingSnackbarManager : SnackbarManager() {
        val messages = mutableListOf<String>()

        override fun showSnackbar(
            message: String,
            actionLabel: String?,
            withDismissAction: Boolean,
            duration: SnackbarDuration,
            onAction: (() -> Unit)?,
        ) {
            messages += message
        }
    }

    private lateinit var viewModel: MessageViewModel
    private val translationService = FakeMessageTranslationService()
    private val snackbarManager = RecordingSnackbarManager()

    private val radioConfigRepository = FakeRadioConfigRepository()
    private val quickChatActionRepository = FakeQuickChatActionRepository()
    private val packetRepository = FakePacketRepository()
    private val recordingRepository = RecordingTranslationRepository(packetRepository)
    private val connectionStateProvider = FakeServiceRepository()
    private val messagingController = FakeMessagingController()
    private val sendMessageUseCase = FakeSendMessageUseCase()
    private val customEmojiPrefs = FakeCustomEmojiPrefs()
    private val homoglyphPrefs = FakeHomoglyphPrefs()
    private val uiPrefs = FakeUiPrefs()
    private val meshNotificationManager = FakeMeshNotificationManager()

    private val testDispatcher = StandardTestDispatcher()

    /** The test row, stamped with the token the fake repository currently admits. */
    private suspend fun admittedMessage(): Message =
        message.copy(source = packetRepository.currentMessageSource.first())

    private val message =
        Message(
            uuid = 7L,
            receivedTime = 1000L,
            node = TestDataFactory.createTestNodes(1).first(),
            text = "Hola, ¿cómo estás?",
            fromLocal = false,
            time = "10:00",
            read = true,
            status = MessageStatus.RECEIVED,
            routingError = 0,
            packetId = 123,
            emojis = emptyList(),
            snr = 2.5f,
            rssi = 90,
            hopsAway = 0,
            replyId = null,
        )

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        MessagingUiTextResolver.resolve = { text ->
            when (text) {
                is UiText.DynamicString -> text.value

                is UiText.Resource ->
                    when (text.res) {
                        Res.string.translation_not_required -> SNACKBAR_NOT_REQUIRED
                        Res.string.translation_failed -> SNACKBAR_FAILED
                        Res.string.translation_model_download_failed -> SNACKBAR_DOWNLOAD_FAILED
                        else -> error("Unexpected UiText resource in test: ${text.res}")
                    }
            }
        }

        uiPrefs.showQuickChat.value = false

        viewModel = buildViewModel()
    }

    /** The language tags of the prompt currently on screen, once one is. */
    private fun promptLanguageTags(): List<String> =
        (viewModel.translationDialogState.value as TranslationDialogState.DownloadPrompt).languageTags

    private fun buildViewModel(): MessageViewModel = MessageViewModel(
        savedStateHandle = SavedStateHandle(mapOf("contactKey" to "0!12345678")),
        nodeRepository = FakeNodeRepository(),
        radioConfigRepository = radioConfigRepository,
        quickChatActionRepository = quickChatActionRepository,
        connectionStateProvider = connectionStateProvider,
        messagingController = messagingController,
        packetRepository = recordingRepository,
        sendMessageUseCase = sendMessageUseCase,
        customEmojiPrefs = customEmojiPrefs,
        homoglyphEncodingPrefs = homoglyphPrefs,
        filterPrefs = FakeFilterPrefs(),
        uiPrefs = uiPrefs,
        meshNotificationManager = meshNotificationManager,
        activeConversationTracker = ActiveConversationTracker(),
        messageTranslationService = translationService,
        snackbarManager = snackbarManager,
        transparentModeController =
        TransparentModeController(
            FakeRadioConfigRepository(),
            FakeServiceRepository(),
            FakeRadioController(),
            FakeNodeManager(),
            TestScope(),
        ),
    )

    @AfterTest
    fun tearDown() {
        MessagingUiTextResolver.resolve = { it.resolve() }
        // Queued view-model work still references the Main test dispatcher: cancel the scope it owns before the
        // dispatcher is reset, so no leftover coroutine resumes against stale fixtures.
        viewModel.viewModelScope.cancel()
        Dispatchers.resetMain()
    }

    @Test
    fun translationAvailableIsFalseWhenServiceUnavailable() = runTest {
        translationService.languageAvailable = false
        viewModel.translationAvailable.test {
            assertEquals(false, awaitItem())
            // Drain the upstream availability check so this asserts the queried result, not just the initial value.
            advanceUntilIdle()
            expectNoEvents()
            cancelAndIgnoreRemainingEvents()
        }
        assertTrue(translationService.availabilityChecks >= 1)
    }

    @Test
    fun translationAvailableIsTrueWhenServiceSupportsLocale() = runTest {
        translationService.languageAvailable = true
        viewModel.translationAvailable.test {
            assertEquals(false, awaitItem())
            assertEquals(true, awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun translateSuccessPersistsTranslation() = runTest {
        translationService.translateResult = TranslationResult.Success("Hello, how are you?")
        val admittedSource = packetRepository.currentMessageSource.first()

        viewModel.translateMessage(admittedMessage())
        advanceUntilIdle()

        assertEquals(1, translationService.translateCalls)
        // The write must carry the row's own token and the exact translated text, and be admitted.
        assertEquals(
            listOf(TranslationAttempt(7L, "Hello, how are you?", admittedSource, applied = true)),
            recordingRepository.translationAttempts,
        )
        assertTrue(recordingRepository.showTranslatedAttempts.isEmpty())
        assertTrue(snackbarManager.messages.isEmpty())
    }

    @Test
    fun translateWithASupersededRowTokenWritesNothing() = runTest {
        translationService.translateResult = TranslationResult.Success("Hello, how are you?")
        // The row was captured under a database that has since been replaced; the write must be refused.
        val staleToken = packetRepository.currentMessageSource.first()
        packetRepository.publishMessageSource(DatabaseSource())

        viewModel.translateMessage(message.copy(source = staleToken))
        advanceUntilIdle()

        assertEquals(1, translationService.translateCalls)
        // The view model must still forward the write with the row's own stale token; the repository refuses it.
        assertEquals(
            listOf(TranslationAttempt(7L, "Hello, how are you?", staleToken, applied = false)),
            recordingRepository.translationAttempts,
        )
        assertTrue(recordingRepository.showTranslatedAttempts.isEmpty())
        assertTrue(packetRepository.translationWrites.isEmpty())
        assertTrue(packetRepository.showTranslatedWrites.isEmpty())
    }

    @Test
    fun translateWithoutATokenWritesNothing() = runTest {
        translationService.translateResult = TranslationResult.Success("Hello, how are you?")

        viewModel.translateMessage(message.copy(source = null))
        advanceUntilIdle()

        // The null token must be forwarded unchanged, not silently substituted or dropped by the view model.
        assertEquals(
            listOf(TranslationAttempt(7L, "Hello, how are you?", null, applied = false)),
            recordingRepository.translationAttempts,
        )
        assertTrue(recordingRepository.showTranslatedAttempts.isEmpty())
        assertTrue(packetRepository.translationWrites.isEmpty())
        assertTrue(packetRepository.showTranslatedWrites.isEmpty())
    }

    @Test
    fun translateWithCachedTranslationOnlyTogglesDisplay() = runTest {
        val admittedSource = packetRepository.currentMessageSource.first()
        viewModel.translateMessage(admittedMessage().copy(translatedText = "Hello", showTranslated = false))
        advanceUntilIdle()

        assertEquals(0, translationService.translateCalls)
        // The pretranslated path only re-shows the persisted text: one admitted setShowTranslated(true) with the
        // row's own token, and no translation write at all.
        assertEquals(
            listOf(ShowTranslatedAttempt(7L, true, admittedSource, applied = true)),
            recordingRepository.showTranslatedAttempts,
        )
        assertTrue(recordingRepository.translationAttempts.isEmpty())
    }

    @Test
    fun translateNotRequiredShowsSnackbarAndPersistsNothing() = runTest {
        translationService.translateResult = TranslationResult.NotRequired

        viewModel.translateMessage(message)
        advanceUntilIdle()

        assertEquals(listOf(SNACKBAR_NOT_REQUIRED), snackbarManager.messages)
        assertTrue(packetRepository.translationWrites.isEmpty())
    }

    @Test
    fun translateUnavailableShowsSnackbar() = runTest {
        translationService.translateResult = TranslationResult.Unavailable

        viewModel.translateMessage(message)
        advanceUntilIdle()

        assertEquals(listOf(SNACKBAR_FAILED), snackbarManager.messages)
    }

    @Test
    fun modelDownloadRequiredShowsPrompt() = runTest {
        translationService.translateResult =
            TranslationResult.ModelDownloadRequired(languageTags = listOf("es", "en"), estimatedSizeMb = 60)

        viewModel.translateMessage(admittedMessage())
        advanceUntilIdle()

        val state = assertIs<TranslationDialogState.DownloadPrompt>(viewModel.translationDialogState.value)
        assertEquals(listOf("es", "en"), state.languageTags)
        assertEquals(60, state.estimatedSizeMb)
        assertEquals(message.uuid, state.message.uuid)
    }

    @Test
    fun confirmDownloadSuccessAutoContinuesToTranslation() = runTest {
        translationService.translateResult =
            TranslationResult.ModelDownloadRequired(languageTags = listOf("es"), estimatedSizeMb = 30)
        val admittedSource = packetRepository.currentMessageSource.first()
        viewModel.translateMessage(admittedMessage())
        advanceUntilIdle()

        translationService.translateResult = TranslationResult.Success("Hello, how are you?")
        viewModel.confirmTranslationModelDownload()
        advanceUntilIdle()

        assertEquals(listOf(listOf("es")), translationService.downloadedTags)
        assertEquals(TranslationDialogState.Hidden, viewModel.translationDialogState.value)
        // The auto-continue writes the downloaded translation with the original prompt row's own token, admitted.
        assertEquals(
            listOf(TranslationAttempt(7L, "Hello, how are you?", admittedSource, applied = true)),
            recordingRepository.translationAttempts,
        )
    }

    @Test
    fun confirmDownloadFailureShowsSnackbarAndHidesDialog() = runTest {
        translationService.translateResult =
            TranslationResult.ModelDownloadRequired(languageTags = listOf("es"), estimatedSizeMb = 30)
        viewModel.translateMessage(admittedMessage())
        advanceUntilIdle()

        translationService.downloadResult = DownloadResult.Failed("no network")
        viewModel.confirmTranslationModelDownload()
        advanceUntilIdle()

        assertEquals(TranslationDialogState.Hidden, viewModel.translationDialogState.value)
        assertEquals(listOf(SNACKBAR_DOWNLOAD_FAILED), snackbarManager.messages)
        assertEquals(1, translationService.translateCalls)
    }

    @Test
    fun dismissTranslationDialogHidesPrompt() = runTest {
        translationService.translateResult =
            TranslationResult.ModelDownloadRequired(languageTags = listOf("es"), estimatedSizeMb = 30)
        viewModel.translateMessage(admittedMessage())
        advanceUntilIdle()

        viewModel.dismissTranslationDialog()

        assertEquals(TranslationDialogState.Hidden, viewModel.translationDialogState.value)
    }

    @Test
    fun translationPromptClearedWhenADifferentSourcePublishes() = runTest {
        translationService.translateResult =
            TranslationResult.ModelDownloadRequired(languageTags = listOf("es"), estimatedSizeMb = 30)
        viewModel.translateMessage(admittedMessage())
        advanceUntilIdle()
        assertIs<TranslationDialogState.DownloadPrompt>(viewModel.translationDialogState.value)

        // A different database publishing supersedes the prompt's captured row: the download it offers would
        // write its translation onto a replacement row that reused the uuid, so it must not survive.
        packetRepository.publishMessageSource(DatabaseSource())
        advanceUntilIdle()

        assertEquals(TranslationDialogState.Hidden, viewModel.translationDialogState.value)
    }

    @Test
    fun translationPromptKeptWhileNoDifferentSourcePublishes() = runTest {
        translationService.translateResult =
            TranslationResult.ModelDownloadRequired(languageTags = listOf("es"), estimatedSizeMb = 30)
        viewModel.translateMessage(admittedMessage())
        advanceUntilIdle()
        assertIs<TranslationDialogState.DownloadPrompt>(viewModel.translationDialogState.value)

        // Paired control for translationPromptClearedWhenADifferentSourcePublishes: with no new source published the
        // prompt survives — only a real publication supersedes it.
        assertTrue(viewModel.translationDialogState.value is TranslationDialogState.DownloadPrompt)
    }

    @Test
    fun toggleShowTranslatedFlipsPersistedFlag() = runTest {
        val admittedSource = packetRepository.currentMessageSource.first()
        viewModel.toggleShowTranslated(admittedMessage().copy(translatedText = "Hello", showTranslated = true))
        advanceUntilIdle()

        viewModel.toggleShowTranslated(admittedMessage().copy(translatedText = "Hello", showTranslated = false))
        advanceUntilIdle()

        // Each toggle forwards the flipped value of the row it was given, under that row's own token, admitted.
        assertEquals(
            listOf(
                ShowTranslatedAttempt(7L, false, admittedSource, applied = true),
                ShowTranslatedAttempt(7L, true, admittedSource, applied = true),
            ),
            recordingRepository.showTranslatedAttempts,
        )
    }

    @Test
    fun toggleShowTranslatedWithASupersededRowTokenWritesNothing() = runTest {
        val staleToken = packetRepository.currentMessageSource.first()
        packetRepository.publishMessageSource(DatabaseSource())

        viewModel.toggleShowTranslated(
            message.copy(translatedText = "Hello", showTranslated = true, source = staleToken),
        )
        advanceUntilIdle()

        // The toggle must still be attempted with the row's own stale token (flipped to false); the repository
        // refuses it.
        assertEquals(
            listOf(ShowTranslatedAttempt(7L, false, staleToken, applied = false)),
            recordingRepository.showTranslatedAttempts,
        )
        assertTrue(packetRepository.showTranslatedWrites.isEmpty())
    }

    @Test
    fun downloadCompletionAfterASourceSwitchCannotHideANewerPromptOrContinueStaleWork() = runTest {
        translationService.translateResult =
            TranslationResult.ModelDownloadRequired(languageTags = listOf("es"), estimatedSizeMb = 30)
        viewModel.translateMessage(admittedMessage())
        advanceUntilIdle()

        val gate = CompletableDeferred<DownloadResult>()
        translationService.forcedDownloadResult = gate
        translationService.downloadResult = DownloadResult.Success
        viewModel.confirmTranslationModelDownload()
        advanceUntilIdle()
        assertIs<TranslationDialogState.Downloading>(viewModel.translationDialogState.value)

        // B publishes and the user opens B's own prompt while A's download is still in flight.
        packetRepository.publishMessageSource(DatabaseSource())
        advanceUntilIdle()
        assertEquals(TranslationDialogState.Hidden, viewModel.translationDialogState.value)
        translationService.translateResult =
            TranslationResult.ModelDownloadRequired(languageTags = listOf("fr"), estimatedSizeMb = 10)
        viewModel.translateMessage(admittedMessage())
        advanceUntilIdle()
        assertEquals(listOf("fr"), promptLanguageTags())

        // A's download completes anyway — delayed and non-cooperative — and must act on nothing: it can neither
        // dismiss B's prompt nor auto-continue A's translation against the replacement database.
        gate.complete(DownloadResult.Success)
        advanceUntilIdle()

        assertEquals(listOf("fr"), promptLanguageTags())
        assertEquals(2, translationService.translateCalls)
        assertEquals(listOf(listOf("es")), translationService.downloadedTags)
        assertTrue(packetRepository.translationWrites.isEmpty())
    }

    @Test
    fun delayedTranslationCompletionAfterASourceSwitchCannotRecreateItsPrompt() = runTest {
        translationService.translateResult =
            TranslationResult.ModelDownloadRequired(languageTags = listOf("es"), estimatedSizeMb = 30)
        val gate = CompletableDeferred<TranslationResult>()
        translationService.forcedTranslationResult = gate
        viewModel.translateMessage(admittedMessage())
        advanceUntilIdle()
        assertEquals(TranslationDialogState.Hidden, viewModel.translationDialogState.value)

        packetRepository.publishMessageSource(DatabaseSource())
        advanceUntilIdle()

        // The stale translation completes anyway and still asks for a model download: its prompt must not be
        // recreated against the replacement database.
        gate.complete(TranslationResult.ModelDownloadRequired(languageTags = listOf("es"), estimatedSizeMb = 30))
        advanceUntilIdle()

        assertEquals(TranslationDialogState.Hidden, viewModel.translationDialogState.value)
        assertTrue(packetRepository.translationWrites.isEmpty())
    }

    @Test
    fun delayedFailedDownloadAfterASourceSwitchShowsNoStaleError() = runTest {
        translationService.translateResult =
            TranslationResult.ModelDownloadRequired(languageTags = listOf("es"), estimatedSizeMb = 30)
        viewModel.translateMessage(admittedMessage())
        advanceUntilIdle()

        val gate = CompletableDeferred<DownloadResult>()
        translationService.forcedDownloadResult = gate
        viewModel.confirmTranslationModelDownload()
        advanceUntilIdle()
        assertIs<TranslationDialogState.Downloading>(viewModel.translationDialogState.value)

        packetRepository.publishMessageSource(DatabaseSource())
        advanceUntilIdle()
        assertEquals(TranslationDialogState.Hidden, viewModel.translationDialogState.value)

        gate.complete(DownloadResult.Failed("offline"))
        advanceUntilIdle()

        assertTrue(snackbarManager.messages.isEmpty())
        assertEquals(TranslationDialogState.Hidden, viewModel.translationDialogState.value)
        // The initial prompt request runs the model download and one translate call; the delayed failure adds none.
        assertEquals(1, translationService.translateCalls)
    }

    @Test
    fun dismissalInvalidatesThePendingDownloadAndItsCompletionActsOnNothing() = runTest {
        translationService.translateResult =
            TranslationResult.ModelDownloadRequired(languageTags = listOf("es"), estimatedSizeMb = 30)
        viewModel.translateMessage(admittedMessage())
        advanceUntilIdle()

        val gate = CompletableDeferred<DownloadResult>()
        translationService.forcedDownloadResult = gate
        viewModel.confirmTranslationModelDownload()
        advanceUntilIdle()
        assertIs<TranslationDialogState.Downloading>(viewModel.translationDialogState.value)

        viewModel.dismissTranslationDialog()
        assertEquals(TranslationDialogState.Hidden, viewModel.translationDialogState.value)

        gate.complete(DownloadResult.Success)
        advanceUntilIdle()

        assertEquals(TranslationDialogState.Hidden, viewModel.translationDialogState.value)
        // The initial prompt request runs the model download and one translate call; the dismissed completion adds
        // none.
        assertEquals(1, translationService.translateCalls)
        assertTrue(packetRepository.translationWrites.isEmpty())
    }

    @Test
    fun aSuccessfulTranslationSupersedingAPendingDownloadRetiresItsDialog() = runTest {
        translationService.translateResult =
            TranslationResult.ModelDownloadRequired(languageTags = listOf("es"), estimatedSizeMb = 30)
        viewModel.translateMessage(admittedMessage())
        advanceUntilIdle()

        val gate = CompletableDeferred<DownloadResult>()
        translationService.forcedDownloadResult = gate
        viewModel.confirmTranslationModelDownload()
        advanceUntilIdle()
        assertIs<TranslationDialogState.Downloading>(viewModel.translationDialogState.value)

        // A newer translation on the same database needs no download: the Downloading state described the work the
        // replacement just cancelled, so it retires when the replacement begins.
        translationService.translateResult = TranslationResult.Success("Hello, how are you?")
        viewModel.translateMessage(admittedMessage())
        advanceUntilIdle()

        assertEquals(TranslationDialogState.Hidden, viewModel.translationDialogState.value)
        assertTrue((7L to "Hello, how are you?") in packetRepository.translationWrites)

        // The superseded download cannot recreate the retired dialog when it completes.
        gate.complete(DownloadResult.Success)
        advanceUntilIdle()
        assertEquals(TranslationDialogState.Hidden, viewModel.translationDialogState.value)
    }

    @Test
    fun aCachedTranslationSupersedingAPendingDownloadRetiresItsDialog() = runTest {
        translationService.translateResult =
            TranslationResult.ModelDownloadRequired(languageTags = listOf("es"), estimatedSizeMb = 30)
        viewModel.translateMessage(admittedMessage())
        advanceUntilIdle()

        val gate = CompletableDeferred<DownloadResult>()
        translationService.forcedDownloadResult = gate
        viewModel.confirmTranslationModelDownload()
        advanceUntilIdle()
        assertIs<TranslationDialogState.Downloading>(viewModel.translationDialogState.value)

        // A replacement that only re-shows a persisted translation never touches the dialog on its own paths, so the
        // retirement happens when the replacement work begins.
        viewModel.translateMessage(admittedMessage().copy(translatedText = "Hello", showTranslated = false))
        advanceUntilIdle()

        assertEquals(TranslationDialogState.Hidden, viewModel.translationDialogState.value)
        assertTrue(packetRepository.translationWrites.isEmpty())

        gate.complete(DownloadResult.Failed("offline"))
        advanceUntilIdle()
        assertEquals(TranslationDialogState.Hidden, viewModel.translationDialogState.value)
        assertTrue(snackbarManager.messages.isEmpty())
    }

    @Test
    fun aNewerTranslationSupersedesThePendingDownload() = runTest {
        translationService.translateResult =
            TranslationResult.ModelDownloadRequired(languageTags = listOf("es"), estimatedSizeMb = 30)
        viewModel.translateMessage(admittedMessage())
        advanceUntilIdle()

        val gate = CompletableDeferred<DownloadResult>()
        translationService.forcedDownloadResult = gate
        viewModel.confirmTranslationModelDownload()
        advanceUntilIdle()
        assertIs<TranslationDialogState.Downloading>(viewModel.translationDialogState.value)

        // The user starts a newer translation on the same database: the older download's completion must not
        // dismiss the newer prompt or continue into a second translation of its own row.
        translationService.translateResult =
            TranslationResult.ModelDownloadRequired(languageTags = listOf("fr"), estimatedSizeMb = 10)
        viewModel.translateMessage(admittedMessage())
        advanceUntilIdle()
        assertEquals(listOf("fr"), promptLanguageTags())

        gate.complete(DownloadResult.Success)
        advanceUntilIdle()

        assertEquals(listOf("fr"), promptLanguageTags())
        // The initial prompt request translated once and the superseding operation translated again; the cancelled
        // download adds none.
        assertEquals(2, translationService.translateCalls)
        assertEquals(listOf(listOf("es")), translationService.downloadedTags)
        assertTrue(packetRepository.translationWrites.isEmpty())
    }

    @Test
    fun delayedNotRequiredCompletionAfterASourceSwitchShowsNoStaleSnackbar() = runTest {
        val gate = CompletableDeferred<TranslationResult>()
        translationService.forcedTranslationResult = gate
        viewModel.translateMessage(admittedMessage())
        advanceUntilIdle()

        packetRepository.publishMessageSource(DatabaseSource())
        advanceUntilIdle()

        gate.complete(TranslationResult.NotRequired)
        advanceUntilIdle()

        assertTrue(snackbarManager.messages.isEmpty())
        assertEquals(TranslationDialogState.Hidden, viewModel.translationDialogState.value)
    }

    @Test
    fun delayedUnavailableCompletionAfterASourceSwitchShowsNoStaleSnackbar() = runTest {
        val gate = CompletableDeferred<TranslationResult>()
        translationService.forcedTranslationResult = gate
        viewModel.translateMessage(admittedMessage())
        advanceUntilIdle()

        packetRepository.publishMessageSource(DatabaseSource())
        advanceUntilIdle()

        gate.complete(TranslationResult.Unavailable)
        advanceUntilIdle()

        assertTrue(snackbarManager.messages.isEmpty())
        assertEquals(TranslationDialogState.Hidden, viewModel.translationDialogState.value)
    }

    @Test
    fun translationDialogStateInitializesBeforeTheCollectorAndKeepsObservingPublications() = runTest {
        // The publication collector's first emission runs during construction under an eager main: the dialog state
        // must already be initialized, and the collector must still observe a real later source switch.
        Dispatchers.setMain(UnconfinedTestDispatcher(testScheduler))
        val eagerViewModel = buildViewModel()
        try {
            assertEquals(TranslationDialogState.Hidden, eagerViewModel.translationDialogState.value)

            translationService.translateResult =
                TranslationResult.ModelDownloadRequired(languageTags = listOf("es"), estimatedSizeMb = 30)
            eagerViewModel.translateMessage(admittedMessage())
            advanceUntilIdle()
            assertIs<TranslationDialogState.DownloadPrompt>(eagerViewModel.translationDialogState.value)

            packetRepository.publishMessageSource(DatabaseSource())
            advanceUntilIdle()
            assertEquals(TranslationDialogState.Hidden, eagerViewModel.translationDialogState.value)
        } finally {
            Dispatchers.setMain(testDispatcher)
            eagerViewModel.viewModelScope.cancel()
        }
    }
}
