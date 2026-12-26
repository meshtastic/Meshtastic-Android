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
package org.meshtastic.feature.map.maplibre.component

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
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
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.maplibre.compose.map.MapState
import org.meshtastic.core.ui.util.LocalTvMode
import org.meshtastic.feature.map.maplibre.ZOOM_STEP
import org.meshtastic.feature.map.maplibre.style.Basemap
import org.meshtastic.feature.map.maplibre.style.zoomRange
import org.meshtastic.feature.map.maplibre.zoomBy

/**
 * Remote control for the map on a TV, the same as the Google flavor's. Select enters pan mode; there the D-pad pans,
 * Select zooms in, holding Select zooms out, and Back leaves pan mode so the D-pad moves focus again. Off a TV it is a
 * no-op.
 *
 * Directional focus search only looks past the focused node's edge, and the toolbar sits inside the map's bounds, so
 * the two are linked by hand: Up from the map enters [toolbar], Down from it returns.
 *
 * [surface] goes on the map inside [map]. It turns off the library's own keyboard focus, which has no way to zoom from
 * a remote and would take the keys first.
 */
internal class MapDpadControl(val map: Modifier, val surface: Modifier, val toolbar: Modifier)

private val NoDpadControl = MapDpadControl(Modifier, Modifier, Modifier)

/** The control for [mapState], easing each pan step the way a zoom step eases. */
@Composable
internal fun rememberMapDpadControl(mapState: MapState, basemap: Basemap): MapDpadControl {
    if (!LocalTvMode.current) return NoDpadControl
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val zoomRange = basemap.zoomRange()
    var size by remember { mutableStateOf(IntSize.Zero) }
    val step = remember { arrayOfNulls<Job>(1) }

    // A held key repeats faster than a step eases, and a pan still easing cancels a zoom, so the newest step wins.
    fun move(block: suspend CoroutineScope.() -> Unit) {
        step[0]?.cancel()
        step[0] = scope.launch(block = block)
    }

    val control =
        rememberMapDpadControl(
            onPan = { share ->
                // panBy drags the content, so the view moves the other way.
                val width = with(density) { size.width.toDp() }
                val height = with(density) { size.height.toDp() }
                move {
                    var done = 0f
                    animate(0f, 1f, animationSpec = tween(PAN_STEP_MS)) { progress, _ ->
                        val moved = progress - done
                        mapState.panBy(DpOffset(-width * (share.x * moved), -height * (share.y * moved)))
                        done = progress
                    }
                }
            },
            onZoom = { delta -> move { mapState.zoomBy(delta, zoomRange) } },
        )
    return MapDpadControl(control.map, control.surface.onSizeChanged { size = it }, control.toolbar)
}

/** [onPan] moves the view by a share of its own width and height, [onZoom] by zoom levels. */
@Composable
internal fun rememberMapDpadControl(onPan: (Offset) -> Unit, onZoom: (Double) -> Unit): MapDpadControl {
    if (!LocalTvMode.current) return NoDpadControl
    val mapFocus = remember { FocusRequester() }
    val toolbarFocus = remember { FocusRequester() }
    val select = remember { SelectPress() }
    var focused by remember { mutableStateOf(false) }
    var panning by remember { mutableStateOf(false) }
    val outlineColor = MaterialTheme.colorScheme.primary

    // Predictive back is on, so Back never reaches the key handlers; it arrives as a back event.
    NavigationBackHandler(
        state = rememberNavigationEventState(NavigationEventInfo.None),
        isBackEnabled = panning,
        onBackCompleted = { panning = false },
    )

    val map =
        when {
            panning -> Modifier.border(PANNING_OUTLINE, outlineColor)
            focused -> Modifier.border(FOCUSED_OUTLINE, outlineColor)
            else -> Modifier
        }
            .onFocusChanged {
                // The map itself, not a toolbar button inside it: focus on a child ends pan mode.
                focused = it.isFocused
                if (!it.isFocused) {
                    panning = false
                    select.reset()
                }
            }
            // Bubble phase, so a focused toolbar button handles its own Select before the map sees it.
            .onKeyEvent { event ->
                val panStep = PAN_STEPS[event.key]
                when {
                    !focused -> false

                    event.key in SELECT_KEYS -> {
                        when (select.onEvent(event)) {
                            SelectAction.CLICK -> if (panning) onZoom(ZOOM_STEP) else panning = true
                            SelectAction.HOLD -> if (panning) onZoom(-ZOOM_STEP)
                            null -> Unit
                        }
                        true
                    }

                    panning && panStep != null -> {
                        if (event.type == KeyEventType.KeyDown) onPan(panStep)
                        true
                    }

                    event.key == Key.DirectionUp -> {
                        if (event.type == KeyEventType.KeyDown) toolbarFocus.requestFocus()
                        true
                    }

                    else -> false
                }
            }
            .focusRequester(mapFocus)
            .focusable()

    // Not a focus target itself, so requestFocus lands on the toolbar's first button.
    val toolbar =
        Modifier.onPreviewKeyEvent { event ->
            if (event.key == Key.DirectionDown) {
                if (event.type == KeyEventType.KeyDown) mapFocus.requestFocus()
                true
            } else {
                false
            }
        }
            .focusRequester(toolbarFocus)

    return MapDpadControl(map = map, surface = Modifier.focusProperties { canFocus = false }, toolbar = toolbar)
}

private enum class SelectAction {
    CLICK,
    HOLD,
}

/** Tells a held Select from a short one: a held key repeats its key down, and only the first repeat counts. */
private class SelectPress {
    private var downs = 0

    fun onEvent(event: KeyEvent): SelectAction? = when (event.type) {
        KeyEventType.KeyDown -> {
            downs++
            SelectAction.HOLD.takeIf { downs == 2 }
        }

        // No key down here means the press began on something else, such as the button that handed focus over.
        KeyEventType.KeyUp -> SelectAction.CLICK.takeIf { downs == 1 }.also { reset() }

        else -> null
    }

    fun reset() {
        downs = 0
    }
}

private const val PAN_STEP = 0.25f
private const val PAN_STEP_MS = 250
private val PAN_STEPS =
    mapOf(
        Key.DirectionUp to Offset(0f, -PAN_STEP),
        Key.DirectionDown to Offset(0f, PAN_STEP),
        Key.DirectionLeft to Offset(-PAN_STEP, 0f),
        Key.DirectionRight to Offset(PAN_STEP, 0f),
    )
private val SELECT_KEYS = setOf(Key.DirectionCenter, Key.Enter, Key.NumPadEnter)
private val FOCUSED_OUTLINE = 3.dp
private val PANNING_OUTLINE = 6.dp
