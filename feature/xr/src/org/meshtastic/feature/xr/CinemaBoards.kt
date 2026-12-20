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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCompositionContext
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.compose.LocalSavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import androidx.xr.compose.platform.LocalSession
import androidx.xr.runtime.Session
import androidx.xr.runtime.math.IntSize2d
import androidx.xr.runtime.math.Pose
import androidx.xr.runtime.math.Quaternion
import androidx.xr.runtime.math.Vector3
import androidx.xr.scenecore.PanelEntity
import androidx.xr.scenecore.scene
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.withContext
import org.meshtastic.feature.map.terrain.cinema.CinemaAnchors
import org.meshtastic.feature.map.terrain.cinema.CinemaBoard
import org.meshtastic.feature.map.terrain.cinema.CinemaBoardPose
import org.meshtastic.feature.xr.boards.NodeTrackerBoard
import org.meshtastic.feature.xr.boards.TelemetryBoard
import org.meshtastic.feature.xr.boards.TraceRouteBoard
import org.meshtastic.feature.xr.boards.TraceRouteBoardState
import org.meshtastic.feature.xr.boards.traceRouteBoardState
import java.io.File
import kotlin.math.roundToInt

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
            value = loadAnchors(room)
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
    val feed by CinemaBoardsSource.feed.collectAsState()
    val snapshot by remember(feed, focusNodeNum) { feed?.boards(focusNodeNum) ?: emptyFlow() }.collectAsState(null)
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
        WallBoard.TraceRoute -> TraceRouteBoard(shown.traceRoute, data.isConnected, modifier, onNodeClick)
        WallBoard.Telemetry -> TelemetryBoard(data.telemetry, data.isConnected, modifier)
    }
}

private val SCROLL_ROOMS = setOf(CinemaRoomKind.HAM_SHACK, CinemaRoomKind.CASTLE)

private suspend fun loadAnchors(room: CinemaRoom): CinemaAnchors? = withContext(Dispatchers.IO) {
    File(room.geometry.parentFile, "${room.name}$ANCHORS_SUFFIX")
        .takeIf { it.isFile }
        ?.readText()
        ?.let(CinemaAnchors::parse)
}

/** [content] on a panel the size of [pose]'s board, standing on it in the activity space. */
@Composable
private fun BoardPanel(session: Session, board: WallBoard, pose: CinemaBoardPose, content: @Composable () -> Unit) {
    val context = LocalContext.current
    val composition = rememberCompositionContext()
    // A view outside the activity's own tree finds neither of these by itself, and Compose will not start without.
    val lifecycle = LocalLifecycleOwner.current
    val savedState = LocalSavedStateRegistryOwner.current
    val shown by rememberUpdatedState(content)
    LaunchedEffect(session, board, pose) {
        val density = context.resources.displayMetrics.density
        val pixels =
            IntSize2d(
                (pose.width * BOARD_DP_PER_METER * density).roundToInt(),
                (pose.height * BOARD_DP_PER_METER * density).roundToInt(),
            )
        val view = ComposeView(context)
        view.setViewTreeLifecycleOwner(lifecycle)
        view.setViewTreeSavedStateRegistryOwner(savedState)
        view.setParentCompositionContext(composition)
        view.setContent { shown() }
        val at =
            Pose(
                Vector3(pose.position.x, pose.position.y, pose.position.z),
                Quaternion(pose.orientation.x, pose.orientation.y, pose.orientation.z, pose.orientation.w),
            )
        val panel = PanelEntity.create(session, view, pixels, board.name, at, session.scene.activitySpace)
        panel.setScale(pose.width / panel.size.width)
        try {
            awaitCancellation()
        } finally {
            if (!panel.isDisposed) panel.dispose()
        }
    }
}

private const val ANCHORS_SUFFIX = "_anchors.json"

/** A 0.95 m board gets 950 dp: the boards' 32 dp padding and headline type then read from the seat. */
private const val BOARD_DP_PER_METER = 1000f
