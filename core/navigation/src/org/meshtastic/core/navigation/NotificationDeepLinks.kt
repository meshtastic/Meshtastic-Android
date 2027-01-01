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
package org.meshtastic.core.navigation

import org.meshtastic.core.common.util.CommonUri

/**
 * The destination each notification opens, as a path under [DEEP_LINK_BASE_URI] that [DeepLinkRouter] routes. Every
 * platform's notifications take their click target from here, so a notification opens the same screen everywhere.
 */
object NotificationDeepLinks {
    /** Messages, reactions and alerts open their conversation. */
    fun conversation(contactKey: String): String = "messages/$contactKey"

    /** The messages group summary stands for several conversations, so it opens the conversation list. */
    const val MESSAGES: String = "messages"

    /** New-node and low-battery notifications open the node. */
    fun nodeDetail(nodeNum: Int): String = "nodes/$nodeNum"

    /** The new-node notification opens the node list once it stands for more than one node. */
    const val NODES: String = "nodes"

    fun waypoint(waypointId: Int): String = "map?waypointId=$waypointId"

    /** A public alert opens the alerts list on that alert. [key] is URL-encoded, since group keys contain ':'. */
    fun publicAlert(key: String): String {
        val link = CommonUri.parse(uri("map/alerts")).buildUpon().appendQueryParameter("key", key).build()
        return link.toString().removePrefix("$DEEP_LINK_BASE_URI/")
    }

    /** The sender request notification opens the senders waiting for a decision. */
    const val ALERT_SENDERS: String = "map/alerts/senders"

    const val MESH_BEACON: String = "discovery"

    const val FIRMWARE_UPDATE: String = "firmware/update"

    /** The connection-state and reconnect notices open the connections screen. */
    const val CONNECTIONS: String = "connections"

    /** The full URI for [path]. */
    fun uri(path: String): String = "$DEEP_LINK_BASE_URI/$path"
}
