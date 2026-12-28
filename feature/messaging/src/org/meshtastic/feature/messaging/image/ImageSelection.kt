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

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.stringResource
import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.image_compose_delete
import org.meshtastic.core.resources.image_compose_element
import org.meshtastic.core.resources.image_compose_next_element
import org.meshtastic.core.resources.image_compose_previous_element
import org.meshtastic.core.ui.component.LabelTooltipIcon
import org.meshtastic.core.ui.icon.Delete
import org.meshtastic.core.ui.icon.KeyboardArrowLeft
import org.meshtastic.core.ui.icon.KeyboardArrowRight
import org.meshtastic.core.ui.icon.MeshtasticIcons
import org.meshtastic.kim4.Im4Bounds

private val OUTLINE_WIDTH = 2.dp
private val DASH = 6.dp

internal fun ImageComposeUiState.selectedItem(): SketchItem? = selected?.let(sketch.items::getOrNull)

/** How far from an element a tap still selects it, in sketch units. */
private const val SELECT_SLOP = 12f

internal fun ImageComposeUiState.selectedAt(at: Offset): ImageComposeUiState {
    val index = sketch.itemsSketch().elementAt(at.x, at.y, SELECT_SLOP)
    return copy(selected = index.takeIf { it >= 0 })
}

/** Selects the item [step] places on from the selected one, going round. */
internal fun ImageComposeUiState.steppedSelection(step: Int): ImageComposeUiState {
    val count = sketch.items.size
    if (count == 0) return this
    val from = selected ?: if (step > 0) -1 else 0
    return copy(selected = (from + step).mod(count))
}

/** Selects the item under the finger and drags it, once the finger has moved further than a tap does. */
internal suspend fun PointerInputScope.select(
    shape: ImageShape,
    onAction: (ImageAction) -> Unit,
    onDrag: (Boolean) -> Unit,
) {
    awaitEachGesture {
        val scale = shape.width / size.width
        val down = awaitFirstDown()
        down.consume()
        onAction(ImageAction.SelectAt(down.position * scale))
        var from = down.position
        var dragging = false
        do {
            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
            if (!dragging) dragging = (change.position - from).getDistance() > viewConfiguration.touchSlop
            if (dragging && change.positionChanged()) {
                onDrag(true)
                onAction(ImageAction.Drag((change.position - from) * scale))
                from = change.position
            }
            change.consume()
        } while (change.pressed)
        onDrag(false)
        onAction(ImageAction.GestureEnd)
    }
}

/** A dashed box around [bounds], in black and white so that it shows on any image. */
internal fun DrawScope.drawSelection(bounds: Im4Bounds, scale: Float) {
    val topLeft = Offset(bounds.left, bounds.top) * scale
    val size = Size((bounds.right - bounds.left) * scale, (bounds.bottom - bounds.top) * scale)
    val dash = DASH.toPx()
    drawRect(Color.White, topLeft, size, style = Stroke(OUTLINE_WIDTH.toPx()))
    drawRect(
        color = Color.Black,
        topLeft = topLeft,
        size = size,
        style = Stroke(OUTLINE_WIDTH.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(dash, dash))),
    )
}

/** Delete and the steps through the elements, so that selecting never needs a precise tap. */
@Composable
internal fun SelectionRow(state: ImageComposeUiState, onAction: (ImageAction) -> Unit, modifier: Modifier = Modifier) {
    val count = state.sketch.items.size
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(
            onClick = { state.selected?.let { onAction(ImageAction.Delete(it)) } },
            enabled = state.selected != null,
        ) {
            LabelTooltipIcon(MeshtasticIcons.Delete, stringResource(Res.string.image_compose_delete))
        }
        IconButton(onClick = { onAction(ImageAction.StepSelection(-1)) }, enabled = count > 0) {
            LabelTooltipIcon(
                MeshtasticIcons.KeyboardArrowLeft,
                stringResource(Res.string.image_compose_previous_element),
            )
        }
        IconButton(onClick = { onAction(ImageAction.StepSelection(1)) }, enabled = count > 0) {
            LabelTooltipIcon(MeshtasticIcons.KeyboardArrowRight, stringResource(Res.string.image_compose_next_element))
        }
        state.selected?.let {
            Text(
                text = stringResource(Res.string.image_compose_element, it + 1, count),
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}
