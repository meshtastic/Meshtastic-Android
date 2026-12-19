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
package org.meshtastic.feature.xr

import org.meshtastic.sdk.ConnectionState

/** How the link to the radio reads on the palm card. */
enum class PalmLink {
    CONNECTED,
    SLEEPING,
    CONNECTING,
    DISCONNECTED,
}

/** What the palm card shows: the radio the app is set up with, its link and battery, and the unread messages. */
data class PalmStatus(val radioName: String?, val link: PalmLink, val batteryPercent: Int?, val unreadMessages: Int)

/**
 * The palm card's contents from the connected radio's [name] and reported [batteryLevel], the link's [connection] state
 * and the [unreadMessages] total. The battery shows only while the radio is reachable enough to have reported it, and
 * only as a real charge: firmware reports 101 for a radio on external power.
 */
fun palmStatus(name: String?, batteryLevel: Int?, connection: ConnectionState, unreadMessages: Int?): PalmStatus {
    val link =
        when (connection) {
            ConnectionState.Connected -> PalmLink.CONNECTED

            is ConnectionState.DeviceSleeping -> PalmLink.SLEEPING

            is ConnectionState.Connecting,
            is ConnectionState.Configuring,
            is ConnectionState.Reconnecting,
            -> PalmLink.CONNECTING

            ConnectionState.Disconnected,
            ConnectionState.Disconnecting,
            is ConnectionState.Failed,
            -> PalmLink.DISCONNECTED
        }
    val reported = link == PalmLink.CONNECTED || link == PalmLink.SLEEPING
    return PalmStatus(
        radioName = name?.takeIf { it.isNotBlank() },
        link = link,
        batteryPercent = batteryLevel?.takeIf { reported && it in BATTERY_PERCENTS },
        unreadMessages = (unreadMessages ?: 0).coerceAtLeast(0),
    )
}

private val BATTERY_PERCENTS = 0..100
