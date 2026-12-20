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
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.xr.scenecore.Entity

/** Full Space: the orbiter below the main panel, then the scenes around it. */
@Composable
internal fun SpatialFullSpace(inputs: SpatialShellInputs, state: FullSpaceState) {
    FullSpaceOrbiter(onToggleMap = { state.mapShown = !state.mapShown }) {
        OpenMapPanelButton()
        if (state.rooms.isNotEmpty()) CinemaButton(state.rooms.size, state.roomIndex) { state.roomIndex = it }
        PassthroughButton()
    }
    FullSpaceScenes(inputs, state)
}

/** The shell's Full Space state: whether the map is up, the cinema room, and the table the map put in the scene. */
@Stable
internal class FullSpaceState(
    val openAtLaunch: Boolean,
    val focus: NodeFocus,
    val rooms: List<CinemaRoom>,
    mapShown: MutableState<Boolean>,
    roomIndex: MutableState<Int>,
) {
    var mapShown by mapShown
    var roomIndex by roomIndex
    var table by mutableStateOf<Entity?>(null)
}
