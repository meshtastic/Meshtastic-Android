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
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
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
import org.meshtastic.core.model.Reaction
import org.meshtastic.core.ui.component.preview.NodePreviewParameterProvider
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * State the message list captures from a row — the open quick-reaction bar, the reactions dialog, the unread divider —
 * is keyed to the database that supplied the row: a different database publishing drops or refuses it, because its bare
 * uuid or packet id would otherwise resolve against a replacement row, while a same-database reload re-carries the
 * token and keeps it.
 */
@OptIn(ExperimentalTestApi::class, ExperimentalCoroutinesApi::class)
class MessageListPublicationScopeTest {

    private val node = NodePreviewParameterProvider().minnieMouse

    // Paging presents its pages on the main dispatcher.
    @BeforeTest fun setMain() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @AfterTest fun resetMain() = Dispatchers.resetMain()

    @Test
    fun quickReactionBarClosesWhenADifferentDatabasePublishes() = runComposeUiTest {
        val sourceA = DatabaseSource()
        val sourceB = DatabaseSource()
        val chat = Chat()
        chat.publish(listOf(message(2, sourceA), message(1, sourceA)))
        val published = mutableStateOf<DatabaseSource?>(sourceA)
        show(chat, published)
        chat.finishReload()

        onNodeWithText("message 1").performTouchInput { longClick() }
        waitUntil { onAllNodesWithText(EMOJI).fetchSemanticsNodes().isNotEmpty() }

        // The switch republishes the same uuid under a fresh token: the bar must not hand over to the replacement
        // row, whose emoji tap would send a reaction to the wrong packet.
        chat.publish(listOf(message(2, sourceB), message(1, sourceB)))
        published.value = sourceB
        chat.finishReload()

        waitUntil { onAllNodesWithText(EMOJI).fetchSemanticsNodes().isEmpty() }
    }

    @Test
    fun reactionsDialogDismissesWhenADifferentDatabasePublishes() = runComposeUiTest {
        val sourceA = DatabaseSource()
        val sourceB = DatabaseSource()
        val chat = Chat()
        chat.publish(listOf(message(1, sourceA, emojis = listOf(ownReaction()))))
        val sent = mutableListOf<Pair<String, Int>>()
        val published = mutableStateOf<DatabaseSource?>(sourceA)
        show(chat, published) { emoji, id -> sent += emoji to id }
        chat.finishReload()

        onNodeWithText(EMOJI).performClick()
        waitUntil { onAllNodesWithText(DIALOG_CHIP).fetchSemanticsNodes().isNotEmpty() }

        // The dialog's resend would transmit under the captured reaction's reply id: a different database
        // publishing must dismiss it instead of leaving it aimed at a replacement row.
        chat.publish(listOf(message(1, sourceB, emojis = listOf(ownReaction()))))
        published.value = sourceB
        chat.finishReload()

        waitUntil { onAllNodesWithText(DIALOG_CHIP).fetchSemanticsNodes().isEmpty() }
        assertTrue(sent.isEmpty(), "a superseded dialog must never reach the send reaction path")
    }

    @Test
    fun reactionsDialogSurvivesASameDatabaseReloadOfTheSameUuidRow() = runComposeUiTest {
        val sourceA = DatabaseSource()
        val chat = Chat()
        chat.publish(listOf(message(1, sourceA, emojis = listOf(ownReaction()))))
        val published = mutableStateOf<DatabaseSource?>(sourceA)
        show(chat, published)
        chat.finishReload()

        onNodeWithText(EMOJI).performClick()
        waitUntil { onAllNodesWithText(DIALOG_CHIP).fetchSemanticsNodes().isNotEmpty() }

        // A same-database reload presents a new instance of the same row: same uuid, re-carried token.
        chat.publish(listOf(message(1, sourceA, emojis = listOf(ownReaction()))))
        chat.finishReload()

        waitUntil { onAllNodesWithText(DIALOG_CHIP).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun unreadDividerDoesNotLandOnAStaleGenerationRowWhenADifferentTokenPublishes() = runComposeUiTest {
        val sourceA = DatabaseSource()
        val sourceB = DatabaseSource()
        val chat = Chat()
        chat.publish(listOf(message(2, sourceA, read = false), message(1, sourceA)))
        val published = mutableStateOf<DatabaseSource?>(sourceA)
        show(chat, published, firstUnread = 2L)
        chat.finishReload()
        waitUntil { onAllNodesWithText(DIVIDER_TEXT).fetchSemanticsNodes().isNotEmpty() }

        // Stale presentation: the token moves before the replaced rows arrive, so the anchor uuid from the previous
        // generation must not mark the colliding row still on screen.
        published.value = sourceB
        waitUntil { onAllNodesWithText(DIVIDER_TEXT).fetchSemanticsNodes().isEmpty() }
    }

    @Test
    fun unreadDividerSurvivesASameDatabaseReloadOfTheSameRows() = runComposeUiTest {
        val sourceA = DatabaseSource()
        val chat = Chat()
        chat.publish(listOf(message(2, sourceA, read = false), message(1, sourceA)))
        val published = mutableStateOf<DatabaseSource?>(sourceA)
        show(chat, published, firstUnread = 2L)
        chat.finishReload()
        waitUntil { onAllNodesWithText(DIVIDER_TEXT).fetchSemanticsNodes().isNotEmpty() }

        // A same-database reload presents new instances of the same rows: same uuids, re-carried token.
        chat.publish(listOf(message(2, sourceA, read = false), message(1, sourceA)))
        chat.finishReload()

        waitUntil { onAllNodesWithText(DIVIDER_TEXT).fetchSemanticsNodes().isNotEmpty() }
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

    private fun ComposeUiTest.show(
        chat: Chat,
        published: MutableState<DatabaseSource?>,
        firstUnread: Long? = null,
        onSendReaction: (String, Int) -> Unit = { _, _ -> },
    ) = setContent {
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
                    firstUnreadMessageUuid = firstUnread,
                    hasUnreadMessages = firstUnread != null,
                ),
                handlers =
                MessageListHandlers(
                    onUnreadChanged = { _, _ -> },
                    onSendReaction = onSendReaction,
                    onClickChip = {},
                    onDeleteMessages = {},
                    onResendMessage = {},
                    onReply = {},
                ),
                modifier = Modifier.height(600.dp),
                quickEmojis = listOf(EMOJI),
            )
        }
    }

    private fun ownReaction() = Reaction(
        replyId = 1,
        user = node.user,
        emoji = EMOJI,
        timestamp = 0L,
        snr = null,
        rssi = null,
        hopsAway = 2,
        status = MessageStatus.ERROR,
    )

    private fun message(
        uuid: Long,
        source: DatabaseSource?,
        read: Boolean = true,
        emojis: List<Reaction> = emptyList(),
    ) = Message(
        text = "message $uuid",
        time = "10:00",
        fromLocal = false,
        status = MessageStatus.RECEIVED,
        snr = 2.5f,
        rssi = -90,
        hopsAway = 0,
        uuid = uuid,
        receivedTime = 0L,
        node = node,
        read = read,
        routingError = 0,
        packetId = uuid.toInt(),
        emojis = emojis,
        replyId = null,
        viaMqtt = false,
        source = source,
    )

    private companion object {
        const val EMOJI = "👍"

        /** The reactions dialog's merged chip label: emoji and count in one text, unlike the row's separate nodes. */
        const val DIALOG_CHIP = "${EMOJI}1"
        const val DIVIDER_TEXT = "New messages below"
    }
}
