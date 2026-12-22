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
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Room names are the glb names scripts/xr-cinema-build.sh writes; a miss shows a room without its features. */
class CinemaRoomKindTest {

    @Test
    fun `both castle stones are castles`() {
        assertEquals(CinemaRoomKind.CASTLE, cinemaRoomKind("castle_tower-gray"))
        assertEquals(CinemaRoomKind.CASTLE, cinemaRoomKind("castle_tower-pink"))
    }

    @Test
    fun `the cupola is the space station`() {
        assertEquals(CinemaRoomKind.SPACE_STATION, cinemaRoomKind("space_cupola"))
    }

    @Test
    fun `the rooftop and the sky deck are told apart`() {
        assertEquals(CinemaRoomKind.CITY_ROOFTOP, cinemaRoomKind("city_rooftop"))
        assertEquals(CinemaRoomKind.SKY_DECK, cinemaRoomKind("sky_deck"))
    }

    @Test
    fun `a room with no features of its own is plain`() {
        assertEquals(CinemaRoomKind.PLAIN, cinemaRoomKind("sar_tent"))
        assertEquals(CinemaRoomKind.PLAIN, cinemaRoomKind("castle"))
    }

    @Test
    fun `only the castles roll their boards up as apple's castle tower`() {
        assertFalse(cinemaRoomKind("ham_shack").scrollBoards)
        assertTrue(cinemaRoomKind("castle_tower-pink").scrollBoards)
        assertFalse(cinemaRoomKind("lighthouse").scrollBoards)
        assertFalse(cinemaRoomKind("fire_lookout").scrollBoards)
    }
}
