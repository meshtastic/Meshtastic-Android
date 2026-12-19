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
import kotlin.test.Test
import kotlin.test.assertEquals

class PalmStatusTest {
    @Test
    fun `a connected radio shows its name and charge and the unread total`() {
        assertEquals(
            PalmStatus("Base Camp", PalmLink.CONNECTED, batteryPercent = 87, unreadMessages = 3),
            palmStatus("Base Camp", batteryLevel = 87, ConnectionState.Connected, unreadMessages = 3),
        )
    }

    @Test
    fun `a radio on external power shows no charge`() {
        // Firmware's MAGIC_USB_BATTERY_LEVEL: 101 means powered, not a percentage.
        val status = palmStatus("Base Camp", batteryLevel = 101, ConnectionState.Connected, unreadMessages = 0)

        assertEquals(null, status.batteryPercent)
    }

    @Test
    fun `a disconnected radio keeps its name and drops the stale charge`() {
        assertEquals(
            PalmStatus("Base Camp", PalmLink.DISCONNECTED, batteryPercent = null, unreadMessages = 0),
            palmStatus("Base Camp", batteryLevel = 87, ConnectionState.Disconnected, unreadMessages = null),
        )
    }

    @Test
    fun `a radio with no name yet has none to show`() {
        assertEquals(
            null,
            palmStatus(" ", batteryLevel = null, ConnectionState.Connected, unreadMessages = 1).radioName,
        )
    }
}
