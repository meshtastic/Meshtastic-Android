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
package org.meshtastic.core.navigation

import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableStateListOf
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import org.meshtastic.core.common.util.CommonUri

/** One docked panel: what it was opened on and its own Navigation 3 back stack. */
@Stable class DockedPanel internal constructor(val target: PanelTarget, val backStack: NavBackStack<NavKey>)

/**
 * The screens docked beside the main window (around the table in XR Full Space), oldest first. Each holds its own back
 * stack, hoisted here so the panels' separate compositions and the actions that open them share one holder.
 */
@Stable
class DockedPanels(
    maxPanels: Int = MAX_DOCKED_PANELS,
    private val route: (String) -> List<NavKey>? = ::routeDeepLink,
) {
    /** The most panels open at once; XR keeps three, desktop lifts it. A lower cap applies at the next [open]. */
    var maxPanels: Int = maxPanels

    private val open = mutableStateListOf<DockedPanel>()

    val panels: List<DockedPanel>
        get() = open

    /**
     * Opens [target], or moves its panel to the newest place; past [maxPanels] the oldest closes. False if unroutable.
     */
    fun open(target: PanelTarget): Boolean {
        val existing = open.indexOfFirst { it.target == target }
        val keys = if (existing >= 0) emptyList() else route(target.deepLinkPath).orEmpty()
        if (existing >= 0) {
            open.add(open.removeAt(existing))
        } else if (keys.isNotEmpty()) {
            if (open.size >= maxPanels) open.removeAt(0)
            open.add(DockedPanel(target, NavBackStack(*keys.toTypedArray())))
        }
        return existing >= 0 || keys.isNotEmpty()
    }

    fun close(target: PanelTarget) {
        open.removeAll { it.target == target }
    }

    /** Back inside [panel]: pops its stack, and closes the panel from its first screen. */
    fun back(panel: DockedPanel) {
        if (panel.backStack.size > 1) panel.backStack.removeLastOrNull() else close(panel.target)
    }
}

/** The app's one holder, so an action anywhere in the main window can dock a screen. */
object PanelHost {
    val docked: DockedPanels = DockedPanels()
}

/** Three panels fill XR's 825 dp curved row at the default panel width. */
internal const val MAX_DOCKED_PANELS = 3

private fun routeDeepLink(path: String): List<NavKey>? =
    DeepLinkRouter.route(CommonUri.parse(NotificationDeepLinks.uri(path)))
