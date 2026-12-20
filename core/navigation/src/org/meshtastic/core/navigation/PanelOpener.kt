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

import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf

/**
 * Opens a screen beside the main window: a docked panel or window on Android XR, a window on desktop. Feature screens
 * show their "open in a panel" action only while [canOpen] is true.
 */
interface PanelOpener {
    val canOpen: State<Boolean>

    fun open(target: PanelTarget)
}

/** Phones and every host without a binding of its own: nothing opens and the action stays hidden. */
class NoPanelOpener : PanelOpener {
    override val canOpen: State<Boolean> = mutableStateOf(false)

    override fun open(target: PanelTarget) = Unit
}
