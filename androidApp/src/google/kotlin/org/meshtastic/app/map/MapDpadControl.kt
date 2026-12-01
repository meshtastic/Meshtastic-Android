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
package org.meshtastic.app.map

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.google.android.gms.maps.CameraUpdate
import com.google.android.gms.maps.CameraUpdateFactory
import com.google.maps.android.compose.CameraPositionState
import kotlinx.coroutines.launch
import org.meshtastic.core.ui.util.LocalTvMode

/**
 * Remote control for the map on a TV, where a map that cannot take focus cannot be moved at all. Select enters pan
 * mode; there the D-pad pans, Select zooms in, holding Select zooms out, and Back leaves pan mode so the D-pad moves
 * focus again. Off a TV it is a no-op.
 *
 * Directional focus search only looks past the focused node's edge, and the overlay toolbar sits inside the map's
 * bounds, so the two are linked by hand: Up from the map enters [MapDpadControl.overlay], Down from it returns.
 */
internal class MapDpadControl(val map: Modifier, val overlay: Modifier)

private val NoDpadControl = MapDpadControl(Modifier, Modifier)

@Composable
internal fun rememberMapDpadControl(cameraPositionState: CameraPositionState): MapDpadControl {
    if (!LocalTvMode.current) return NoDpadControl
    val mapFocus = remember { FocusRequester() }
    val overlayFocus = remember { FocusRequester() }
    val scope = rememberCoroutineScope()
    var focused by remember { mutableStateOf(false) }
    var panning by remember { mutableStateOf(false) }
    var zoomedOutOnHold by remember { mutableStateOf(false) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    val outlineColor = MaterialTheme.colorScheme.primary

    // Predictive back is on, so Back never reaches the key handlers; it arrives as a back callback.
    BackHandler(enabled = panning) { panning = false }

    fun move(update: CameraUpdate) {
        scope.launch { cameraPositionState.animate(update, CAMERA_STEP_MS) }
    }

    fun onPanKey(event: KeyEvent): Boolean {
        val stepX = size.width / PAN_STEP_FRACTION
        val stepY = size.height / PAN_STEP_FRACTION
        val down = event.type == KeyEventType.KeyDown
        return when (event.key) {
            in SELECT_KEYS -> {
                if (down && event.nativeKeyEvent.repeatCount == 1) {
                    zoomedOutOnHold = true
                    move(CameraUpdateFactory.zoomOut())
                } else if (event.type == KeyEventType.KeyUp) {
                    if (!zoomedOutOnHold) move(CameraUpdateFactory.zoomIn())
                    zoomedOutOnHold = false
                }
                true
            }

            Key.DirectionUp,
            Key.DirectionDown,
            Key.DirectionLeft,
            Key.DirectionRight,
            -> {
                if (down) {
                    val (dx, dy) =
                        when (event.key) {
                            Key.DirectionUp -> 0f to -stepY
                            Key.DirectionDown -> 0f to stepY
                            Key.DirectionLeft -> -stepX to 0f
                            else -> stepX to 0f
                        }
                    move(CameraUpdateFactory.scrollBy(dx, dy))
                }
                true
            }

            else -> false
        }
    }

    val map =
        Modifier.onSizeChanged { size = it }
            .then(
                when {
                    panning -> Modifier.border(PANNING_OUTLINE, outlineColor)
                    focused -> Modifier.border(FOCUSED_OUTLINE, outlineColor)
                    else -> Modifier
                },
            )
            .onFocusChanged {
                // The map itself, not an overlay button inside it: focus on a child ends pan mode.
                focused = it.isFocused
                if (!it.isFocused) {
                    panning = false
                    zoomedOutOnHold = false
                }
            }
            // Bubble phase, so a focused overlay button handles its own Select before the map sees it.
            .onKeyEvent { event ->
                when {
                    panning -> onPanKey(event)

                    focused && event.key in SELECT_KEYS -> {
                        if (event.type == KeyEventType.KeyUp) panning = true
                        true
                    }

                    focused && event.key == Key.DirectionUp -> {
                        if (event.type == KeyEventType.KeyDown) overlayFocus.requestFocus()
                        true
                    }

                    else -> false
                }
            }
            .focusRequester(mapFocus)
            .focusable()

    // Not a focus target itself, so requestFocus lands on the toolbar's first button.
    val overlay =
        Modifier.onPreviewKeyEvent { event ->
            if (event.key == Key.DirectionDown) {
                if (event.type == KeyEventType.KeyDown) mapFocus.requestFocus()
                true
            } else {
                false
            }
        }
            .focusRequester(overlayFocus)

    return MapDpadControl(map = map, overlay = overlay)
}

private val SELECT_KEYS = setOf(Key.DirectionCenter, Key.Enter, Key.NumPadEnter)
private val FOCUSED_OUTLINE = 3.dp
private val PANNING_OUTLINE = 6.dp
private const val PAN_STEP_FRACTION = 4f
private const val CAMERA_STEP_MS = 250
