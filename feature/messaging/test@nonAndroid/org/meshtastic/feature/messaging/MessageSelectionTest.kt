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

import org.meshtastic.core.model.DatabaseSource
import org.meshtastic.core.model.Message
import org.meshtastic.core.model.MessageStatus
import org.meshtastic.core.ui.component.preview.NodePreviewParameterProvider
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Deterministic tests for the screen's selection seam: every mutation is stamped with the token carried by the row the
 * acting composition displayed, so a selection, its copy, or its delayed delete callback from one database can never
 * act on another database's rows that reuse the same uuid — whichever side lags.
 */
class MessageSelectionTest {

    private val sourceA = DatabaseSource()
    private val sourceB = DatabaseSource()

    @Test
    fun `a current row selects and copies with the searching display rule and snapshot order`() {
        val selection = MessageSelection()
        selection.onSourcePublished(sourceA)
        selection.toggle(row(1, sourceA, text = "original"))
        assertEquals(setOf(1L), selection.selectedIds.value)

        // Copy follows the snapshot's existing order, not selection order.
        selection.toggle(row(2, sourceA, text = "second"))
        assertEquals(
            "second\noriginal",
            selection.copyText(listOf(row(2, sourceA, text = "second"), row(1, sourceA, text = "original")), false),
        )

        // Copy renders what the bubble displays: the original text while searching, else the shown translation.
        val translated = row(1, sourceA, text = "original").copy(showTranslated = true, translatedText = "traducido")
        assertEquals("traducido", selection.copyText(listOf(translated), searching = false))
        assertEquals("original", selection.copyText(listOf(translated), searching = true))
    }

    @Test
    fun `a stale callback from the superseded database is refused for every action`() {
        val selection = MessageSelection()
        selection.onSourcePublished(sourceA)
        selection.toggle(row(1, sourceA))
        assertEquals(setOf(1L), selection.selectedIds.value)

        // The database moved to B; a callback captured while A was displayed fires now.
        assertTrue(selection.onSourcePublished(sourceB), "a switch must report the dropped selection")
        assertEquals(emptySet(), selection.selectedIds.value)

        selection.toggle(row(1, sourceA))
        assertEquals(emptySet(), selection.selectedIds.value, "a stale callback must not select")
        assertEquals("", selection.copyText(listOf(row(1, sourceA, text = "A")), searching = false))
        assertNull(selection.deleteToken(), "a stale selection must not resolve a delete token")
    }

    @Test
    fun `a same-uuid row from another database cannot join or be copied into the selection`() {
        val selection = MessageSelection()
        selection.onSourcePublished(sourceA)
        selection.toggle(row(1, sourceA, text = "A"))

        selection.toggle(row(1, sourceB, text = "B"))

        assertEquals(setOf(1L), selection.selectedIds.value, "a B row must not join an A selection")
        assertEquals("", selection.copyText(listOf(row(1, sourceB, text = "B")), searching = false))
        assertEquals("A", selection.copyText(listOf(row(1, sourceA, text = "A")), searching = false))
    }

    @Test
    fun `a same-database empty reload keeps the selection and its copy`() {
        val selection = MessageSelection()
        selection.onSourcePublished(sourceA)
        selection.toggle(row(1, sourceA, text = "A"))

        // Empty presentations and further publications on the same database re-carry the same token.
        assertFalse(selection.onSourcePublished(sourceA))
        assertEquals(setOf(1L), selection.selectedIds.value)
        assertEquals("", selection.copyText(emptyList(), searching = false), "an empty snapshot copies nothing")
        assertEquals("A", selection.copyText(listOf(row(1, sourceA, text = "A")), searching = false))
    }

    @Test
    fun `select all acts only on rows sharing one token`() {
        val selection = MessageSelection()
        selection.onSourcePublished(sourceA)

        selection.toggleSelectAll(listOf(row(1, sourceA), row(2, sourceA)))
        assertEquals(setOf(1L, 2L), selection.selectedIds.value)
        assertEquals(sourceA, selection.deleteToken())

        selection.toggleSelectAll(listOf(row(1, sourceA), row(2, sourceA)))
        assertTrue(selection.selectedIds.value.isEmpty(), "select all on a full selection deselects")
        assertNull(selection.deleteToken())

        selection.toggle(row(1, sourceA))
        selection.toggleSelectAll(listOf(row(1, sourceA), row(2, sourceB)))
        assertEquals(setOf(1L), selection.selectedIds.value, "mixed tokens must not select all")
    }

