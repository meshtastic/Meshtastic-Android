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
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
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
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * State the message list captures from a row — the open quick-reaction bar, the reactions dialog, the unread divider —
 * is keyed to the database that supplied the row: a different database publishing drops or refuses it, because its bare
 * uuid or packet id would otherwise resolve against a replacement row, while a same-database reload re-carries the
 * token and keeps it. What the rows emit — a quick reaction, a dialog retry, a row-sheet delete — rides the emitting
 * row's own token and identity, never the token the list happens to be published under.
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
        show(chat, published) { emoji, id, _ -> sent += emoji to id }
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

        // A same-database reload presents a new instance of the same row: same uuid, re-carried token, distinct
        // rendered text, so its arrival proves the replacement page composed before the dialog claim is judged.
        chat.publish(listOf(message(1, sourceA, emojis = listOf(ownReaction())).copy(text = "message 1 reloaded")))
        chat.finishReload()

        waitUntil { onAllNodesWithText("message 1 reloaded").fetchSemanticsNodes().isNotEmpty() }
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

        // A same-database reload presents new instances of the same rows: same uuids, re-carried token, distinct
        // rendered text, so its arrival proves the replacement page composed before the divider claim is judged.
        chat.publish(
            listOf(
                message(2, sourceA, read = false).copy(text = "message 2 reloaded"),
                message(1, sourceA),
            ),
        )
        chat.finishReload()

        waitUntil { onAllNodesWithText("message 2 reloaded").fetchSemanticsNodes().isNotEmpty() }
        waitUntil { onAllNodesWithText(DIVIDER_TEXT).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun quickReactionSendsOnceWithTheRowPacketIdAndRowSource() = runComposeUiTest {
        val source = DatabaseSource()
        val chat = Chat()
        // A packet id distinct from the uuid pins the send to the packet id, not to the row uuid.
        chat.publish(listOf(message(2, source), message(1, source).copy(packetId = 31)))
        val sent = mutableListOf<Triple<String, Int, DatabaseSource?>>()
        val published = mutableStateOf<DatabaseSource?>(source)
        show(chat, published) { emoji, packetId, rowSource -> sent += Triple(emoji, packetId, rowSource) }
        chat.finishReload()

        onNodeWithText("message 1").performTouchInput { longClick() }
        waitUntil { onAllNodesWithText(EMOJI).fetchSemanticsNodes().isNotEmpty() }
        onAllNodesWithText(EMOJI)[0].performClick()

        // Token equality resolves by identity: a minted token, a null, or the published slot's value all fail here.
        assertEquals(listOf(Triple<String, Int, DatabaseSource?>(EMOJI, 31, source)), sent)
    }

    @Test
    fun quickReactionSendsTheRowSourceEvenWhenADifferentTokenIsPublished() = runComposeUiTest {
        val sourceA = DatabaseSource()
        val sourceB = DatabaseSource()
        val chat = Chat()
        chat.publish(listOf(message(2, sourceA), message(1, sourceA)))
        val sent = mutableListOf<Triple<String, Int, DatabaseSource?>>()
        val published = mutableStateOf<DatabaseSource?>(sourceA)
        show(chat, published) { emoji, packetId, rowSource -> sent += Triple(emoji, packetId, rowSource) }
        chat.finishReload()

        // The stale presentation the unread-divider guard covers: the published token moves before the replaced rows
        // arrive. The send must ride the tapped row's own token, never the token the list is published under.
        published.value = sourceB
        onNodeWithText("message 1").performTouchInput { longClick() }
        waitUntil { onAllNodesWithText(EMOJI).fetchSemanticsNodes().isNotEmpty() }
        onAllNodesWithText(EMOJI)[0].performClick()

        assertEquals(listOf(Triple<String, Int, DatabaseSource?>(EMOJI, 1, sourceA)), sent)
    }

    @Test
    fun quickReactionDoesNotResendAnEmojiTheRowAlreadyCarries() = runComposeUiTest {
        val source = DatabaseSource()
        val chat = Chat()
        chat.publish(listOf(message(1, source, emojis = listOf(ownReaction()))))
        val sent = mutableListOf<Triple<String, Int, DatabaseSource?>>()
        val published = mutableStateOf<DatabaseSource?>(source)
        show(chat, published) { emoji, packetId, rowSource -> sent += Triple(emoji, packetId, rowSource) }
        chat.finishReload()

        onNodeWithText("message 1").performTouchInput { longClick() }
        // The bar's quick emoji and the carried chip share the label; the bar composes before the bubble.
        waitUntil { onAllNodesWithText(EMOJI).fetchSemanticsNodes().size == 2 }
        onAllNodesWithText(EMOJI)[0].performClick()

        // The bar closed — its copy left, the carried chip stayed — and no dialog opened, so the tap reached the
        // bar's emoji and the row's own reaction check refused the duplicate.
        waitUntil { onAllNodesWithText(EMOJI).fetchSemanticsNodes().size == 1 }
        assertTrue(onAllNodesWithText(DIALOG_CHIP).fetchSemanticsNodes().isEmpty())
        assertTrue(sent.isEmpty(), "an emoji the row already carries must not be sent again from the bar")
    }

    @Test
    fun reactionsDialogRetrySendsTheCapturedReplyIdAndRowSourceOnce() = runComposeUiTest {
        val sourceA = DatabaseSource()
        val sourceB = DatabaseSource()
        val chat = Chat()
        // A reply id distinct from the row's packet id pins the retry to the captured reaction's reply id.
        chat.publish(listOf(message(1, sourceA, emojis = listOf(ownReaction().copy(replyId = 7)))))
        val sent = mutableListOf<Triple<String, Int, DatabaseSource?>>()
        val published = mutableStateOf<DatabaseSource?>(sourceA)
        show(chat, published) { emoji, replyId, rowSource -> sent += Triple(emoji, replyId, rowSource) }
        chat.finishReload()

        // Open the dialog over the stale presentation: the published token moved before the replaced rows arrived,
        // so the retry proves it acts on the token the dialog was displayed under, not the published one.
        published.value = sourceB
        onNodeWithText(EMOJI).performClick()
        waitUntil { onAllNodesWithText(DIALOG_CHIP).fetchSemanticsNodes().isNotEmpty() }

        // The failed reaction's own-row status entry routes to the retry affordance.
        onNodeWithContentDescription("Message delivery status").performClick()
        onNodeWithText("Resend").performClick()
        waitForIdle()

        assertEquals(listOf(Triple<String, Int, DatabaseSource?>(EMOJI, 7, sourceA)), sent)
        waitUntil { onAllNodesWithText(DIALOG_CHIP).fetchSemanticsNodes().isEmpty() }
    }

    @Test
    fun rowSheetDeleteEmitsOnlyTheIntendedRowWithItsUuidAndSource() = runComposeUiTest {
        val source = DatabaseSource()
        val chat = Chat()
        chat.publish(listOf(message(2, source), message(1, source)))
        val deleted = mutableListOf<Message>()
        val published = mutableStateOf<DatabaseSource?>(source)
        show(chat, published, onDeleteMessages = { deleted += it })
        chat.finishReload()

        onNodeWithText("message 1").performTouchInput { longClick() }
        waitUntil { onAllNodesWithText(EMOJI).fetchSemanticsNodes().isNotEmpty() }
        onNodeWithContentDescription("More message actions").performClick()
        onNodeWithText("Delete").assertIsDisplayed().performClick()

        // Exactly one emission, and it names the tapped row — uuid and token together, not its neighbor's.
        assertEquals(1, deleted.size)
        assertEquals(1L, deleted[0].uuid)
        assertSame(source, deleted[0].source)
    }

    @Test
    fun rowSheetDeleteUnderAStalePublicationNamesTheStaleRowToken() = runComposeUiTest {
        val sourceA = DatabaseSource()
        val sourceB = DatabaseSource()
        val chat = Chat()
        chat.publish(listOf(message(2, sourceA), message(1, sourceA)))
        val deleted = mutableListOf<Message>()
        val published = mutableStateOf<DatabaseSource?>(sourceA)
        show(chat, published, onDeleteMessages = { deleted += it })
        chat.finishReload()

        // The published token moves while the stale generation is still on screen: a delete from that generation
        // names the stale row's uuid AND its token, so the replacement that reuses the uuid stays untouched.
        published.value = sourceB
        onNodeWithText("message 1").performTouchInput { longClick() }
        waitUntil { onAllNodesWithText(EMOJI).fetchSemanticsNodes().isNotEmpty() }
        onNodeWithContentDescription("More message actions").performClick()
        onNodeWithText("Delete").assertIsDisplayed().performClick()

        assertEquals(1, deleted.size)
        assertEquals(1L, deleted[0].uuid)
        assertSame(sourceA, deleted[0].source)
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
        onDeleteMessages: (Message) -> Unit = {},
        // Last, so the existing trailing-lambda call sites keep binding their send-reaction capture here.
        onSendReaction: (String, Int, DatabaseSource?) -> Unit = { _, _, _ -> },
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
                    onDeleteMessages = onDeleteMessages,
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
