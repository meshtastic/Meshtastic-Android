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

import org.meshtastic.core.model.util.normalizeWebSocketUrl

private val BLE_ADDRESS = Regex("[0-9A-Fa-f]{2}(:[0-9A-Fa-f]{2}){5}")

// The forms `parseTcpRadioAddress` splits: `host`, `host:port`, or a bracketed IPv6 literal with an optional port.
private const val MAX_PORT = 65535
private val TCP_ADDRESS = Regex("""(\[[0-9A-Za-z:.%_]+\]|[^\s:\[\]]+)(:\d{1,5})?""")

/**
 * Whether a deep link's [address] names a transport this app knows, in a form it can connect to. A link that fails this
 * opens the Connections screen without asking to connect. Demo addresses link only while [virtualAllowed], so a link
 * cannot drop a real radio for a demo transport that would then refuse to start.
 */
fun isLinkableAddress(address: String, virtualAllowed: Boolean = true): Boolean {
    val rest = address.drop(1)
    return when (address.firstOrNull()?.let(InterfaceId::forIdChar)) {
        InterfaceId.BLUETOOTH -> BLE_ADDRESS.matches(rest)

        InterfaceId.NOP -> rest.isEmpty()

        InterfaceId.TCP ->
            TCP_ADDRESS.matchEntire(rest)?.groupValues?.get(2)?.let {
                it.isEmpty() || it.drop(1).toInt() in 1..MAX_PORT
            } == true

        InterfaceId.WEBSOCKET -> normalizeWebSocketUrl(rest) != null

        InterfaceId.MOCK,
        InterfaceId.REPLAY,
        -> virtualAllowed

        InterfaceId.SERIAL -> rest.isNotBlank()

        null -> false
    }
}
