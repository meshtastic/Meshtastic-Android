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
package org.meshtastic.core.ui.util

import androidx.compose.ui.Modifier
import androidx.compose.ui.keepScreenOn
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.currentValueOf

/** Keeps the screen awake while [enabled] is true, through Compose's [keepScreenOn] and any [LocalScreenWakeLock]. */
fun Modifier.keepScreenOnWhile(enabled: Boolean): Modifier =
    if (enabled) then(Modifier.keepScreenOn()).then(ScreenWakeLockElement) else this

private data object ScreenWakeLockElement : ModifierNodeElement<ScreenWakeLockNode>() {
    override fun create() = ScreenWakeLockNode()

    override fun update(node: ScreenWakeLockNode) = Unit
}

private class ScreenWakeLockNode :
    Modifier.Node(),
    CompositionLocalConsumerModifierNode {
    private var held: AutoCloseable? = null

    override fun onAttach() {
        held = currentValueOf(LocalScreenWakeLock)?.acquire()
    }

    override fun onDetach() {
        held?.close()
        held = null
    }
}
