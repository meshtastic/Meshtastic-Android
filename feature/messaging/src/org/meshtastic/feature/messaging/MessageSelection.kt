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

import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import org.meshtastic.core.model.DatabaseSource
import org.meshtastic.core.model.Message

/**
 * Selection of message rows, scoped to the database that supplied them.
 *
 * Row uuids are only unique within one database, so a selection made on one database's rows must never act on another
 * database's rows that reuse the same uuid. Every mutation is stamped with the [DatabaseSource] token carried by the
 * row the acting composition displayed — never with flow or container state — and is admitted only while that token is
 * still the one published for paged rows. A callback that lagged a database switch therefore holds a superseded token
 * whose actions are refused, never re-scoped; a transient empty presentation on the same database re-carries the same
 * token and keeps the selection; and a database switch drops the selection. The repository independently re-verifies a
 * delete's token inside its own admitted write, so a request can never delete rows of a database it was not taken
 * under, even when the active database changed while the request was in flight. The selection itself is screen-lifetime
 * state: nothing here is saved or restored, so a process restart starts clean.
 */
internal class MessageSelection {

    private val idsState = mutableStateOf(emptySet<Long>())
    private var scope: DatabaseSource? = null
    private var published: DatabaseSource? = null

    /** The live selection ids, for reading; mutations go through [toggle], [toggleSelectAll], and [clear]. */
    val selectedIds: State<Set<Long>> = idsState

    /**
     * Feeds the token the repository currently publishes for paged rows. A move drops a selection scoped to the
     * previous token and reports whether it did, so the screen can also dismiss a pending delete dialog acting on it.
     * Publication invalidates only: it never labels rows and never re-scopes an action in flight.
     */
    fun onSourcePublished(token: DatabaseSource?): Boolean {
        published = token
        val stale = scope != null && scope != token
        if (stale) clear()
        return stale
    }

    /** Toggles the displayed [message]'s uuid, stamped with that row's own token. */
    fun toggle(message: Message) {
        val token = message.source ?: return
        if (published != null && token != published) return
        val next =
            if (message.uuid in idsState.value) {
                idsState.value - message.uuid
            } else {
                idsState.value + message.uuid
            }
        if (next.isEmpty()) {
            clear()
        } else if (scope == null || scope == token) {
            scope = token
            idsState.value = next
        }
    }

    /**
     * Selects every visible [message], or deselects them all when the current selection is exactly their uuid set,
     * under the one token they must all carry; refused when they do not, so a handoff window cannot mix rows from two
     * databases into one selection.
     */
    fun toggleSelectAll(messages: List<Message>) {
        val token = messages.firstOrNull()?.source
        if (token == null || messages.any { it.source != token }) return
        if (published != null && token != published) return
        val visibleIds = messages.map { it.uuid }.toSet()
        if (idsState.value.isNotEmpty() && idsState.value == visibleIds) {
            clear()
        } else {
            scope = token
            idsState.value = visibleIds
        }
    }

    /**
     * Copies the selected rows out of the visible snapshot [messages], in its existing order, keeping only rows whose
     * own token matches both the selection and the published token, rendered with the screen's original [searching]
     * display rule. Empty when nothing qualifies, so the caller skips the clipboard write.
     */
    fun copyText(messages: List<Message>, searching: Boolean): String {
        val token = scope?.takeIf { published == null || published == it } ?: return ""
        return messages
            .filter { it.uuid in idsState.value && it.source == token }
            .joinToString("\n") { it.displayedText(searching = searching) }
    }

    /**
     * The token a delete of this selection may carry, or null when the selection cannot act on the current generation.
     * The repository re-verifies it against the database it admits the write to.
     */
    fun deleteToken(): DatabaseSource? = scope?.takeIf { published == null || published == it }

    /** Drops the selection and its scope: dismissal, handoff invalidation, and cleanup after a copy. */
    fun clear() {
        idsState.value = emptySet()
        scope = null
    }
}
