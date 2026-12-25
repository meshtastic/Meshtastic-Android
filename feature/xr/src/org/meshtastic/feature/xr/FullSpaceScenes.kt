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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.meshtastic.core.navigation.PanelHost
import org.meshtastic.feature.xr.di.rememberXrAccessors
import org.meshtastic.feature.xr.showcase.ShowcaseScene

/**
 * What stands around the panel in Full Space, one host call per scene. The cinema environment is hosted by
 * [SpatialShell] instead, so its rooms stay loaded in Home Space.
 */
@Composable
internal fun FullSpaceScenes(
    inputs: SpatialShellInputs,
    state: FullSpaceState,
    frame: RoomFrame?,
    handTracking: HandTrackingPermission,
    controls: @Composable () -> Unit,
) {
    val screen = rememberRoomScreen(state.appliedRoom)
    frame?.let { MainPanelOnScreen(it, screen, { panel -> state.screenPanel = panel }, controls) }
    TerrainMapScene(inputs, state)
    if (state.showcaseShown) inputs.showcase?.let { ShowcaseScene(it) { state.showcaseShown = false } }
    val room = state.rooms.getOrNull(state.roomIndex)
    if (frame != null) {
        CinemaBoards(frame, room, state.focus.selectedNodeId?.toInt(), state.focus.show)
        CinemaRoomScene(frame, room, inputs) { board ->
            CinemaBoardBody(board, state.focus.selectedNodeId?.toInt(), state.focus.show)
        }
    }
    inputs.panelContent?.let { panel ->
        val inRoom = frame?.takeIf { screen != null }
        if (inRoom != null) {
            RoomDockedPanels(PanelHost.docked, inRoom, screen?.pose, panel)
        } else {
            DockedPanelRow(PanelHost.docked, panel)
        }
    }
    MessageCue(inputs.unreadMessages, inputs.ioDispatcher) { state.table }
    FullSpacePalmCard(handTracking, onLeaveRoom = room?.let { { state.roomIndex = NO_ROOM } })
}

/** The terrain table in front of the panel while the map is shown, on made-up nodes when a debug switch asks. */
@Composable
private fun TerrainMapScene(inputs: SpatialShellInputs, state: FullSpaceState) {
    val rooftopFeed = rememberXrAccessors().rooftopFeed
    val rooftop by rooftopFeed.focus.collectAsStateWithLifecycle()
    LaunchedEffect(rooftop) { if (rooftop != null) state.mapShown = true }
    if (!state.mapShown) return
    val made = if (state.openAtLaunch) debugNodes() else null
    SpatialTerrainMap(
        made ?: inputs.nodes,
        inputs.waypoints,
        inputs.imagery,
        inputs.buildings,
        if (made === CITY) CITY_ROUTE else inputs.route,
        inputs.contourUnits,
        inputs.buildDispatcher,
        inputs.terrainRegions,
        focusNodeId = state.focus.nodeId,
        onFocus = state.focus::clear,
        onTable = { state.table = it },
        // Made-up nodes have no reports.
        meshLinks = if (made == null) inputs.meshLinks else emptyList(),
        cards = if (made == null) inputs.cards else null,
        focusPoint = rooftop,
        onFocusPoint = { rooftopFeed.focus.value = null },
        host = state.screenPanel,
        // Chosen is not enough: a room that failed to load leaves the table in passthrough.
        station =
        state.room.takeIf { it == state.appliedRoom }?.let { cinemaRoomKind(it.name) } ==
            CinemaRoomKind.SPACE_STATION,
        frequencyMHz = inputs.frequencyMHz,
    )
}
