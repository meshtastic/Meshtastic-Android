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
package org.meshtastic.feature.xr.showcase

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.xr.compose.platform.LocalSession
import androidx.xr.runtime.Session
import androidx.xr.runtime.math.IntSize2d
import androidx.xr.runtime.math.Pose
import androidx.xr.runtime.math.Vector3
import androidx.xr.scenecore.SpatialCapability
import androidx.xr.scenecore.scene
import org.meshtastic.core.model.DeviceHardware
import org.meshtastic.core.model.DeviceLink
import org.meshtastic.core.ui.showcase.ShowcaseModelCardState
import org.meshtastic.core.ui.showcase.ShowcasePose
import org.meshtastic.core.ui.showcase.ShowcaseRoomGeometry
import org.meshtastic.core.ui.showcase.ShowcaseVec3
import org.meshtastic.feature.map.terrain.spatial.SpatialNodeSnapshot
import org.meshtastic.feature.xr.di.rememberXrAccessors
import org.meshtastic.feature.xr.passthroughOpacity
import org.meshtastic.feature.xr.rememberSceneUnderstandingGrant
import kotlin.math.PI

/** What the Showcase draws from and how it reaches the rest of the app. */
@Immutable
data class ShowcaseSource(
    val nodes: List<SpatialNodeSnapshot>,
    /** The app's whole hardware list. */
    val hardware: suspend () -> List<DeviceHardware>,
    /** Whether the flasher has a model for a file name such as `rak4631.glb`. */
    val hasModel: suspend (String) -> Boolean,
    /** That model's bytes, null when it could not be fetched. */
    val model: suspend (String) -> ByteArray?,
    /** Every msh.to link; [regionCode] is the user's, which filters them. */
    val links: List<DeviceLink>,
    val regionCode: String,
    /** Chirpy's model. */
    val chirpy: suspend () -> ByteArray?,
    /** Shows the node's detail screen in the main panel. */
    val openNode: (Long) -> Unit,
)

/** What the viewer has chosen in the Showcase. */
@Stable
internal class ShowcaseChoices {
    var attempt by mutableIntStateOf(0)
    var seated by mutableStateOf(true)
    var appShown by mutableStateOf(true)
    var dim by mutableFloatStateOf(0f)
    var page by mutableIntStateOf(0)
    var node by mutableStateOf<Long?>(null)
    var model by mutableStateOf<ShowcaseModelCardState?>(null)

    fun closeCards() {
        node = null
        model = null
    }
}

/**
 * The Hardware Showcase: the makers' radios standing on the user's desk and the node rack on their wall, or in a room
 * built here for whatever no surface was found for, or all of it when the permission is refused. [onClose] leaves it.
 */
@Composable
fun ShowcaseScene(source: ShowcaseSource, onClose: () -> Unit) {
    val session = LocalSession.current ?: return
    val grant = rememberSceneUnderstandingGrant(settingsFallback = true)
    val choices = remember { ShowcaseChoices() }
    val room = rememberShowcaseRoom(session, grant, choices.attempt) ?: return
    LaunchedEffect(room, choices.seated) {
        val back = if (choices.seated || room.onRealSurfaces) 0f else -STANDING_SETBACK
        room.root.setPose(Pose(Vector3(0f, -ShowcaseRoomGeometry.SEATED_EYE.y, back)))
    }
    ShowcaseWindowAndLight(session, room, choices)
    val rack = rememberShowcaseRack(room, source.nodes)
    ShowcaseRackPanel(session, room, rack, choices, source.nodes)
    ShowcaseModels(session, room, source) {
        choices.node = null
        choices.model = it
    }
    ShowcaseChirpy(session, room, source)
    ShowcasePanel(session, room.root, "showcase plaque", PLAQUE_POSE, PLAQUE_SIZE) { ShowcasePlaque() }
    val canDim = SpatialCapability.PASSTHROUGH_CONTROL in session.scene.spatialCapabilities
    val model = controlsModel(room, rack, choices, source.nodes, canDim)
    val actions =
        ShowcaseControlsActions(
            onPage = { choices.page = it.coerceIn(0, rack.layout.rackPageCount - 1) },
            onSeated = { choices.seated = it },
            onAppShown = { choices.appShown = it },
            onDim = { choices.dim = it },
            onAskSurfaces = { choices.attempt++ },
            onOpenNode = {
                choices.appShown = true
                source.openNode(it)
            },
            onCloseCards = choices::closeCards,
            onLeave = onClose,
        )
    ShowcasePanel(session, room.root, "showcase controls", controlsPose(), CONTROLS_SIZE) {
        ShowcaseControls(model, actions)
    }
}

