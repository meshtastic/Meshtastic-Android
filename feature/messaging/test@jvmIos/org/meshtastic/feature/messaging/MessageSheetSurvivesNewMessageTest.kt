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

import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingSource
import androidx.paging.PagingState
import androidx.paging.compose.collectAsLazyPagingItems
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.meshtastic.core.model.Message
import org.meshtastic.core.model.MessageStatus
import org.meshtastic.core.ui.component.preview.NodePreviewParameterProvider
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test

/** The sheet a message opens belongs to its row, so anything that rebuilds or drops the row closes it. */
@OptIn(ExperimentalTestApi::class, ExperimentalCoroutinesApi::class)
class MessageSheetSurvivesNewMessageTest {

    private val node = NodePreviewParameterProvider().minnieMouse

    // Paging presents its pages on the main dispatcher.
    @BeforeTest fun setMain() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @AfterTest fun resetMain() = Dispatchers.resetMain()

    @Test
    fun onTheOldestMessage() = runComposeUiTest {
        val chat = Chat(count = 2)
        show(chat, height = 600.dp)
        openSheetOn("message 1")

        chat.receive(1)
        waitForIdle()
        chat.finishReload()

        waitUntil { onAllNodesWithText("message 3").fetchSemanticsNodes().isNotEmpty() }
        waitForIdle()
        onNodeWithText("Copy").assertIsDisplayed()
    }

    @Test
    fun onAMessageTheNewOnesPushOffScreen() = runComposeUiTest {
        val chat = Chat(count = 10)
        show(chat, height = 300.dp)
        openSheetOn("message 9")

        chat.receive(8)
        chat.finishReload()

        waitUntil { onAllNodesWithText("message 18").fetchSemanticsNodes().isNotEmpty() }
        waitForIdle()
        onNodeWithText("Copy").assertIsDisplayed()
    }

    private fun ComposeUiTest.openSheetOn(text: String) {
        waitUntil { onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }
        waitForIdle()
        onNodeWithText(text).performTouchInput { doubleClick() }
        onNodeWithContentDescription("More message actions").performClick()
        onNodeWithText("Copy").assertIsDisplayed()
    }

    private fun ComposeUiTest.show(chat: Chat, height: Dp) = setContent {
        MaterialTheme {
            MessageListPaged(
                state =
                MessageListPagedState(
                    nodes = listOf(node),
                    ourNode = node,
                    messages = chat.pager.flow.collectAsLazyPagingItems(),
                    selectedIds = mutableStateOf(emptySet()),
                    contactKey = "0^all",
                ),
                handlers = MessageListHandlers({ _, _ -> }, { _, _ -> }, {}, {}, {}, {}),
                modifier = Modifier.height(height),
                quickEmojis = listOf("👍"),
            )
        }
    }

    /** Reloads from the start on every new message, and takes a while, as the message database does. */
    private inner class Chat(private var count: Int) {
        private var source: PagingSource<Int, Message>? = null
        private var reload = CompletableDeferred(Unit)

        val pager = Pager(PagingConfig(pageSize = 50)) { Source().also { source = it } }

        fun receive(messages: Int) {
            count += messages
            reload = CompletableDeferred()
            source?.invalidate()
        }

        fun finishReload() = reload.complete(Unit)

        private inner class Source : PagingSource<Int, Message>() {
            override fun getRefreshKey(state: PagingState<Int, Message>): Int? = null

            override suspend fun load(params: LoadParams<Int>): LoadResult<Int, Message> {
                reload.await()
                return LoadResult.Page((count downTo 1).map(::message), prevKey = null, nextKey = null)
            }
        }
    }

    private fun message(number: Int) = Message(
        text = "message $number",
        time = "10:00",
        fromLocal = false,
        status = MessageStatus.RECEIVED,
        snr = 2.5f,
        rssi = -90,
        hopsAway = 0,
        uuid = number.toLong(),
        receivedTime = 0L,
        node = node,
        read = true,
        routingError = 0,
        packetId = number,
        emojis = emptyList(),
        replyId = null,
        viaMqtt = false,
    )
}
