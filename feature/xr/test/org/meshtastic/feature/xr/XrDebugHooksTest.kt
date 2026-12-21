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

import kotlin.test.Test
import kotlin.test.assertEquals

/** The debug launch hook names rooms the way James types them on the desk. */
class XrDebugHooksTest {

    private val rooms = listOf("castle_tower-gray", "castle_tower-pink", "fire_lookout", "space_cupola")

    @Test
    fun `the start of a name picks the first room it begins`() {
        assertEquals(3, debugRoomIndex(rooms, "space"))
    }

    @Test
    fun `a room that is not installed picks none`() {
        assertEquals(NO_ROOM, debugRoomIndex(rooms, "ham_shack"))
    }
}
