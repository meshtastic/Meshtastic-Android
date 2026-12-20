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
import androidx.xr.runtime.Session
import androidx.xr.runtime.math.Pose
import androidx.xr.runtime.math.Quaternion
import androidx.xr.runtime.math.Vector3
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
import kotlin.math.sqrt

/**
 * Puts the main panel on the shown [room]'s screen anchor, as visionOS's cinema puts its window, and gives back the
 * panel's own pose when the room goes. In a room without a screen anchor, or one whose seat is not clear, the panel is
 * brought within [PANEL_NEAREST] to [PANEL_FARTHEST] of the seat so the room never hides it. The table, its controls
 * and the orbiter are the panel's children and move with it, so the panel keeps its size.
 */
@Composable
internal fun MainPanelOnScreen(session: Session, room: CinemaRoom?) {
    LaunchedEffect(session, room) {
        val shown = room ?: return@LaunchedEffect
        val panel = session.scene.mainPanelEntity
        val before = panel.getPose(Space.ACTIVITY)
        val screen = roomAnchors(shown)?.let(::screenPanelPose)?.takeUnless { seatBlocked(shown) }
        if (screen != null) {
            val at = screen.position
            val turn = screen.orientation
            panel.setPose(Pose(Vector3(at.x, at.y, at.z), Quaternion(turn.x, turn.y, turn.z, turn.w)), Space.ACTIVITY)
        } else {
            val (x, z) = clampedInFront(before.translation.x, before.translation.z)
            panel.setPose(Pose(Vector3(x, before.translation.y, z), before.rotation), Space.ACTIVITY)
        }
        try {
            awaitCancellation()
        } finally {
            if (!panel.isDisposed) panel.setPose(before, Space.ACTIVITY)
        }
    }
}

/** The screen anchor's pose brought [SCREEN_WALL_GAP] out from the wall toward the seat, or null without a screen. */
internal fun screenPanelPose(anchors: CinemaAnchors): CinemaBoardPose? {
    val pose = anchors.pose(CinemaBoard.Screen)
    val front = anchors.board(CinemaBoard.Screen)?.normal
    val out = SCREEN_WALL_GAP - CinemaAnchors.BOARD_CLEARANCE
    return if (pose == null || front == null) {
        null
    } else {
        val p = pose.position
        pose.copy(position = Vec3(p.x + front.x * out, p.y + front.y * out, p.z + front.z * out))
    }
}

/**
 * The panel's floor position [x], [z] from the seat at the activity space's origin, moved along its bearing to between
 * [PANEL_NEAREST] and [PANEL_FARTHEST] away; straight ahead when it is on the seat.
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
