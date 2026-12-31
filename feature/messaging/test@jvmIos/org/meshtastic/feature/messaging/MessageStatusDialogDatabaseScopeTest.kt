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
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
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
import org.meshtastic.core.model.DatabaseSource
import org.meshtastic.core.model.Message
import org.meshtastic.core.model.MessageStatus
import org.meshtastic.core.ui.component.preview.NodePreviewParameterProvider
import org.meshtastic.feature.messaging.component.MESSAGE_STATUS_LABEL_TEST_TAG
import org.meshtastic.proto.Routing
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * The delivery-status dialog captures the clicked row: a different database publishing must dismiss it instead of
 * re-resolving its bare uuid against a replacement row — whose status and resend eligibility it would otherwise adopt,
 * and whose text its resend would queue.
 */
@OptIn(ExperimentalTestApi::class, ExperimentalCoroutinesApi::class)
class MessageStatusDialogDatabaseScopeTest {

    private val node = NodePreviewParameterProvider().minnieMouse

    // Paging presents its pages on the main dispatcher.
    @BeforeTest fun setMain() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @AfterTest fun resetMain() = Dispatchers.resetMain()

    @Test
    fun statusDialogDismissesWhenADifferentDatabasePublishes() = runComposeUiTest {
        val sourceA = DatabaseSource()
        val sourceB = DatabaseSource()
        val chat = Chat()
        chat.publish(listOf(failedMessage(1, sourceA)))
        val resent = mutableListOf<Message>()
        val published = mutableStateOf<DatabaseSource?>(sourceA)
        show(chat, published, onResend = { resent += it })
        chat.finishReload()

        openStatusDialog()

        // The switch republishes the same uuid under a fresh token: the dialog must not adopt the replacement
        // row's status, and its resend must not queue the replacement row's text.
        chat.publish(listOf(failedMessage(1, sourceB).copy(text = "message 1 replaced")))
        published.value = sourceB
        chat.finishReload()

        // The replacement row carries a distinct rendered text, so its arrival proves the replacement page composed
        // before the dismissal is judged: a dialog that closes on publication but reopens with the replacement row
        // fails the later checks.
        waitUntil { onAllNodesWithText("message 1 replaced").fetchSemanticsNodes().isNotEmpty() }
        waitUntil { onAllNodesWithText("Resend").fetchSemanticsNodes().isEmpty() }
        assertTrue(resent.isEmpty(), "a superseded dialog must never reach the resend path")
    }

