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

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.xr.compose.platform.LocalSession
import androidx.xr.runtime.Session
import kotlinx.coroutines.flow.emptyFlow
import org.meshtastic.core.ui.board.NodeTrackerBoard
import org.meshtastic.core.ui.board.TelemetryBoard
import org.meshtastic.core.ui.board.TraceRouteBoard
import org.meshtastic.core.ui.board.TraceRouteBoardState
import org.meshtastic.core.ui.board.traceRouteBoardState
import org.meshtastic.feature.map.terrain.cinema.CinemaAnchors
import org.meshtastic.feature.map.terrain.cinema.CinemaBoard
import org.meshtastic.feature.map.terrain.cinema.CinemaBoardPose
import org.meshtastic.feature.xr.scene.scenePose

/**
 * The live boards on [room]'s walls while it is the environment, each a panel on its anchor from the room's
 * `<room>_anchors.json`; rooms that hang scrolls take [CinemaBoardBody] on those instead. A trace route stop tapped
 * calls [onNodeClick].
 */
@Composable
internal fun CinemaBoards(room: CinemaRoom?, focusNodeNum: Int?, onNodeClick: ((Int) -> Unit)?) {
    val session = LocalSession.current
    if (session == null || room == null || cinemaRoomKind(room.name) in SCROLL_ROOMS) return
    val anchors by
        produceState<CinemaAnchors?>(null, room) {
            value = null
            value = roomAnchors(room)
        }
    val shown = rememberBoardsShown(focusNodeNum) ?: return
    wallBoardPoses(anchors).forEach { (board, pose) ->
        BoardPanel(session, board, pose) { WallBoardBody(board, shown, onNodeClick) }
    }
}

/** The live body of the board on [anchor], for a room that hangs it its own way; nothing for an anchor with none. */
@Composable
internal fun CinemaBoardBody(anchor: CinemaBoard, focusNodeNum: Int?, onNodeClick: ((Int) -> Unit)?) {
    val board = WallBoard.entries.firstOrNull { it.anchor == anchor } ?: return
    val shown = rememberBoardsShown(focusNodeNum) ?: return
    WallBoardBody(board, shown, onNodeClick)
}

private class BoardsShown(val snapshot: CinemaBoardsSnapshot, val traceRoute: TraceRouteBoardState)

@Composable
private fun rememberBoardsShown(focusNodeNum: Int?): BoardsShown? {
    val feed by CinemaBoardsSource.feed.collectAsStateWithLifecycle()
    val snapshot by
        remember(feed, focusNodeNum) { feed?.boards(focusNodeNum) ?: emptyFlow() }.collectAsStateWithLifecycle(null)
    val shown = snapshot ?: return null
    return remember(shown) {
        BoardsShown(shown, traceRouteBoardState(shown.traceRouteResponses, shown.traceRouteRequests, shown.nodes))
    }
}

@Composable
private fun WallBoardBody(board: WallBoard, shown: BoardsShown, onNodeClick: ((Int) -> Unit)?) {
    val modifier = Modifier.fillMaxSize()
    val data = shown.snapshot
    when (board) {
        WallBoard.Tracker -> NodeTrackerBoard(data.tracker, data.isConnected, modifier)

        WallBoard.TraceRoute ->
            TraceRouteBoard(
                shown.traceRoute,
                data.isConnected,
                modifier,
                onNodeClick = onNodeClick,
                hopMinHeight = XrTargetSize,
            )

        WallBoard.Telemetry -> TelemetryBoard(data.telemetry, data.isConnected, modifier)
    }
}

private val SCROLL_ROOMS = setOf(CinemaRoomKind.HAM_SHACK, CinemaRoomKind.CASTLE)

/** [content] on a panel the size of [pose]'s board, standing on it in the activity space. */
@Composable
private fun BoardPanel(session: Session, board: WallBoard, pose: CinemaBoardPose, content: @Composable () -> Unit) {
    val at = remember(pose) { scenePose(pose.position, pose.orientation) }
    RoomPanel(session, board.name, at, pose.width, pose.height, content = content)
}