/** Hides or shows the app's main panel and dims passthrough; leaving restores the panel and the orbiter's step. */
@Composable
private fun ShowcaseWindowAndLight(session: Session, room: ShowcaseRoom, choices: ShowcaseChoices) {
    val passthrough = rememberXrAccessors().passthroughStep.step
    LaunchedEffect(room.onRealSurfaces) { choices.dim = if (room.onRealSurfaces) 0f else 1f }
    DisposableEffect(session, choices.appShown) {
        val panel = session.scene.mainPanelEntity
        panel.setEnabled(choices.appShown)
        onDispose { if (!panel.isDisposed) panel.setEnabled(true) }
    }
    DisposableEffect(session, choices.dim) {
        val environment = session.scene.spatialEnvironment
        if (SpatialCapability.PASSTHROUGH_CONTROL in session.scene.spatialCapabilities) {
            environment.preferredPassthroughOpacity = 1f - choices.dim
        }
        onDispose { environment.preferredPassthroughOpacity = passthroughOpacity(passthrough.value) }
    }
}

private fun controlsModel(
    room: ShowcaseRoom,
    rack: ShowcaseRack,
    choices: ShowcaseChoices,
    nodes: List<SpatialNodeSnapshot>,
    canDim: Boolean,
): ShowcaseControlsModel {
    val layout = rack.layout
    val picked = choices.node?.let { id -> nodes.firstOrNull { it.id == id } }
    return ShowcaseControlsModel(
        radios = nodes.size,
        notShown = layout.overflow + (nodes.size - ShowcaseNodeOrder.LIMIT).coerceAtLeast(0),
        page = choices.page.coerceIn(0, layout.rackPageCount - 1),
        pageCount = layout.rackPageCount,
        seated = choices.seated.takeUnless { room.onRealSurfaces },
        appShown = choices.appShown,
        dim = choices.dim.takeIf { canDim },
        surfacesDenied = room.surfacesDenied,
        node = picked?.let { ShowcaseNodeCard(it.id, it.shortName, layout.isOnline(it.id.toInt())) },
        model = choices.model,
    )
}

// Centered 1.75 m out and a little below the seated eye, inside the central band, turned to the seat.
private fun controlsPose(): ShowcasePose {
    val eye = ShowcaseRoomGeometry.SEATED_EYE
    val at = ShowcaseVec3(CONTROLS_X, eye.y - CONTROLS_DROP, -CONTROLS_DEPTH)
    val yaw = ShowcaseSurfaces.yawToward(eye.x - at.x, eye.z - at.z)
    return ShowcasePose(at, ShowcaseSurfaces.yawRotation(yaw))
}

private const val STANDING_SETBACK = 0.25f
private const val CONTROLS_X = 0.5f
private const val CONTROLS_DROP = 0.15f
private const val CONTROLS_DEPTH = 1.68f
private val CONTROLS_SIZE = ShowcasePanelSize(IntSize2d(1000, 1300), widthMeters = 0.5f)
private val PLAQUE_SIZE = ShowcasePanelSize(IntSize2d(720, 400), widthMeters = 0.36f)

// On the room's right wall, facing across it.
private val PLAQUE_POSE =
    ShowcasePose(
        ShowcaseVec3(ShowcaseRoomGeometry.WIDTH / 2 - 0.01f, 1.3f, -0.55f),
        ShowcaseSurfaces.yawRotation(-(PI / 2).toFloat()),
    )
