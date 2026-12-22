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

import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.xr.scenecore.Entity
import androidx.xr.scenecore.PanelEntity
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.xr_cinema_leave
import org.meshtastic.core.resources.xr_showcase_title
import org.meshtastic.core.ui.icon.Memory
import org.meshtastic.core.ui.icon.MeshtasticIcons

/** Full Space: the orbiter below the main panel, then the scenes around it. */
@Composable
internal fun SpatialFullSpace(
    inputs: SpatialShellInputs,
    state: FullSpaceState,
    frame: RoomFrame?,
    app: @Composable () -> Unit,
) {
    val handTracking = rememberHandTrackingPermission()
    XrDebugFullSpace(state)
    val controls: @Composable () -> Unit = {
        FullSpaceControls(onToggleMap = { state.mapShown = !state.mapShown }) {
            OpenMapPanelButton()
            CinemaButton { state.pickerShown = true }
            CinemaRoomControls(state.rooms.getOrNull(state.roomIndex))
            if (state.rooms.getOrNull(state.roomIndex) != null) LeaveRoomButton { state.roomIndex = NO_ROOM }
            if (inputs.showcase != null) ShowcaseButton { state.showcaseShown = !state.showcaseShown }
            PassthroughButton(showcaseOpen = state.showcaseShown)
            HandTrackingNotice(handTracking)
        }
    }
    // On a cinema screen the strip under it carries the controls; the main panel and its orbiter are off.
    if (state.screenPanel == null) FullSpaceOrbiter(controls)
    FullSpaceScenes(inputs, state, frame, handTracking, app, controls)
    if (state.pickerShown) CinemaRoomPicker(state) { state.pickerShown = false }
}

/** The shell's Full Space state: whether the map is up, the cinema room, and the table the map put in the scene. */
@Stable
internal class FullSpaceState(
    val openAtLaunch: Boolean,
    val focus: NodeFocus,
    val installed: InstalledRooms,
    mapShown: MutableState<Boolean>,
    roomName: MutableState<String?>,
) {
    var mapShown by mapShown
    private var roomName by roomName

    val rooms: List<CinemaRoom>
        get() = installed.rooms

    /** The chosen room's place in [rooms], kept by name: a download or a delete moves the others around it. */
    var roomIndex: Int
        get() = rooms.indexOfFirst { it.name == roomName }
        set(value) {
            roomName = rooms.getOrNull(value)?.name
        }

    /** The chosen cinema room; null for the system's environment. */
    val room: CinemaRoom?
        get() = rooms.getOrNull(roomIndex)

    var pickerShown by mutableStateOf(false)
    var table by mutableStateOf<Entity?>(null)
    var showcaseShown by mutableStateOf(false)

    /** The cinema room the environment actually shows, its geometry and lighting loaded; null for the system's. */
    var appliedRoom by mutableStateOf<CinemaRoom?>(null)

    /** The cinema screen panel holding the app while a room with a screen is up; null while the main panel does. */
    var screenPanel by mutableStateOf<PanelEntity?>(null)
}

/** Opens or closes the Showcase. */
@Composable
private fun ShowcaseButton(onClick: () -> Unit) {
    FilledTonalIconButton(onClick = onClick, modifier = Modifier.size(XrTargetSize)) {
        Icon(MeshtasticIcons.Memory, contentDescription = stringResource(Res.string.xr_showcase_title))
    }
}

/** Back to the system environment from a cinema room, without the palm card's hand tracking. */
@Composable
private fun LeaveRoomButton(onClick: () -> Unit) {
    FilledTonalButton(onClick = onClick, modifier = Modifier.heightIn(min = XrTargetSize)) {
        Text(stringResource(Res.string.xr_cinema_leave))
    }
}
