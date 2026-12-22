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
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalDensity
import androidx.xr.runtime.math.IntSize2d
import androidx.xr.runtime.math.Pose
import androidx.xr.scenecore.PanelEntity
import androidx.xr.scenecore.Space
import androidx.xr.scenecore.scene
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.meshtastic.feature.map.terrain.cinema.CinemaAnchors
import org.meshtastic.feature.map.terrain.cinema.CinemaBoard
import org.meshtastic.feature.map.terrain.cinema.CinemaBoardPose
import org.meshtastic.feature.xr.scene.scenePose
import org.meshtastic.feature.xr.scene.toVec3
import org.meshtastic.feature.xr.scene.toVector3
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Puts the shown room's [screen] up as apple's cinema does: the main panel on the screen anchor, [controls] on a strip
 * under it. In a room without a screen anchor the main panel is brought within [PANEL_NEAREST] to [PANEL_FARTHEST] of
 * the seat so the room never hides it. While a room is shown the system's recenter re-seats the room frame under the
 * head.
 */
@Composable
internal fun MainPanelOnScreen(
    frame: RoomFrame,
    screen: RoomScreen?,
    onPanel: (WallScreen?) -> Unit,
    controls: @Composable () -> Unit,
) {
    val room = screen?.room ?: return
    val onWall = screen.pose
    if (onWall != null) {
        MainPanelOnWall(frame, onWall, onPanel)
        ScreenControls(frame, onWall, controls)
    } else {
        MainPanelInFront(frame, room)
    }
}

/** [room]'s screen anchor, or null for a room without one. */
internal data class RoomScreen(val room: CinemaRoom, val pose: CinemaBoardPose?)

/** The [RoomScreen] of [room] once its anchors are read; null with no room and while they are being read. */
@Composable
internal fun rememberRoomScreen(room: CinemaRoom?): RoomScreen? {
    val read by
        produceState<RoomScreen?>(null, room) {
            value = room?.let { shown -> RoomScreen(shown, roomAnchors(shown)?.let(::screenPanelPose)) }
        }
    return read?.takeIf { it.room == room }
}

/**
 * The main panel on [screen]: [SCREEN_DESIGN_WIDTH_DP] wide with the anchor's aspect, uniformly scaled onto it. The app
 * stays in the activity's own window, which its dialogs and sheets open over.
 */
@Composable
private fun MainPanelOnWall(frame: RoomFrame, screen: CinemaBoardPose, onPanel: (WallScreen?) -> Unit) {
    val told by rememberUpdatedState(onPanel)
    val density = LocalDensity.current.density
    LaunchedEffect(frame, screen) {
        val panel = frame.session.scene.mainPanelEntity
        // The last room puts the panel back before this one reads what to put back.
        wallTurn.withLock {
            val pose = panel.getPose(Space.ACTIVITY)
            val scale = panel.getScale(Space.ACTIVITY)
            val size = panel.sizeInPixels
            try {
                val (widthDp, heightDp) = screenDesignSize(screen.width, screen.height)
                panel.resizeTo(pixels(widthDp, heightDp, density))
                val fit = screenFit(screen.width, screen.height, panel.size.width, panel.size.height)
                panel.hang(frame.pose.value, screen, fit)
                roomLog.i { "Screen panel up: $widthDp x $heightDp dp at scale $fit" }
                told(WallScreen(panel))
                snapshotFlow { frame.pose.value }.collect { panel.hang(it, screen, fit) }
            } finally {
                withContext(NonCancellable) {
                    if (!panel.isDisposed) {
                        panel.setPose(pose, Space.ACTIVITY)
                        panel.setScale(scale, Space.ACTIVITY)
                        panel.resizeTo(size)
                    }
                    told(null)
                }
            }
        }
    }
}

private fun PanelEntity.hang(room: RigidPose, screen: CinemaBoardPose, fit: Float) {
    val at = roomToActivity(room, RigidPose(screen.position, screen.orientation))
    setPose(scenePose(at.position, at.rotation), Space.ACTIVITY)
    setScale(fit, Space.ACTIVITY)
}

/** Resizes the panel and waits for its size in meters to follow, which takes the system a few frames. */
private suspend fun PanelEntity.resizeTo(pixels: IntSize2d) {
    val metersPerPixel = size.width / sizeInPixels.width
    val width = metersPerPixel * pixels.width
    val height = metersPerPixel * pixels.height
    sizeInPixels = pixels
    withTimeoutOrNull(RESIZE_MILLIS) {
        while (abs(size.width - width) > RESIZE_SLACK || abs(size.height - height) > RESIZE_SLACK) {
            delay(RESIZE_POLL_MILLIS)
        }
    }
}

/** The main panel up on one room's screen; a new one for each room, so what stands by it is placed again. */
internal class WallScreen(val panel: PanelEntity)

/** The main panel kept between [PANEL_NEAREST] and [PANEL_FARTHEST] of the seat while [room] is up, then put back. */
@Composable
private fun MainPanelInFront(frame: RoomFrame, room: CinemaRoom) {
    LaunchedEffect(frame, room) {
        val panel = frame.session.scene.mainPanelEntity
        val saved = panel.getPose(Space.ACTIVITY)
        try {
            snapshotFlow { frame.pose.value }
                .collect { frame ->
                    val near = clampedInRoom(frame, saved.translation.toVec3()).toVector3()
                    panel.setPose(Pose(near, saved.rotation), Space.ACTIVITY)
                }
        } finally {
            if (!panel.isDisposed) panel.setPose(saved, Space.ACTIVITY)
        }
    }
}

/** The uniform scale that fits a [panelWidth] by [panelHeight] panel inside a [width] by [height] anchor. */
internal fun screenFit(width: Float, height: Float, panelWidth: Float, panelHeight: Float): Float =
    min(width / panelWidth, height / panelHeight)

/**
 * The screen anchor's panel: on the anchor, its size in meters, as apple's cinema fits its screen to the front wall's
 * anchor. Apple pushes a board out onto its backdrop's sphere; a room here is real geometry, so it stays on the wall.
 */
internal fun screenPanelPose(anchors: CinemaAnchors): CinemaBoardPose? = anchors.pose(CinemaBoard.Screen)

/**
 * The panel's floor position [x], [z] in the room frame, from the seat at its origin, moved along its bearing to
 * between [PANEL_NEAREST] and [PANEL_FARTHEST] away; straight ahead when it is on the seat.
 */
internal fun clampedInFront(x: Float, z: Float): Pair<Float, Float> {
    val distance = sqrt(x * x + z * z)
    if (distance < MIN_BEARING) return 0f to -PANEL_NEAREST
    val kept = distance.coerceIn(PANEL_NEAREST, PANEL_FARTHEST)
    return x * kept / distance to z * kept / distance
}

/** The nearest and farthest the panel stands from the seat in a room that does not place it. */
internal const val PANEL_NEAREST = 1.2f
internal const val PANEL_FARTHEST = 1.5f
private val wallTurn = Mutex()
private const val RESIZE_MILLIS = 1000L
private const val RESIZE_POLL_MILLIS = 16L
private const val RESIZE_SLACK = 0.01f
private const val MIN_BEARING = 0.01f
