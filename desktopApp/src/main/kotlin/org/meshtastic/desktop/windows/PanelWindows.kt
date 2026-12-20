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
import androidx.compose.runtime.key
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.FrameWindowScope
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowState
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.appshell.PanelNavDisplay
import org.meshtastic.core.navigation.DockedPanel
import org.meshtastic.core.navigation.PanelHost
import org.meshtastic.core.navigation.PanelTarget
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.map
import org.meshtastic.core.resources.messages
import org.meshtastic.core.resources.nodes

/** Wraps a window's content in the providers every Meshtastic window needs: theme, image loading and maps. */
internal typealias WindowContent = @Composable FrameWindowScope.(content: @Composable () -> Unit) -> Unit

/**
 * One window per open panel in [PanelHost.docked]. Closing a window, or back from its first screen, closes the panel;
 * each target's size and position are read from [bounds], reported to [onBoundsChange] and saved through [store].
 */
@Composable
internal fun PanelWindows(
    bounds: Map<PanelTarget, SavedBounds>,
    onBoundsChange: (PanelTarget, SavedBounds) -> Unit,
    store: DesktopWindowStore,
    icon: Painter,
    appTitle: String,
    visible: Boolean,
    windowContent: WindowContent,
) {
    LaunchedEffect(store) {
        snapshotFlow { PanelHost.docked.panels.map { it.target } }.collect { store.setOpenPanels(it) }
    }
    PanelHost.docked.panels.forEach { panel ->
        key(panel.target) {
            val state =
                rememberPersistedWindowState(bounds[panel.target], DEFAULT_PANEL_SIZE) {
                    onBoundsChange(panel.target, it)
                }
            PersistLatest(bounds[panel.target]) { saved -> saved?.let { store.setPanelBounds(panel.target, it) } }
            PanelWindow(panel, state, icon, appTitle, visible, windowContent)
        }
    }
}

@Composable
private fun PanelWindow(
    panel: DockedPanel,
    state: WindowState,
    icon: Painter,
    appTitle: String,
    visible: Boolean,
    windowContent: WindowContent,
) {
    val close = { PanelHost.docked.close(panel.target) }
    Window(
        onCloseRequest = close,
        state = state,
        visible = visible,
        title = "${panelTitle(panel.target)} · $appTitle",
        icon = icon,
    ) {
        windowContent { PanelNavDisplay(backStack = panel.backStack, onBack = close) }
    }
}

@Composable
private fun panelTitle(target: PanelTarget): String = when (target) {
    PanelTarget.Map -> stringResource(Res.string.map)
    is PanelTarget.Chat -> stringResource(Res.string.messages)
    is PanelTarget.Node -> stringResource(Res.string.nodes)
}

private val DEFAULT_PANEL_SIZE = DpSize(480.dp, 720.dp)