    @Test
    fun `select all selects a changed visible set of the same size instead of clearing`() {
        val selection = MessageSelection()
        selection.onSourcePublished(sourceA)
        selection.toggle(row(1, sourceA))
        assertEquals(setOf(1L), selection.selectedIds.value)

        selection.toggleSelectAll(listOf(row(2, sourceA)))
        assertEquals(setOf(2L), selection.selectedIds.value, "a different visible row must be selected, not cleared")
        assertEquals(sourceA, selection.deleteToken())

        selection.toggle(row(3, sourceA))
        assertEquals(setOf(2L, 3L), selection.selectedIds.value)
        selection.toggleSelectAll(listOf(row(3, sourceA), row(4, sourceA)))
        assertEquals(
            setOf(3L, 4L),
            selection.selectedIds.value,
            "a changed visible set with the same count must replace the selection",
        )
    }

    @Test
    fun `select all keeps visible-page semantics by selecting the visible page and clearing only its exact set`() {
        val selection = MessageSelection()
        selection.onSourcePublished(sourceA)
        selection.toggle(row(1, sourceA))
        selection.toggle(row(3, sourceA))

        selection.toggleSelectAll(listOf(row(1, sourceA), row(2, sourceA)))
        assertEquals(setOf(1L, 2L), selection.selectedIds.value, "select all selects only the visible page")
        assertEquals(sourceA, selection.deleteToken())

        selection.toggleSelectAll(listOf(row(1, sourceA), row(2, sourceA)))
        assertTrue(selection.selectedIds.value.isEmpty(), "select all on the exact visible set clears")
        assertNull(selection.deleteToken())
    }

    @Test
    fun `select all follows a published source change and refuses a stale page`() {
        val selection = MessageSelection()
        selection.onSourcePublished(sourceA)
        selection.toggleSelectAll(listOf(row(1, sourceA)))
        assertEquals(setOf(1L), selection.selectedIds.value)

        selection.toggleSelectAll(listOf(row(2, sourceB)))
        assertEquals(setOf(1L), selection.selectedIds.value, "a page from an unpublished source must be refused")

        assertTrue(selection.onSourcePublished(sourceB))
        assertEquals(emptySet(), selection.selectedIds.value, "a source change must drop the old selection")

        selection.toggleSelectAll(listOf(row(2, sourceB)))
        assertEquals(setOf(2L), selection.selectedIds.value)
        assertEquals(sourceB, selection.deleteToken())

        selection.toggleSelectAll(listOf(row(1, sourceA)))
        assertEquals(setOf(2L), selection.selectedIds.value, "a stale page must be refused under the new source")
    }

    @Test
    fun `rows without a token cannot select or copy`() {
        val selection = MessageSelection()
        selection.onSourcePublished(sourceA)

        selection.toggle(row(1, null))
        assertTrue(selection.selectedIds.value.isEmpty())
        selection.toggleSelectAll(listOf(row(1, null), row(2, null)))
        assertTrue(selection.selectedIds.value.isEmpty())
        assertEquals("", selection.copyText(listOf(row(1, null, text = "x")), searching = false))
    }

    @Test
    fun `the delete token follows the initiating generation`() {
        val selection = MessageSelection()
        selection.onSourcePublished(sourceA)
        selection.toggle(row(1, sourceA))
        assertEquals(sourceA, selection.deleteToken())

        selection.onSourcePublished(sourceB)
        assertNull(selection.deleteToken(), "a switch must not let a pending dialog delete under the old token")
    }

    @Test
    fun `clear drops the selection and its token`() {
        val selection = MessageSelection()
        selection.onSourcePublished(sourceA)
        selection.toggle(row(1, sourceA))

        selection.clear()

        assertTrue(selection.selectedIds.value.isEmpty())
        assertNull(selection.deleteToken())
    }

    private fun row(uuid: Long, source: DatabaseSource?, text: String = "message $uuid") = Message(
        uuid = uuid,
        receivedTime = 0L,
        node = NodePreviewParameterProvider().minnieMouse,
        text = text,
        fromLocal = false,
        time = "10:00",
        read = true,
        status = MessageStatus.RECEIVED,
        routingError = 0,
        packetId = uuid.toInt(),
        emojis = emptyList(),
        snr = 2.5f,
        rssi = -90,
        hopsAway = 0,
        replyId = null,
        viaMqtt = false,
        source = source,
    )
}
