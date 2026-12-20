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
package org.meshtastic.desktop.windows

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.window.WindowDraggableArea
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.FrameWindowScope
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.rememberWindowState
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.close
import org.meshtastic.core.resources.desktop_board_always_on_top
import org.meshtastic.core.resources.desktop_board_opacity
import org.meshtastic.core.resources.trace_route
import org.meshtastic.core.resources.widget_node_tracker_title
import org.meshtastic.core.resources.widget_telemetry_title
import org.meshtastic.core.ui.board.NodeTrackerBoard
import org.meshtastic.core.ui.board.TelemetryBoard
import org.meshtastic.core.ui.board.TraceRouteBoard
import org.meshtastic.core.ui.icon.Close
import org.meshtastic.core.ui.icon.Keep
import org.meshtastic.core.ui.icon.MeshtasticIcons
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.milliseconds

/**
 * A small undecorated window per pinned board in [open], dragged by its top row. Each board keeps its position, opacity
 * and always-on-top choice in [placements], saved through [store].
 */
@Composable
internal fun BoardWindows(
    open: SnapshotStateList<BoardKind>,
    placements: SnapshotStateMap<BoardKind, BoardPlacement>,
    boards: DesktopBoards?,
    store: DesktopWindowStore,
    visible: Boolean,
    theme: @Composable (@Composable () -> Unit) -> Unit,
) {
    LaunchedEffect(store) { snapshotFlow { open.toList() }.collect { store.setOpenBoards(it) } }
    open.forEach { kind ->
        key(kind) {
            val placement = placements[kind] ?: BoardPlacement.DEFAULT
            val state =
                rememberWindowState(
                    size = BOARD_SIZE,
                    position =
                    if (placement.x.isNaN() || placement.y.isNaN()) {
                        WindowPosition.PlatformDefault
                    } else {
                        WindowPosition(placement.x.dp, placement.y.dp)
                    },
                )
            LaunchedEffect(state) {
                snapshotFlow { state.position }
                    .collect { position ->
                        if (position.isSpecified) {
                            placements[kind] =
                                (placements[kind] ?: BoardPlacement.DEFAULT).copy(
                                    x = position.x.value,
                                    y = position.y.value,
                                )
                        }
                    }
            }
            LaunchedEffect(placement) {
                delay(PLACEMENT_SAVE_DEBOUNCE)
                store.setBoardPlacement(kind, placement)
            }
            val latestPlacement by rememberUpdatedState(placement)
            LaunchedEffect(kind) {
                try {
                    awaitCancellation()
                } finally {
                    withContext(NonCancellable) { store.setBoardPlacement(kind, latestPlacement) }
                }
            }
            Window(
                onCloseRequest = { open.remove(kind) },
                state = state,
                visible = visible,
                title = boardTitle(kind),
                undecorated = true,
                transparent = true,
                resizable = false,
                alwaysOnTop = placement.alwaysOnTop,
            ) {
                theme {
                    BoardWindowContent(
                        kind = kind,
                        boards = boards,
                        placement = placement,
                        onPlacementChange = { placements[kind] = it },
                        onClose = { open.remove(kind) },
                    )
                }
            }
        }
    }
}

@Composable
private fun FrameWindowScope.BoardWindowContent(
    kind: BoardKind,
    boards: DesktopBoards?,
    placement: BoardPlacement,
    onPlacementChange: (BoardPlacement) -> Unit,
    onClose: () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxSize().alpha(placement.opacity),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column {
            WindowDraggableArea {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                    horizontalArrangement = Arrangement.End,
                ) {
                    IconToggleButton(
                        checked = placement.alwaysOnTop,
                        onCheckedChange = { onPlacementChange(placement.copy(alwaysOnTop = it)) },
                    ) {
                        Icon(MeshtasticIcons.Keep, stringResource(Res.string.desktop_board_always_on_top))
                    }
                    TextButton(
                        onClick = { onPlacementChange(placement.copy(opacity = nextBoardOpacity(placement.opacity))) },
                    ) {
                        Text(
                            stringResource(
                                Res.string.desktop_board_opacity,
                                (placement.opacity * PERCENT).roundToInt(),
                            ),
                        )
                    }
                    IconButton(onClick = onClose) {
                        Icon(MeshtasticIcons.Close, stringResource(Res.string.close))
                    }
                }
            }
            BoardBody(kind, boards, Modifier.fillMaxSize())
        }
    }
}

@Composable
private fun BoardBody(kind: BoardKind, boards: DesktopBoards?, modifier: Modifier = Modifier) {
    if (boards == null) return
    when (kind) {
        BoardKind.TELEMETRY -> TelemetryBoard(boards.telemetry, boards.isConnected, modifier)
        BoardKind.NODE_TRACKER -> NodeTrackerBoard(boards.tracker, boards.isConnected, modifier)
        BoardKind.TRACE_ROUTE -> TraceRouteBoard(boards.traceRoute, boards.isConnected, modifier)
    }
}

/** The title a board's window and its "Pin board" menu item carry. */
@Composable
internal fun boardTitle(kind: BoardKind): String = when (kind) {
    BoardKind.TELEMETRY -> stringResource(Res.string.widget_telemetry_title)
    BoardKind.NODE_TRACKER -> stringResource(Res.string.widget_node_tracker_title)
    BoardKind.TRACE_ROUTE -> stringResource(Res.string.trace_route)
}

private const val PERCENT = 100
private val BOARD_SIZE = DpSize(420.dp, 520.dp)
private val PLACEMENT_SAVE_DEBOUNCE = 500.milliseconds
