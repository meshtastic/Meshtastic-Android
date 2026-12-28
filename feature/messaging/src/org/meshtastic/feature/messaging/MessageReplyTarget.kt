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

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.meshtastic.core.model.DatabaseSource
import org.meshtastic.core.model.Message

/**
 * Screen-lifetime holder of the message a reply is aimed at, scoped to the database that supplied the row.
 *
 * The reply target is a mesh packet id plus the token of the row it was captured from. Packet ids are only unique
 * within one database, so a reply held across a database switch must never attach to a replacement row that reused the
 * packet id: [packetId] reads null once a different database publishes, and the send refuses, while a same-database
 * reload re-carries the token and keeps the target. Nothing here is saved or restored, so a process restart starts
 * clean — the same lifetime doctrine as [MessageSelectionUi].
 */
internal class MessageReplyTarget {

    private data class Target(val packetId: Int, val source: DatabaseSource?)

    private val targetState = mutableStateOf<Target?>(null)

    // Snapshot state: a publication that only moves admission — nothing stale to clear — still invalidates every
    // derived read, so the rendered snippet follows the catch-up publication immediately.
    private var published by mutableStateOf<DatabaseSource?>(null)

    /** The reply's target packet id while it may still be acted on, or null when cleared or superseded. */
    val packetId: Int?
        get() = live()?.packetId

    /** The token of the row the live target was captured from, for matching the displayed snippet exactly. */
    val source: DatabaseSource?
        get() = live()?.source

    private fun live(): Target? = targetState.value?.takeIf { published == null || published == it.source }

    /**
     * Feeds the token the repository currently publishes for paged rows. A publication under a different token drops
     * the held target and reports whether it did, so the screen can also refresh anything derived from it. Publication
     * invalidates only: it never labels rows and never re-scopes a reply already sent.
     */
    fun onSourcePublished(token: DatabaseSource?): Boolean {
        published = token
        val stale = targetState.value != null && targetState.value?.source != token
        if (stale) targetState.value = null
        return stale
    }

    /** Captures [message]'s packet id and its row's own token as the reply target, or clears it on a null row. */
    fun set(message: Message?) {
        targetState.value = message?.let { Target(it.packetId, it.source) }
    }

    /** Drops the target: the reply was sent, or the user cleared the snippet. */
    fun clear() {
        targetState.value = null
    }
}
