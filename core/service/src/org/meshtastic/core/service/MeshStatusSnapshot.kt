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
package org.meshtastic.core.service

import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.getPluralStringSuspend
import org.meshtastic.core.resources.getStringSuspend
import org.meshtastic.core.resources.glasses_status_new_messages
import org.meshtastic.core.resources.glasses_status_no_new_messages
import org.meshtastic.core.resources.glasses_status_no_nodes_heard
import org.meshtastic.core.resources.glasses_status_nodes_heard
import org.meshtastic.core.resources.glasses_status_not_connected
import org.meshtastic.core.resources.glasses_status_sentence

/** What a spoken mesh status reports: counts only, never message text, names or positions. */
data class MeshStatusSnapshot(val connected: Boolean, val unreadMessages: Int, val nodesHeard: Int)

/** Builds the one-sentence mesh status read aloud for [snapshot], such as "3 new messages, 12 nodes heard". */
suspend fun meshStatusSentence(snapshot: MeshStatusSnapshot): String {
    if (!snapshot.connected) return getStringSuspend(Res.string.glasses_status_not_connected)
    val messages =
        if (snapshot.unreadMessages > 0) {
            getPluralStringSuspend(
                Res.plurals.glasses_status_new_messages,
                snapshot.unreadMessages,
                snapshot.unreadMessages,
            )
        } else {
            getStringSuspend(Res.string.glasses_status_no_new_messages)
        }
    val nodes =
        if (snapshot.nodesHeard > 0) {
            getPluralStringSuspend(Res.plurals.glasses_status_nodes_heard, snapshot.nodesHeard, snapshot.nodesHeard)
        } else {
            getStringSuspend(Res.string.glasses_status_no_nodes_heard)
        }
    return getStringSuspend(Res.string.glasses_status_sentence, messages, nodes)
}
