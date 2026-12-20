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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.withContext
import org.meshtastic.feature.map.terrain.cinema.CinemaAnchors
import org.meshtastic.feature.map.terrain.cinema.CinemaBoard
import org.meshtastic.feature.map.terrain.cinema.CinemaBoardPose
import org.meshtastic.feature.map.terrain.spatial.Vec3
import java.io.File
import java.io.IOException

/**
 * Puts the main panel on [room]'s screen anchor, as visionOS's cinema puts its window, and gives back the panel's own
 * pose when the room goes. A room without an anchors file leaves the panel where it is. The table, its controls and the
 * orbiter are the panel's children and move with it, so the panel keeps its size.
 */
@Composable
internal fun MainPanelOnScreen(session: Session, room: CinemaRoom?) {
    LaunchedEffect(session, room) {
        val screen = room?.let { loadAnchors(it) }?.let(::screenPanelPose) ?: return@LaunchedEffect
        val panel = session.scene.mainPanelEntity
        val before = panel.getPose(Space.ACTIVITY)
        val at = screen.position
        val turn = screen.orientation
        panel.setPose(Pose(Vector3(at.x, at.y, at.z), Quaternion(turn.x, turn.y, turn.z, turn.w)), Space.ACTIVITY)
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

/** How far the main panel stands in front of the screen's wall, so the panel and its children stay in the room. */
internal const val SCREEN_WALL_GAP = 0.3f

/** `<room>_anchors.json` beside the room's glb, or null when it is missing or not one a room script writes. */
internal suspend fun loadAnchors(room: CinemaRoom): CinemaAnchors? = withContext(Dispatchers.IO) {
    File(room.geometry.parentFile, "${room.name}$ANCHORS_SUFFIX")
        .takeIf { it.isFile }
        ?.let { file ->
            try {
                file.readText()
            } catch (_: IOException) {
                null
            }
        }
        ?.let(CinemaAnchors::parse)
}

private const val ANCHORS_SUFFIX = "_anchors.json"
