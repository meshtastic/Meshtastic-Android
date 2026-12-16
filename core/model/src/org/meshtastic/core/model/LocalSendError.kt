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
package org.meshtastic.core.model

/**
 * Why a send failed before the radio put it on the mesh, stored in `routing_error`. Values sit below -1 (no error) so
 * they never collide with a [org.meshtastic.proto.Routing.Error].
 */
object LocalSendError {
    /** The radio refused the packet at its transmit queue with a code that names no routing error. */
    const val RADIO_REJECTED = -2

    /** The link to the radio ended before the radio confirmed the packet. */
    const val CONNECTION_LOST = -3

    /** The packet never left the app's send queue. */
    const val NOT_SENT = -4

    fun isLocal(routingError: Int): Boolean = routingError in NOT_SENT..RADIO_REJECTED
}
