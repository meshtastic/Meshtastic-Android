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

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.xr.runtime.Session
import org.meshtastic.feature.map.terrain.cinema.CinemaBoard
import org.meshtastic.feature.map.terrain.cinema.LookoutSiteKind
import org.meshtastic.feature.xr.di.rememberXrAccessors

/**
 * What the shown [room] adds to the Full Space scene beyond its environment: Earth past the cupola, the real ground
 * past the lookout and lighthouse, the city round the rooftop and sky deck, scrolls on the ham shack's and castles'
 * walls with [boardContent] on them. While any room is shown "View in your space" stands the radio on the stand.
 */
@Composable
internal fun CinemaRoomScene(
    session: Session,
    room: CinemaRoom?,
    inputs: SpatialShellInputs,
    boardContent: @Composable (CinemaBoard) -> Unit = {},
) {
    val stand = rememberXrAccessors().cinemaModelStand
    DisposableEffect(room != null) {
        stand.open.value = room != null
        onDispose { stand.open.value = false }
    }
    room ?: return
    val kind = cinemaRoomKind(room.name)
    val terrain = rememberRoomTerrain(inputs.terrainRegions)
    when (kind) {
        CinemaRoomKind.SPACE_STATION ->
            room.geometry.parentFile?.let { CinemaEarth(session, it, rememberCinemaOrbitSettings()) }

        CinemaRoomKind.FIRE_LOOKOUT -> LookoutRoom(session, LookoutSiteKind.SUMMIT, terrain, inputs.nodes)

        CinemaRoomKind.LIGHTHOUSE -> LookoutRoom(session, LookoutSiteKind.COAST, terrain, inputs.nodes)

        CinemaRoomKind.CITY_ROOFTOP -> RooftopRoom(session, skyDeck = false, terrain)

        CinemaRoomKind.SKY_DECK -> RooftopRoom(session, skyDeck = true, terrain)

        CinemaRoomKind.HAM_SHACK,
        CinemaRoomKind.CASTLE,
        -> CinemaScrollBoards(session, room, boardContent)

        CinemaRoomKind.PLAIN -> Unit
    }
}

/** The shown [room]'s own controls for the Full Space orbiter: the site chooser, Show Rooftop, the orbit. */
@Composable
internal fun CinemaRoomControls(room: CinemaRoom?) {
    when (room?.let { cinemaRoomKind(it.name) }) {
        CinemaRoomKind.FIRE_LOOKOUT,
        CinemaRoomKind.LIGHTHOUSE,
        -> LookoutSiteChooser()

        CinemaRoomKind.CITY_ROOFTOP,
        CinemaRoomKind.SKY_DECK,
        -> RooftopShowButton()

        CinemaRoomKind.SPACE_STATION -> CinemaOrbitControls()

        else -> Unit
    }
}