    @Test
    fun statusDialogSurvivesASameDatabaseReloadOfTheSameUuidRow() = runComposeUiTest {
        val sourceA = DatabaseSource()
        val chat = Chat()
        chat.publish(listOf(failedMessage(1, sourceA)))
        val published = mutableStateOf<DatabaseSource?>(sourceA)
        show(chat, published, onResend = {})
        chat.finishReload()

        openStatusDialog()
        onNodeWithText(ORIGINAL_STATUS_TITLE).assertExists()

        // A same-database reload presents a new instance of the same row: same uuid, re-carried token — the dialog
        // keeps tracking it and adopts its live status in place. The replacement row carries a distinct rendered
        // text, so its arrival proves the replacement page composed before the dialog's adoption is judged.
        val republished = failedMessage(1, sourceA, receivedTime = 5L, routingError = Routing.Error.TIMEOUT.value)
        chat.publish(listOf(republished.copy(text = "message 1 reloaded")))
        chat.finishReload()

        waitUntil { onAllNodesWithText("message 1 reloaded").fetchSemanticsNodes().isNotEmpty() }
        // The adopted TIMEOUT row renames the dialog's own headline — a stale dialog stuck on the original row keeps
        // the original title and fails here — and adds the timeout detail, rendered only by the dialog, which
        // distinguishes the live status inside the dialog from the identical label the underlying list row shows.
        waitUntil { onAllNodesWithText(ADOPTED_STATUS_TITLE).fetchSemanticsNodes().isNotEmpty() }
        waitUntil { onAllNodesWithText(TIMEOUT_DETAIL).fetchSemanticsNodes().isNotEmpty() }
        waitUntil { onAllNodesWithText("Resend").fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun statusDialogResendCarriesTheRowToken() = runComposeUiTest {
        val sourceA = DatabaseSource()
        val chat = Chat()
        chat.publish(listOf(failedMessage(1, sourceA)))
        val resent = mutableListOf<Message>()
        val published = mutableStateOf<DatabaseSource?>(sourceA)
        show(chat, published, onResend = { resent += it })
        chat.finishReload()

        openStatusDialog()
        onNodeWithText("Resend").performClick()
        waitForIdle()

        assertEquals(1, resent.size)
        assertEquals(1L, resent[0].uuid)
        assertSame(sourceA, resent[0].source)
    }

    private fun ComposeUiTest.openStatusDialog() {
        // A failed local message renders its clickable status label; tapping it opens the delivery-status dialog.
        onNodeWithTag(MESSAGE_STATUS_LABEL_TEST_TAG).performClick()
        waitUntil { onAllNodesWithText("Resend").fetchSemanticsNodes().isNotEmpty() }
    }

    /** Reloads from the start on every publish, and takes a while, as the message database does. */
    private class Chat {
        var rows: List<Message> = emptyList()

        private var source: PagingSource<Int, Message>? = null
        private var reload = CompletableDeferred(Unit)

        val pager = Pager(PagingConfig(pageSize = 50, enablePlaceholders = false)) { Source().also { source = it } }

        fun publish(rows: List<Message>) {
            this.rows = rows
            reload = CompletableDeferred()
            source?.invalidate()
        }

        fun finishReload() = reload.complete(Unit)

        private inner class Source : PagingSource<Int, Message>() {
            override fun getRefreshKey(state: PagingState<Int, Message>): Int? = null

            override suspend fun load(params: LoadParams<Int>): LoadResult<Int, Message> {
                reload.await()
                return LoadResult.Page(rows.asReversed(), prevKey = null, nextKey = null)
            }
        }
    }

    private fun ComposeUiTest.show(chat: Chat, published: MutableState<DatabaseSource?>, onResend: (Message) -> Unit) =
        setContent {
            MaterialTheme {
                MessageListPaged(
                    state =
                    MessageListPagedState(
                        nodes = listOf(node),
                        ourNode = node,
                        messages = chat.pager.flow.collectAsLazyPagingItems(),
                        selection = MessageSelection(),
                        contactKey = "0^all",
                        messageSource = published.value,
                    ),
                    handlers =
                    MessageListHandlers(
                        onUnreadChanged = { _, _ -> },
                        onSendReaction = { _, _, _ -> },
                        onClickChip = {},
                        onDeleteMessages = {},
                        onResendMessage = onResend,
                        onReply = {},
                    ),
                    modifier = Modifier.height(600.dp),
                )
            }
        }

    /** A failed outgoing message, so the status dialog offers the resend action. */
    private fun failedMessage(uuid: Long, source: DatabaseSource?, receivedTime: Long = 0L, routingError: Int = 0) =
        Message(
            text = "message $uuid",
            time = "10:00",
            fromLocal = true,
            status = MessageStatus.ERROR,
            snr = null,
            rssi = null,
            hopsAway = 0,
            uuid = uuid,
            receivedTime = receivedTime,
            node = node,
            read = true,
            routingError = routingError,
            packetId = uuid.toInt(),
            emojis = emptyList(),
            replyId = null,
            source = source,
        )

    private companion object {
        /** Dialog-only strings: list rows render only the status text, never the dialog's title or detail line. */
        const val ORIGINAL_STATUS_TITLE = "Message delivery status"
        const val ADOPTED_STATUS_TITLE = "Error"

        /** The timeout routing error's detail line, rendered by the dialog and never by the list row. */
        const val TIMEOUT_DETAIL =
            "No acknowledgment was received in time. Try again when you have better signal or more mesh coverage."
    }
}
