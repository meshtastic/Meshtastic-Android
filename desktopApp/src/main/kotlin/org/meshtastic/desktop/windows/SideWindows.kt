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

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.window.FrameWindowScope
import androidx.compose.ui.window.MenuBar
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.navigation.PanelHost
import org.meshtastic.core.navigation.PanelTarget
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.desktop_menu_open_map
import org.meshtastic.core.resources.desktop_menu_pin_board
import org.meshtastic.core.resources.desktop_menu_window
import org.meshtastic.core.ui.board.BoardsSnapshot
import org.meshtastic.core.ui.theme.AppTheme

/** A [SideWindowsState] that reopens what [store] saved. */
@Composable
internal fun rememberSideWindowsState(store: DesktopWindowStore): SideWindowsState {
    val state = remember { SideWindowsState() }
    LaunchedEffect(store) { state.restore(store.load()) }
    return state
}

/** Every panel window and pinned board, once [state] is restored so saving cannot overwrite the last session first. */
@Composable
internal fun SideWindows(
    state: SideWindowsState,
    store: DesktopWindowStore,
    feed: DesktopBoardsFeed,
    icon: Painter,
    appTitle: String,
    visible: Boolean,
    isDarkTheme: Boolean,
    windowContent: WindowContent,
) {
    if (!state.isRestored) return
    PanelWindows(
        state.panelBounds,
        { target, saved -> state.panelBounds[target] = saved },
        store,
        icon,
        appTitle,
        visible,
        windowContent,
    )
    val anyBoard = state.boards.isNotEmpty()
    val boards by
        produceState<BoardsSnapshot?>(initialValue = null, anyBoard) {
            if (anyBoard) feed.boards().collect { value = it }
        }
    BoardWindows(state.boards, state.placements, boards, store, visible) { content ->
        AppTheme(darkTheme = isDarkTheme) { content() }
    }
}

/** The main window's Window menu: open the map in a window of its own, or pin a board. */
@Composable
internal fun FrameWindowScope.WindowMenu(onPin: (BoardKind) -> Unit) {
    MenuBar {
        Menu(stringResource(Res.string.desktop_menu_window)) {
            Item(stringResource(Res.string.desktop_menu_open_map), onClick = { PanelHost.docked.open(PanelTarget.Map) })
            Separator()
            Menu(stringResource(Res.string.desktop_menu_pin_board)) {
                BoardKind.entries.forEach { kind -> Item(boardTitle(kind), onClick = { onPin(kind) }) }
            }
        }
    }
}

/** The panel windows and pinned boards beside the main window, restored from the last quit before any is shown. */
@Stable
internal class SideWindowsState {
    val boards = mutableStateListOf<BoardKind>()
    val placements = mutableStateMapOf<BoardKind, BoardPlacement>()
    val panelBounds = mutableStateMapOf<PanelTarget, SavedBounds>()
    var isRestored by mutableStateOf(false)
        private set

    fun pin(kind: BoardKind) {
        if (kind !in boards) boards.add(kind)
    }

    fun restore(saved: SavedWindows) {
        PanelHost.docked.maxPanels = Int.MAX_VALUE
        saved.panels.forEach { PanelHost.docked.open(it) }
        saved.boards.forEach { pin(it) }
        placements.putAll(saved.boardPlacements)
        panelBounds.putAll(saved.panelBounds)
        isRestored = true
    }
}
