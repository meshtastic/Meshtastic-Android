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

package org.meshtastic.feature.messaging.image

import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type

/**
 * What [key] does to the editor. Nothing while a caption is being typed, whose keys are its own. Arrow keys move the
 * selection only [onCanvas]; elsewhere they move the focus.
 */
internal fun ImageComposeUiState.shortcut(
    key: Key,
    command: Boolean,
    shift: Boolean,
    onCanvas: Boolean = false,
): ImageAction? = when {
    typing != null -> null
    command -> historyShortcut(key, shift)
    onCanvas && tab == ImageTab.Photo -> arrowShortcut(key)?.let { sketch.panned(it.by / NUDGE) }
    onCanvas -> selected?.let { arrowShortcut(key) }
    else -> selected?.let { selectionShortcut(key, it) }
}

private fun historyShortcut(key: Key, shift: Boolean): ImageAction? = when (key) {
    Key.Z -> if (shift) ImageAction.Redo else ImageAction.Undo
    Key.Y -> ImageAction.Redo
    else -> null
}

private fun selectionShortcut(key: Key, selected: Int): ImageAction? = when (key) {
    Key.Delete,
    Key.Backspace,
    -> ImageAction.Delete(selected)

    Key.Escape -> ImageAction.Deselect

    else -> null
}

private fun arrowShortcut(key: Key): ImageAction.Nudge? = when (key) {
    Key.DirectionLeft -> ImageAction.Nudge(Offset(-NUDGE, 0f))
    Key.DirectionRight -> ImageAction.Nudge(Offset(NUDGE, 0f))
    Key.DirectionUp -> ImageAction.Nudge(Offset(0f, -NUDGE))
    Key.DirectionDown -> ImageAction.Nudge(Offset(0f, NUDGE))
    else -> null
}

/** Runs [shortcut] for the key events that reach this, which are those its focused children leave. */
internal fun Modifier.editorShortcuts(
    state: ImageComposeUiState,
    onAction: (ImageAction) -> Unit,
    onCanvas: Boolean = false,
): Modifier = onKeyEvent { event ->
    val command = event.isCtrlPressed || event.isMetaPressed
    val action = state.shortcut(event.key, command, event.isShiftPressed, onCanvas) ?: return@onKeyEvent false
    if (event.type == KeyEventType.KeyDown) onAction(action)
    true
}
