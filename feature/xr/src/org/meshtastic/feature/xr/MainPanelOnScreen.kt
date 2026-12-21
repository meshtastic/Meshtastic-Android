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
import androidx.xr.runtime.Session
import androidx.xr.runtime.math.FloatSize2d
import androidx.xr.runtime.math.Pose
import androidx.xr.scenecore.Space
import androidx.xr.scenecore.scene
import co.touchlab.kermit.Logger
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.meshtastic.core.common.util.ioDispatcher
import org.meshtastic.feature.map.terrain.cinema.CinemaAnchors
import org.meshtastic.feature.map.terrain.cinema.CinemaBoard
import org.meshtastic.feature.map.terrain.cinema.CinemaBoardPose
import org.meshtastic.feature.map.terrain.spatial.Vec3
import org.meshtastic.feature.map.terrain.spatial.dot
import org.meshtastic.feature.map.terrain.spatial.minus
import org.meshtastic.feature.map.terrain.spatial.plus
import org.meshtastic.feature.map.terrain.spatial.times
import org.meshtastic.feature.xr.scene.scenePose
import org.meshtastic.feature.xr.scene.toVec3
import org.meshtastic.feature.xr.scene.toVector3
import kotlin.math.sqrt

/**
 * Puts the main panel on the shown [room]'s screen anchor, as visionOS's cinema puts its window, and gives back the
 * panel's own pose when the room goes. In a room without a screen anchor, or one whose seat is not clear, the panel is
 * brought within [PANEL_NEAREST] to [PANEL_FARTHEST] of the seat so the room never hides it. On a screen the panel
 * takes the anchor's size in meters, not an entity scale, so its children (table, controls, orbiter) keep theirs.
 */
@Composable
internal fun MainPanelOnScreen(session: Session, room: CinemaRoom?) {
    val env by rememberRoomFrame(session, room)
    LaunchedEffect(session, room, env) {
        val shown = room ?: return@LaunchedEffect
        val panel = session.scene.mainPanelEntity
        val before = panel.getPose(Space.ACTIVITY)
        val screen = roomAnchors(shown)?.let(::screenPanelPose)?.takeUnless { seatBlocked(shown) }
        val placed =
            if (screen != null) {
                roomToActivity(env, RigidPose(screen.position, screen.orientation)).let {
                    scenePose(it.position, it.rotation)
                }
            } else {
                Pose(clampedInRoom(env, before.translation.toVec3()).toVector3(), before.rotation)
            }
        val size = panel.size
        // b/489427007: a resize can snap the main panel to the activity space's origin, so the pose goes on after it.
        screen?.let { panel.size = FloatSize2d(it.width, it.height) }
        panel.setPose(placed, Space.ACTIVITY)
        roomLog.i { "Main panel in cinema room ${shown.name} at $placed in the activity space, ${panel.size} m" }
        try {
            awaitCancellation()
        } finally {
            if (!panel.isDisposed) {
                panel.size = size
                panel.setPose(before, Space.ACTIVITY)
            }
        }
    }
}

/**
 * The screen anchor's panel [SCREEN_WALL_GAP] out from the wall toward the seat, slid along the ray from the seated eye
 * and shrunk with it so it covers the anchor from the seat as apple's screen does on the wall; null without a screen.
 */
internal fun screenPanelPose(anchors: CinemaAnchors): CinemaBoardPose? {
    val anchor = anchors.board(CinemaBoard.Screen) ?: return null
    val eye = Vec3(0f, anchors.eyeHeight, 0f)
    val wall = anchor.center + eye
    val depth = (eye - wall).dot(anchor.normal)
    val k = if (depth > SCREEN_WALL_GAP) (depth - SCREEN_WALL_GAP) / depth else 1f
    return CinemaBoardPose(eye + (wall - eye) * k, anchor.orientation, anchor.width * k, anchor.height * k)
}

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

/** How far the main panel stands in front of the screen's wall, so the panel and its children stay in the room. */
internal const val SCREEN_WALL_GAP = 0.3f
