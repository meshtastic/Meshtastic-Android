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
package org.meshtastic.feature.connections

import org.meshtastic.core.model.isLinkableAddress
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CanonicalDeviceAddressTest {
    @Test
    fun `a pathless WebSocket link connects to the firmware endpoint`() {
        assertTrue(isLinkableAddress("wws://[fe80::1]:80"))
        assertEquals("wws://[fe80::1]/api/v1/ws", canonicalDeviceAddress("wws://[fe80::1]:80"))
        assertEquals("wws://node.local/api/v1/ws", canonicalDeviceAddress("wws://Node.local:80/api/v1/ws"))
        assertEquals("wws://host/api/v1/ws", canonicalDeviceAddress("wWS://host"))
        assertEquals("t192.168.1.20", canonicalDeviceAddress("t192.168.1.20"))
    }
}
