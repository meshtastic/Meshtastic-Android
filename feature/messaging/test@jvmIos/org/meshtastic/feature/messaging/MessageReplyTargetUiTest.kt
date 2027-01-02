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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.v2.runComposeUiTest
import org.meshtastic.core.model.DatabaseSource
import org.meshtastic.core.model.Message
import org.meshtastic.core.model.MessageStatus
import org.meshtastic.core.ui.component.preview.NodePreviewParameterProvider
import org.meshtastic.feature.messaging.component.ReplySnippet
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * The reply target is captured from one database's row: a different database publishing drops it, so the snippet
 * disappears and the next send refuses to attach a reply, instead of resolving the held packet id against a replacement
 * row that reused it. A same-database reload re-carries the token and keeps it.
 */
@OptIn(ExperimentalTestApi::class)
class MessageReplyTargetUiTest {

    private val node = NodePreviewParameterProvider().minnieMouse

    @Test
    fun snippetDropsAndTheReplyRefusesWhenADifferentDatabasePublishes() = runComposeUiTest {
        val sourceA = DatabaseSource()
        val sourceB = DatabaseSource()
        val published = mutableStateOf<DatabaseSource?>(sourceA)
        val presentedRow = mutableStateOf(row(1, sourceA))
        var holder: MessageReplyTarget? = null

        setContent {
            MaterialTheme {
                val target = remember { MessageReplyTarget() }
                holder = target
                LaunchedEffect(Unit) { target.set(row(1, sourceA)) }
                LaunchedEffect(published.value) { target.onSourcePublished(published.value) }
                // The screen's snippet derivation: packet id AND captured token must both match the displayed row.
                val targetPacketId = target.packetId
                val snippet = targetPacketId?.let { id ->
                    presentedRow.value.takeIf { it.packetId == id && it.source == target.source }
                }
                ReplySnippet(originalMessage = snippet, onClearReply = {}, ourNode = node)
            }
        }
        waitUntil { onAllNodesWithText("message 1").fetchSemanticsNodes().isNotEmpty() }
        assertEquals(1, holder!!.packetId)

        // The switch republishes the same uuid under a fresh token: the target is refused, not re-scoped.
        published.value = sourceB
        presentedRow.value = row(1, sourceB)
        waitUntil { onAllNodesWithText("message 1").fetchSemanticsNodes().isEmpty() }

        assertNull(holder!!.packetId, "the superseded reply must be refused, never re-scoped")
        assertNull(holder!!.source)
    }

    @Test
    fun snippetSurvivesASameDatabaseReloadOfTheSameUuidRow() = runComposeUiTest {
        val sourceA = DatabaseSource()
        val presentedRow = mutableStateOf(row(1, sourceA))
        var holder: MessageReplyTarget? = null

        setContent {
            MaterialTheme {
                val target = remember { MessageReplyTarget() }
                holder = target
                LaunchedEffect(Unit) { target.set(row(1, sourceA)) }
                LaunchedEffect(Unit) { target.onSourcePublished(sourceA) }
                val targetPacketId = target.packetId
                val snippet = targetPacketId?.let { id ->
                    presentedRow.value.takeIf { it.packetId == id && it.source == target.source }
                }
                ReplySnippet(originalMessage = snippet, onClearReply = {}, ourNode = node)
            }
        }
        waitUntil { onAllNodesWithText("message 1").fetchSemanticsNodes().isNotEmpty() }
        assertEquals(1, holder!!.packetId)

        // A same-database reload presents a new instance of the same row: same uuid, packet id, and re-carried
        // token, with distinct rendered text so its arrival proves the replacement row composed before the snippet
        // is judged.
        presentedRow.value = row(1, sourceA, receivedTime = 5L).copy(text = "message 1 reloaded")

        waitUntil { onAllNodesWithText("message 1 reloaded").fetchSemanticsNodes().isNotEmpty() }
        assertEquals(1, holder!!.packetId, "the held reply target survives a same-database reload")
        assertEquals(sourceA, holder!!.source)
    }

    @Test
    fun snippetAppearsWhenAPublishingCatchUpReachesTheHolderWithoutOtherChanges() = runComposeUiTest {
        val sourceA = DatabaseSource()
        val sourceB = DatabaseSource()
        val published = mutableStateOf<DatabaseSource?>(sourceA)
        val presentedRow = mutableStateOf(row(1, sourceB))
        val captureRow = mutableStateOf<Message?>(null)
        var holder: MessageReplyTarget? = null

        setContent {
            MaterialTheme {
                val target = remember { MessageReplyTarget() }
                holder = target
                LaunchedEffect(published.value) { target.onSourcePublished(published.value) }
                LaunchedEffect(captureRow.value) { captureRow.value?.let { target.set(it) } }
                val targetPacketId = target.packetId
                val snippet = targetPacketId?.let { id ->
                    presentedRow.value.takeIf { it.packetId == id && it.source == target.source }
                }
                ReplySnippet(originalMessage = snippet, onClearReply = {}, ourNode = node)
            }
        }
        waitUntil { holder != null }
        // The screen settles with A published, and only then the user replies to the row the next database already
        // presents: the capture lands under B and stays hidden while the published token still lags.
        captureRow.value = row(1, sourceB)
        waitForIdle()
        assertNull(holder!!.packetId, "the capture stays hidden while the published token lags")

        // The catch-up publication alone — no row change, nothing stale to clear — must restore the snippet.
        published.value = sourceB
        waitUntil { onAllNodesWithText("message 1").fetchSemanticsNodes().isNotEmpty() }
        assertEquals(1, holder!!.packetId, "the catch-up publication alone restores the live target")
        assertEquals(sourceB, holder!!.source)
    }

    private fun row(uuid: Long, source: DatabaseSource?, receivedTime: Long = 0L) = Message(
        text = "message $uuid",
        time = "10:00",
        fromLocal = false,
        status = MessageStatus.RECEIVED,
        snr = 2.5f,
        rssi = -90,
        hopsAway = 0,
        uuid = uuid,
        receivedTime = receivedTime,
        node = node,
        read = true,
        routingError = 0,
        packetId = uuid.toInt(),
        emojis = emptyList(),
        replyId = null,
        source = source,
    )
}
