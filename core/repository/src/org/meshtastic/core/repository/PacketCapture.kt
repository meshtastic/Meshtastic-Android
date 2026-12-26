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
package org.meshtastic.core.repository

import org.meshtastic.core.model.InterfaceId

/** How a logged packet passed between the app and the radio: what the packet log stores beside the packet itself. */
sealed interface PacketCapture {
    /** This app sent the packet over [session], so no reception belongs to it. */
    data class Sent(val session: ReceiveSession?) : PacketCapture

    /** The radio delivered the packet. */
    data class Received(
        val session: ReceiveSession,
        /** The SDK's delivery sequence within [session]. */
        val sequence: Long,
        /** The radio's own reception time in epoch seconds, or null when it had no clock. */
        val rxTime: Int?,
    ) : PacketCapture
}

/** One handshake with a radio and the packets passed until the next. Carries no radio address and no location. */
data class ReceiveSession(
    /** Phone time in milliseconds when the handshake completed. */
    val startedAt: Long,
    val link: InterfaceId?,
    val myNodeNum: Int,
    val firmwareVersion: String?,
    val appVersion: String,
)
