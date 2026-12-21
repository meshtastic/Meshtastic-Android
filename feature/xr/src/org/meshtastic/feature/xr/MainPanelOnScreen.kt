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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.xr.runtime.Session
import androidx.xr.runtime.math.Pose
import androidx.xr.scenecore.Space
import androidx.xr.scenecore.scene
import co.touchlab.kermit.Logger
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.meshtastic.core.common.util.ioDispatcher
import org.meshtastic.feature.map.terrain.cinema.CinemaAnchors
import org.meshtastic.feature.map.terrain.cinema.CinemaBoard
import org.meshtastic.feature.map.terrain.cinema.CinemaBoardPose
import org.meshtastic.feature.xr.scene.mainExecutor
import org.meshtastic.feature.xr.scene.scenePose
import org.meshtastic.feature.xr.scene.toVec3
import org.meshtastic.feature.xr.scene.toVector3
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Puts the main panel on the shown [room]'s screen anchor, as visionOS's cinema fits its screen to the front wall, and
 * gives back the panel's own pose and scale when the room goes. A uniform scale fits the panel's own size inside the
 * anchor, as apple scales its fixed-size screen. In a room without a screen anchor, or one whose seat is not clear, the
 * panel is brought within [PANEL_NEAREST] to [PANEL_FARTHEST] of the seat so the room never hides it. While a room is
 * shown the system's recenter re-seats the room frame under the head instead of moving the panel to its recommended
 * pose and scale.
 */
@Composable
internal fun MainPanelOnScreen(session: Session, room: CinemaRoom?) {
    val spaceChanges = remember(session) { mutableIntStateOf(0) }
    val debugRecenters by XrDebugHooks.recenters.collectAsState()
    val env = rememberRoomFrame(session, room, spaceChanges.intValue + debugRecenters)
    LaunchedEffect(session, room) {
        val shown = room ?: return@LaunchedEffect
        val scene = session.scene
        val panel = scene.mainPanelEntity
        val saved = Triple(panel.getPose(Space.ACTIVITY), panel.getScale(Space.ACTIVITY), panel.size)
        var recommendedScale: Float? = null
        scene.setSpaceChangedListener(mainExecutor) { event ->
            recommendedScale = event.recommendedScale
            spaceChanges.intValue++
        }
        try {
            val screen = roomAnchors(shown)?.let(::screenPanelPose)?.takeUnless { seatBlocked(shown) }
            // Never resized: resizing the main panel recreates the activity, so it is scaled to fit.
            val fit = screen?.let { screenFit(it.width, it.height, saved.third.width, saved.third.height) }
            snapshotFlow { env.value }
                .collect { frame ->
                    if (screen != null && fit != null) {
                        panel.setScale(fit, Space.ACTIVITY)
                        val inRoom = scenePose(screen.position, screen.orientation)
                        panel.setPose(roomFrame(session).transformPoseTo(inRoom, scene.activitySpace), Space.ACTIVITY)
                        logOnScreen(session, screen, fit)
                    } else {
                        val near = clampedInRoom(frame, saved.first.translation.toVec3()).toVector3()
                        panel.setPose(Pose(near, saved.first.rotation), Space.ACTIVITY)
                    }
                }
        } finally {
            scene.clearSpaceChangedListener()
            if (!panel.isDisposed) {
                panel.setScale(recommendedScale ?: saved.second, Space.ACTIVITY)
                panel.setPose(saved.first, Space.ACTIVITY)
            }
        }
    }
}

/** The uniform scale that fits a [panelWidth] by [panelHeight] panel inside a [width] by [height] anchor. */
internal fun screenFit(width: Float, height: Float, panelWidth: Float, panelHeight: Float): Float =
    min(width / panelWidth, height / panelHeight)

private suspend fun logOnScreen(session: Session, screen: CinemaBoardPose, fit: Float) {
    withFrameNanos {}
    val panel = session.scene.mainPanelEntity
    val landed = session.scene.activitySpace.transformPoseTo(panel.getPose(Space.ACTIVITY), roomFrame(session))
    roomLog.i {
        "Main panel on the screen: wanted ${screen.position} at scale $fit, now ${landed.translation} at scale " +
            "${panel.getScale(Space.ACTIVITY)} in the room frame"
    }
}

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

/**
 * Whether [room]'s `clearance` in its anchors file says something stands within the seat's clearance (above 0.9 m
 * within 1.5 m, or anything within 1 m). Such a room still opens, with the panel pulled in front of the seat.
 */
private suspend fun seatBlocked(room: CinemaRoom): Boolean {
    val text = withContext(ioDispatcher) { readOrNull(CinemaRoomFiles.anchors(room)) } ?: return false
    val clear = runCatching { JSONObject(text).optJSONObject(CLEARANCE)?.optBoolean(CLEAR, true) }.getOrNull()
    if (clear == false) Logger.w { "Cinema room ${room.name} has something within the seat's clearance" }
    return clear == false
}

/** The nearest and farthest the panel stands from the seat in a room that does not place it. */
internal const val PANEL_NEAREST = 1.2f
internal const val PANEL_FARTHEST = 1.5f
private const val MIN_BEARING = 0.01f
private const val CLEARANCE = "clearance"
private const val CLEAR = "clear"
