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

import org.meshtastic.feature.map.terrain.cinema.CinemaAnchors
import org.meshtastic.feature.map.terrain.cinema.CinemaBoard
import org.meshtastic.feature.map.terrain.cinema.CinemaBoardPose

/** A live board and the room board it is drawn on: the tracker takes the roster's, telemetry the status board's. */
internal enum class WallBoard(val anchor: CinemaBoard) {
    Tracker(CinemaBoard.TeamStatus),
    TraceRoute(CinemaBoard.TraceRoute),
    Telemetry(CinemaBoard.NodeStatus),
}

/** Where each live board goes in a room with [anchors]; a board whose anchor the room lacks is left out. */
internal fun wallBoardPoses(anchors: CinemaAnchors?): Map<WallBoard, CinemaBoardPose> = anchors
    ?.let { room ->
        WallBoard.entries.mapNotNull { board -> room.pose(board.anchor)?.let { board to it } }.toMap()
    }
    .orEmpty()
