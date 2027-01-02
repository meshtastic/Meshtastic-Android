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

import androidx.compose.runtime.derivedStateOf
import org.meshtastic.core.model.DatabaseSource
import org.meshtastic.core.model.Message
import org.meshtastic.core.model.MessageStatus
import org.meshtastic.core.ui.component.preview.NodePreviewParameterProvider
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Deterministic tests for the screen's reply seam: the reply target carries the packet id together with the token of
 * the row it was captured from, so a reply held across a database switch can never attach to a replacement row that
 * reused the packet id — whichever side lags.
 */
class MessageReplyTargetTest {

    private val sourceA = DatabaseSource()
    private val sourceB = DatabaseSource()

    @Test
    fun `a current row publishes its target through the snapshot state the UI reads`() {
        val target = MessageReplyTarget()
        target.onSourcePublished(sourceA)
        val observed = derivedStateOf { target.packetId to target.source }
        assertNull(observed.value.first, "no target is published before a row is selected")

        target.set(row(1, sourceA, packetId = 500))

        assertEquals(
            500 to sourceA,
            observed.value,
            "the snapshot state the UI reads publishes the selected row's packet id and token",
        )
    }

    @Test
    fun `a publication under a different token drops the target and reports it`() {
        val target = MessageReplyTarget()
        target.onSourcePublished(sourceA)
        target.set(row(1, sourceA, packetId = 500))

        assertTrue(target.onSourcePublished(sourceB), "a database switch must report the dropped target")

        assertNull(target.packetId, "a superseded reply must be refused, never re-scoped")
        assertNull(target.source)
    }

    @Test
    fun `a same-database reload re-carries the token and keeps the target`() {
        val target = MessageReplyTarget()
        target.onSourcePublished(sourceA)
        target.set(row(1, sourceA, packetId = 500))

        assertFalse(target.onSourcePublished(sourceA), "a same-database reload keeps the target")

        assertEquals(500, target.packetId)
        assertEquals(sourceA, target.source)
    }

    @Test
    fun `a send clears the target and nothing is restored`() {
        val target = MessageReplyTarget()
        target.onSourcePublished(sourceA)
        target.set(row(1, sourceA, packetId = 500))

        target.clear()

        assertNull(target.packetId)
        assertNull(target.source)
        assertFalse(target.onSourcePublished(sourceA))
    }

    @Test
    fun `a target from a row without a token is dropped on the first publication`() {
        val target = MessageReplyTarget()
        target.set(row(1, source = null, packetId = 500))

        // A bare packet id cannot be verified against the database that publishes: on the first publication the
        // untokenized target is dropped instead of living on unverifiable provenance.
        assertTrue(target.onSourcePublished(sourceA), "an untokenized target cannot be verified, so it is dropped")

        assertNull(target.packetId, "the unverified reply must be dropped, never kept")
        assertNull(target.source)
    }

    @Test
    fun `a target captured under a published token is dropped by its next publication`() {
        val target = MessageReplyTarget()
        target.onSourcePublished(sourceA)
        target.set(row(1, source = null, packetId = 500))

        // The bare packet id cannot be verified against the published token, so the publication drops it like any
        // target whose provenance does not match.
        assertTrue(target.onSourcePublished(sourceA), "an unverified capture is dropped by the next publication")

        assertNull(target.packetId)
        assertNull(target.source)
    }

    @Test
    fun `a captured selection is the live instance and clears only itself`() {
        val target = MessageReplyTarget()
        target.onSourcePublished(sourceA)
        target.set(row(1, sourceA, packetId = 500))
        val captured = assertNotNull(target.capture())
        assertEquals(500, captured.packetId)
        assertEquals(sourceA, captured.source)

        assertTrue(target.clearIfCurrent(captured), "the exact captured selection clears")
        assertNull(target.packetId)
        assertFalse(target.clearIfCurrent(captured), "a cleared selection never clears anything again")
    }

    @Test
    fun `a re-selected equal target is a distinct selection an earlier send cannot clear`() {
        val target = MessageReplyTarget()
        target.onSourcePublished(sourceA)
        target.set(row(1, sourceA, packetId = 500))
        val captured = assertNotNull(target.capture())

        // The user clears the snippet and re-selects the same row while an earlier send is suspended: equal
        // values, but a new selection that the suspended send's acceptance must leave alone.
        target.clear()
        target.set(row(1, sourceA, packetId = 500))

        assertFalse(target.clearIfCurrent(captured), "an earlier send must not clear a re-selected reply")
        assertEquals(500, target.packetId)
        assertEquals(sourceA, target.source)

        assertTrue(target.clearIfCurrent(assertNotNull(target.capture())))
        assertNull(target.packetId)
    }

    @Test
    fun `a same-database reload keeps the captured selection so acceptance still clears it`() {
        val target = MessageReplyTarget()
        target.onSourcePublished(sourceA)
        target.set(row(1, sourceA, packetId = 500))
        val captured = assertNotNull(target.capture())

        assertFalse(target.onSourcePublished(sourceA))

        assertTrue(target.clearIfCurrent(captured), "an accepted send clears the unchanged selection across a reload")
        assertNull(target.packetId)
    }

    @Test
    fun `a dropped target captures nothing and cannot clear a newer selection`() {
        val target = MessageReplyTarget()
        target.onSourcePublished(sourceA)
        target.set(row(1, sourceA, packetId = 500))
        val captured = assertNotNull(target.capture())
        target.onSourcePublished(sourceB)

        assertNull(target.capture(), "a dropped target has no live selection to capture")
        assertFalse(target.clearIfCurrent(captured), "a stale capture must not clear anything")
        assertNull(target.packetId)

        target.set(row(2, sourceB, packetId = 600))
        assertFalse(target.clearIfCurrent(captured), "a stale capture must not clear the newer selection")
        assertEquals(600, target.packetId)
    }

    private fun row(uuid: Long, source: DatabaseSource?, packetId: Int, text: String = "message $uuid") = Message(
        text = text,
        time = "10:00",
        fromLocal = false,
        status = MessageStatus.RECEIVED,
        snr = 2.5f,
        rssi = -90,
        hopsAway = 0,
        uuid = uuid,
        receivedTime = 0L,
        node = NodePreviewParameterProvider().minnieMouse,
        read = true,
        routingError = 0,
        packetId = packetId,
        emojis = emptyList(),
        replyId = null,
        source = source,
    )
}
