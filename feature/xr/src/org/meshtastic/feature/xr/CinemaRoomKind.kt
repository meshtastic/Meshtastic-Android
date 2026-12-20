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

/** What a cinema room brings beyond its glb, chosen from the room's file name. */
internal enum class CinemaRoomKind {
    HAM_SHACK,
    CASTLE,
    FIRE_LOOKOUT,
    LIGHTHOUSE,
    SPACE_STATION,
    CITY_ROOFTOP,
    SKY_DECK,
    PLAIN,
}

/** The kind of the room named [name]: `castle_tower-gray` and `castle_tower-pink` are both castles. */
internal fun cinemaRoomKind(name: String): CinemaRoomKind = when {
    name == "ham_shack" -> CinemaRoomKind.HAM_SHACK
    name.startsWith("castle_tower") -> CinemaRoomKind.CASTLE
    name == "fire_lookout" -> CinemaRoomKind.FIRE_LOOKOUT
    name == "lighthouse" -> CinemaRoomKind.LIGHTHOUSE
    name == "space_cupola" -> CinemaRoomKind.SPACE_STATION
    name == "city_rooftop" -> CinemaRoomKind.CITY_ROOFTOP
    name == "sky_deck" -> CinemaRoomKind.SKY_DECK
    else -> CinemaRoomKind.PLAIN
}

/** Whether a room hangs its boards as roll-up scrolls rather than flat panels. */
internal val CinemaRoomKind.scrollBoards: Boolean
    get() = this == CinemaRoomKind.HAM_SHACK || this == CinemaRoomKind.CASTLE
