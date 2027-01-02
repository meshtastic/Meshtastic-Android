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
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.meshtastic.core.model.DatabaseSource
import org.meshtastic.core.model.Message
import org.meshtastic.core.model.MessageStatus
import org.meshtastic.core.ui.component.preview.NodePreviewParameterProvider
import org.meshtastic.core.ui.util.readPlainText
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The copy action writes the admitted rows' text onto the clipboard. Asserting the written text reads the clip entry
 * back through the platform API, which iOS does not implement, so this lives on the JVM target only; the write count
 * and selection behavior are pinned by the shared [MessageSelectionUiTest].
 */
@OptIn(ExperimentalTestApi::class, ExperimentalCoroutinesApi::class)
class MessageSelectionUiClipboardTest {

    // The copy's clipboard write launches through the composition scope, which resolves to Main.
    @BeforeTest fun setMain() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @AfterTest fun resetMain() = Dispatchers.resetMain()

    @Test
    fun copyWritesTheAdmittedRowsTextToTheClipboard() = runComposeUiTest {
        val clipboard = RecordingClipboard()
        val sourceA = DatabaseSource()
        val visible = mutableStateOf(listOf<Message?>(message(1, sourceA), message(2, sourceA)))
        val selectionUi = show(clipboard, DeleteRecorder(), mutableStateOf(sourceA), visible)

        selectionUi.selection.toggle(message(1, sourceA))
        waitUntil { onAllNodesWithText("1").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithContentDescription("Copy").performClick()
        waitUntil { clipboard.writes.isNotEmpty() }
        waitForIdle()

        assertEquals("message 1", runBlocking { clipboard.readPlainText() })
    }

    private fun ComposeUiTest.show(
        clipboard: Clipboard,
        recorder: DeleteRecorder,
        published: State<DatabaseSource?>,
        visible: State<List<Message?>>,
    ): MessageSelectionUi {
        var ui: MessageSelectionUi? = null
        setContent {
            CompositionLocalProvider(LocalClipboard provides clipboard) {
                MaterialTheme {
                    val selectionUi =
                        rememberMessageSelectionUi(
                            messageSource = published.value,
                            deleteMessages = recorder::deleteMessages,
                        )
                    ui = selectionUi
                    selectionUi.SelectionTopBar(searching = { false }, visibleSnapshot = { visible.value })
                    selectionUi.DeleteDialogIfPending()
                }
            }
        }
        waitUntil { ui != null }
        return ui!!
    }

    private class RecordingClipboard : Clipboard {
        val writes = mutableListOf<ClipEntry?>()

        private var entry: ClipEntry? = null

        override suspend fun getClipEntry(): ClipEntry? = entry

        override suspend fun setClipEntry(clipEntry: ClipEntry?) {
            writes += clipEntry
            entry = clipEntry
        }
    }

    private class DeleteRecorder {
        val calls = mutableListOf<Pair<List<Long>, DatabaseSource?>>()

        fun deleteMessages(ids: List<Long>, source: DatabaseSource?) = calls.add(ids to source)
    }

    private fun message(number: Long, source: DatabaseSource?) = Message(
        text = "message $number",
        time = "10:00",
        fromLocal = false,
        status = MessageStatus.RECEIVED,
        snr = 2.5f,
        rssi = -90,
        hopsAway = 0,
        uuid = number,
        receivedTime = 0L,
        node = NodePreviewParameterProvider().minnieMouse,
        read = true,
        routingError = 0,
        packetId = number.toInt(),
        emojis = emptyList(),
        replyId = null,
        source = source,
    )
}
