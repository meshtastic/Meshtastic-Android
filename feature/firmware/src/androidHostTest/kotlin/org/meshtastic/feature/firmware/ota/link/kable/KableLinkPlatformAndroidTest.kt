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
package org.meshtastic.feature.firmware.ota.link.kable

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * The ATT payload is the MTU less its 3-byte header (Bluetooth Core, ATT), and no attribute value exceeds 512 bytes.
 */
class KableLinkPlatformAndroidTest {
    @Test
    fun `the default 23-byte MTU leaves a 20-byte payload`() {
        assertEquals(20, attPayloadLength(23))
    }

    @Test
    fun `an MTU of 517 is clamped to the 512-byte attribute cap`() {
        assertEquals(512, attPayloadLength(517))
    }

    @Test
    fun `an MTU with no room past the header has no payload length`() {
        assertNull(attPayloadLength(3))
    }
}
