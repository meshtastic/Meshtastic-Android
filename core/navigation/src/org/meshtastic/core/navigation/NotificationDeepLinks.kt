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

/**
 * The destination each notification opens, as a path under [DEEP_LINK_BASE_URI] that [DeepLinkRouter] routes. Every
 * platform's notifications take their click target from here, so a notification opens the same screen everywhere.
 */
object NotificationDeepLinks {
    /**
     * Messages, reactions and alerts open their conversation. A direct message's [contactKey] ends in the other node's
     * ID, which that node chooses, so every byte outside [KEY_SAFE] is percent-encoded to stay one path segment.
     */
    fun conversation(contactKey: String): String = CONVERSATION_PREFIX +
        contactKey.encodeToByteArray().joinToString("") { byte ->
            val char = byte.toInt().toChar()
            if (char in KEY_SAFE) {
                char.toString()
            } else {
                "%" + byte.toUByte().toString(HEX).uppercase().padStart(2, '0')
            }
        }

    /** The contact key of a [conversation] path, or null for any other path. */
    fun contactKeyOf(path: String): String? = path
        .takeIf { it.startsWith(CONVERSATION_PREFIX) }
        ?.removePrefix(CONVERSATION_PREFIX)
        ?.ifEmpty { null }
        ?.let { encoded ->
            val key = StringBuilder()
            val escapedBytes = ArrayList<Byte>()
            var index = 0
            while (index <= encoded.length) {
                val byte =
                    encoded
                        .takeIf { index < it.length && it[index] == '%' }
                        ?.substring(index + 1)
                        ?.take(2)
                        ?.takeIf { it.length == 2 && it.all { digit -> digit.digitToIntOrNull(HEX) != null } }
                        ?.toIntOrNull(HEX)
                if (byte != null) {
                    escapedBytes += byte.toByte()
                    index += ESCAPE_LENGTH
                } else {
                    key.append(escapedBytes.toByteArray().decodeToString())
                    escapedBytes.clear()
                    if (index < encoded.length) key.append(encoded[index])
                    index++
                }
            }
            key.toString()
        }

    /** New-node and low-battery notifications open the node. */
    fun nodeDetail(nodeNum: Int): String = "nodes/$nodeNum"

    /** The new-node notification opens the node list once it stands for more than one node. */
    const val NODES: String = "nodes"

    fun waypoint(waypointId: Int): String = "map?waypointId=$waypointId"

    const val MESH_BEACON: String = "discovery"

    const val FIRMWARE_UPDATE: String = "firmware/update"

    /** The connection-state and reconnect notices open the connections screen. */
    const val CONNECTIONS: String = "connections"

    private const val CONVERSATION_PREFIX = "messages/"
    private const val HEX = 16
    private const val ESCAPE_LENGTH = 3

    // `!` and `^` stay as written, so the usual keys, `0^all` and `0!a1b2c3d4`, keep the paths already saved.
    private val KEY_SAFE = (('a'..'z') + ('A'..'Z') + ('0'..'9') + "-._~!^".toList()).toSet()

    /** The full URI for [path]. */
    fun uri(path: String): String = "$DEEP_LINK_BASE_URI/$path"
}
