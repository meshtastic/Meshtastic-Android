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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.xr.runtime.Session
import co.touchlab.kermit.Logger
import kotlinx.coroutines.withContext
import org.meshtastic.feature.map.terrain.cinema.CinemaAnchors
import org.meshtastic.feature.map.terrain.cinema.CinemaBoard
import java.io.File
import java.io.IOException
import org.meshtastic.core.common.util.ioDispatcher

/** The anchors in [room]'s `<room>_anchors.json` beside its glb; null when the file is missing or unreadable. */
internal suspend fun roomAnchors(room: CinemaRoom): CinemaAnchors? = withContext(ioDispatcher) {
    File(room.geometry.parentFile, "${room.name}$ANCHORS_SUFFIX").let(::readOrNull)?.let(CinemaAnchors::parse)
}

/** [file]'s text; null when it is missing or cannot be read. */
internal fun readOrNull(file: File): String? = try {
    file.takeIf { it.isFile }?.readText()
} catch (e: IOException) {
    Logger.w(e) { "Unreadable ${file.name}" }
    null
}

/**
 * The ham shack's and castles' boards as roll-up scrolls on [room]'s board anchors, each letting down when the room
 * opens, with [content] on the parchment. A room without anchors hangs none.
 */
@Composable
internal fun CinemaScrollBoards(session: Session, room: CinemaRoom, content: @Composable (CinemaBoard) -> Unit) {
    val anchors by produceState<CinemaAnchors?>(null, room) { value = roomAnchors(room) }
    val placed = anchors ?: return
    SCROLL_BOARDS.forEach { board ->
        val pose = placed.pose(board) ?: return@forEach
        key(board) {
            var unrolled by remember(room, board) { mutableStateOf(false) }
            LaunchedEffect(room, board) { unrolled = true }
            RoomPanel(
                session,
                "scroll ${board.key}",
                roomPose(pose.position, pose.orientation),
                pose.width,
                pose.height,
            ) {
                CinemaScrollBoard(unrolled, Modifier.fillMaxSize()) { content(board) }
            }
        }
    }
}

private val SCROLL_BOARDS = listOf(CinemaBoard.TeamStatus, CinemaBoard.TraceRoute, CinemaBoard.NodeStatus)
private const val ANCHORS_SUFFIX = "_anchors.json"
