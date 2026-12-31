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

import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.unit.dp

private val FOCUS_WIDTH = 3.dp

/**
 * Makes the canvas the place arrow keys move the selection from. It takes the focus on entry, when a caption is done,
 * when the selection goes and when touched or clicked, and marks itself while a keyboard is in use.
 */
@Composable
internal fun Modifier.canvasFocus(state: ImageComposeUiState, onAction: (ImageAction) -> Unit): Modifier {
    val focus = remember { FocusRequester() }
    var focused by remember { mutableStateOf(false) }
    val typing by rememberUpdatedState(state.typing != null)
    LaunchedEffect(state.typing == null) { if (state.typing == null) focus.requestFocus() }
    // Deleting by key removes the button that had the focus, which would otherwise be left nowhere.
    LaunchedEffect(state.selected == null) { if (state.selected == null && !typing) focus.requestFocus() }
    val marked = focused && LocalInputModeManager.current.inputMode == InputMode.Keyboard
    val mark = if (marked) Modifier.border(FOCUS_WIDTH, MaterialTheme.colorScheme.secondary) else Modifier
    return then(mark)
        .pointerInput(Unit) {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false)
                // A palm or a drag must not take the focus, and the keyboard with it, from the caption.
                if (!typing) focus.requestFocus()
            }
        }
        .focusRequester(focus)
        .onFocusChanged { focused = it.isFocused }
        .editorShortcuts(state, onAction, onCanvas = true)
        .focusable()
}
