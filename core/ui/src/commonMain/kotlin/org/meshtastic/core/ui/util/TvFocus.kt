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

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.seconds

/**
 * On a TV, gives a screen's list (or its first row) the focus when the screen opens, so a remote user lands there
 * rather than on a top-bar action, and returns to the row last used when coming back. A no-op off a TV.
 *
 * Rows often load after the screen opens, so the request repeats each frame until the target holds focus, then stops
 * for good; it also gives up after [ENTRY_FOCUS_WINDOW], so it cannot keep pulling focus from a user who has moved on.
 */
@Composable
fun rememberTvListEntryFocus(): Modifier {
    if (!LocalTvMode.current) return Modifier
    val requester = remember { FocusRequester() }
    val entry = remember { ListEntryFocus() }
    LaunchedEffect(Unit) {
        // Runs after the destination's own entry request, so the list wins over the top bar it would land on.
        withTimeoutOrNull(ENTRY_FOCUS_WINDOW) {
            while (!entry.landed) {
                withFrameNanos {}
                if (!entry.landed) requester.requestFocus()
            }
        }
    }
    return Modifier.onFocusChanged { if (it.hasFocus) entry.landed = true }.focusRequester(requester).focusRestorer()
}

private class ListEntryFocus {
    var landed = false
}

private val ENTRY_FOCUS_WINDOW = 1.5.seconds

/** Requests focus once the next frame has laid out the target, which a request made during composition can precede. */
suspend fun FocusRequester.requestFocusAfterLayout() {
    withFrameNanos {}
    requestFocus()
}

/**
 * Makes D-pad Up and Down move focus out of a component that would otherwise keep them: a dropdown anchor turns them
 * into "toggle the menu" and a collapsed search field into "expand", either of which traps a remote user. A no-op
 * unless [enabled], which callers set from [LocalTvMode].
 */
fun Modifier.verticalDpadMovesFocus(enabled: Boolean, focusManager: FocusManager): Modifier = if (!enabled) {
    this
} else {
    onPreviewKeyEvent { event ->
        val direction =
            when (event.key) {
                Key.DirectionUp -> FocusDirection.Up
                Key.DirectionDown -> FocusDirection.Down
                else -> return@onPreviewKeyEvent false
            }
        if (event.type == KeyEventType.KeyDown) focusManager.moveFocus(direction)
        true
    }
}
