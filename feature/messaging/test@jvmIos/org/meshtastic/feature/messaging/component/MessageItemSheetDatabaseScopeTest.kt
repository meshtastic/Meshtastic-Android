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
package org.meshtastic.feature.messaging.component

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import dev.zacsweers.metrox.viewmodel.LocalMetroViewModelFactory
import dev.zacsweers.metrox.viewmodel.ManualViewModelAssistedFactory
import dev.zacsweers.metrox.viewmodel.MetroViewModelFactory
import dev.zacsweers.metrox.viewmodel.ViewModelAssistedFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.meshtastic.core.model.DatabaseSource
import org.meshtastic.core.model.Message
import org.meshtastic.core.model.MessageStatus
import org.meshtastic.core.model.Reaction
import org.meshtastic.core.testing.prefs.FakeCustomEmojiPrefs
import org.meshtastic.core.ui.component.preview.NodePreviewParameterProvider
import org.meshtastic.core.ui.emoji.EmojiPickerViewModel
import org.meshtastic.core.ui.emoji.EmojiRepository
import kotlin.reflect.KClass
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test

/**
 * The sheet a message opens is keyed to the row's own database token: a same-uuid row from another database is a
 * different row and cannot inherit the open sheet, while a same-database reload re-carries the token and keeps it.
 */
@OptIn(ExperimentalTestApi::class, ExperimentalCoroutinesApi::class)
class MessageItemSheetDatabaseScopeTest {

    private val node = NodePreviewParameterProvider().minnieMouse

    private val shown = mutableStateOf<Message?>(null)
    private val quickReactionsOpen = mutableStateOf(false)

    // The picker dialog's view model owner is test-owned: the test clears it, production never does.
    private val viewModelStoreOwner = TestViewModelStoreOwner()

    // The picker dialog resolves its view model on the main dispatcher; the test main runs it eagerly. The store
    // clears first, on success and failure alike, so the picker view model's scope is cancelled while its main
    // dispatcher still exists.
    @BeforeTest fun setMain() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @AfterTest
    fun resetMain() {
        viewModelStoreOwner.viewModelStore.clear()
        Dispatchers.resetMain()
    }

    @Test
    fun sheetDoesNotCarryToASameUuidRowFromAnotherSource() = runComposeUiTest {
        showRow()
        shown.value = message(1, DatabaseSource())
        openSheet("message 1")

        // The switch republishes the same uuid under a fresh token: the slot must not hand the sheet over.
        shown.value = message(1, DatabaseSource())
        waitForIdle()

        waitUntil { onAllNodesWithText("Copy").fetchSemanticsNodes().isEmpty() }
    }

    @Test
    fun sheetSurvivesASameDatabaseReloadOfTheSameUuidRow() = runComposeUiTest {
        val source = DatabaseSource()
        showRow()
        shown.value = message(1, source)
        openSheet("message 1")

        // A same-database reload presents a new instance of the same row: same uuid, re-carried token.
        shown.value = message(1, source, receivedTime = 5L)
        waitForIdle()

        onNodeWithText("Copy").assertIsDisplayed()
    }

    @Test
    fun emojiPickerDoesNotCarryToASameUuidRowFromAnotherSource() = runComposeUiTest {
        showRowWithViewModelProvider()
        shown.value = message(1, DatabaseSource(), emojis = listOf(ownReaction()))

        // The row's add-reaction button opens the emoji picker; the picker's state is keyed to the row's own token,
        // so a swap cannot hand it to a replacement row whose emoji tap would react to the wrong packet.
        onNodeWithContentDescription("React").performClick()
        waitUntil { pickerDialogIsOpen() }

        // The switch republishes the same uuid under a fresh token: the keyed picker must not survive it.
        shown.value = message(1, DatabaseSource(), emojis = listOf(ownReaction()))
        waitForIdle()

        waitUntil { !pickerDialogIsOpen() }
    }

    /** Whether the emoji picker's sheet content is on screen, loaded or failed to load — either way it is open. */
    private fun ComposeUiTest.pickerDialogIsOpen(): Boolean =
        onAllNodesWithText("Search emoji...").fetchSemanticsNodes().isNotEmpty() ||
            onAllNodesWithText("Unable to load emoji").fetchSemanticsNodes().isNotEmpty()

    /** The picker dialog resolves its view model through Metro, so provide the seam the screen normally supplies. */
    private fun ComposeUiTest.showRowWithViewModelProvider() {
        val factory =
            TestViewModelFactory(
                viewModelProviders =
                mapOf(
                    EmojiPickerViewModel::class to
                        {
                            EmojiPickerViewModel(FakeCustomEmojiPrefs(), EmojiRepository())
                        },
                ),
            )
        setContent {
            CompositionLocalProvider(
                LocalMetroViewModelFactory provides factory,
                LocalViewModelStoreOwner provides viewModelStoreOwner,
                LocalLifecycleOwner provides ResumedLifecycleOwner(),
            ) {
                MaterialTheme {
                    shown.value?.let { message ->
                        MessageItem(
                            node = node,
                            ourNode = node,
                            message = message,
                            selected = false,
                            emojis = message.emojis,
                            quickReactionsOpen = quickReactionsOpen.value,
                            onQuickReactionsOpenChange = { quickReactionsOpen.value = it },
                        )
                    }
                }
            }
        }
    }

    private fun ComposeUiTest.showRow() {
        setContent {
            MaterialTheme {
                shown.value?.let { message ->
                    MessageItem(
                        node = node,
                        ourNode = node,
                        message = message,
                        selected = false,
                        // The quick-reaction bar is hoisted; the double tap opens it through this state.
                        quickReactionsOpen = quickReactionsOpen.value,
                        onQuickReactionsOpenChange = { quickReactionsOpen.value = it },
                    )
                }
            }
        }
    }

    private fun ComposeUiTest.openSheet(text: String) {
        waitUntil { onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
        onNodeWithText(text).performTouchInput { doubleClick() }
        onNodeWithContentDescription("More message actions").performClick()
        onNodeWithText("Copy").assertIsDisplayed()
    }

    private class TestViewModelFactory(override val viewModelProviders: Map<KClass<out ViewModel>, () -> ViewModel>) :
        MetroViewModelFactory() {
        override val assistedFactoryProviders: Map<KClass<out ViewModel>, () -> ViewModelAssistedFactory> = emptyMap()
        override val manualAssistedFactoryProviders:
            Map<KClass<out ManualViewModelAssistedFactory>, () -> ManualViewModelAssistedFactory> =
            emptyMap()
    }

    private class TestViewModelStoreOwner : ViewModelStoreOwner {
        override val viewModelStore = ViewModelStore()
    }

    private class ResumedLifecycleOwner : LifecycleOwner {
        override val lifecycle: LifecycleRegistry =
            LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.RESUMED }
    }

    private fun message(
        number: Long,
        source: DatabaseSource?,
        receivedTime: Long = 0L,
        emojis: List<Reaction> = emptyList(),
    ) = Message(
        text = "message $number",
        time = "10:00",
        fromLocal = false,
        status = MessageStatus.RECEIVED,
        snr = 2.5f,
        rssi = -90,
        hopsAway = 0,
        uuid = number,
        receivedTime = receivedTime,
        node = node,
        read = true,
        routingError = 0,
        packetId = number.toInt(),
        emojis = emojis,
        replyId = null,
        source = source,
    )

    private fun ownReaction() = Reaction(
        replyId = 1,
        user = node.user,
        emoji = "👍",
        timestamp = 0L,
        snr = null,
        rssi = null,
        hopsAway = 2,
        status = MessageStatus.ERROR,
    )
}
