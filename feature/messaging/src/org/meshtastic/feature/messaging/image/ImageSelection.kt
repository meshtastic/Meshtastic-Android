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

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import org.meshtastic.kim4.Im4Align

private val OUTLINE_WIDTH = 2.dp
private val DASH = 6.dp
private val HANDLE_RADIUS = 6.dp
private val GUIDE_WIDTH = 1.dp
private val HEAVY_WIDTH = 2.dp
private val GUIDE_COLOR = Color(0xFFE91E63)

internal fun ImageComposeUiState.selectedItem(): SketchItem? = selected?.let(sketch.items::getOrNull)

/** Selects the item [step] places on from the selected one, going round. */
internal fun ImageComposeUiState.steppedSelection(step: Int): ImageComposeUiState {
    val count = sketch.items.size
    if (count == 0) return this
    val from = selected ?: if (step > 0) -1 else 0
    return copy(selected = (from + step).mod(count))
}

/** What the controls act on: the caption being typed, or else the selected item. */
internal val ImageComposeUiState.styledItem: SketchItem?
    get() = typing?.draft ?: selectedItem()

internal val ImageComposeUiState.shownArgb: Int
    get() = styledItem?.argb ?: argb

internal val ImageComposeUiState.shownWidth: Float
    get() = styledItem?.lineWidth ?: width

internal val ImageComposeUiState.shownFill: Boolean
    get() = styledItem?.filled ?: fill

internal val ImageComposeUiState.shownTextSize: Float
    get() = (styledItem as? SketchItem.Label)?.size ?: textSize

internal val ImageComposeUiState.shownTextBackground: Boolean
    get() = (styledItem as? SketchItem.Label)?.let { it.boxArgb != 0 } ?: newCaptionBackground

internal val ImageComposeUiState.shownTextAlign: Im4Align
    get() = (styledItem as? SketchItem.Label)?.align ?: textAlign

/** Where a caption's anchor sits across its box. */
internal val Im4Align.anchor: Float
    get() =
        when (this) {
            Im4Align.Left -> 0f
            Im4Align.Center -> 0.5f
            Im4Align.Right -> 1f
        }

/** A guide a drag has snapped to, across the whole image. */
internal fun DrawScope.drawGuide(guide: SnapGuide, scale: Float) {
    val at = guide.at * scale
    val start = if (guide.vertical) Offset(at, 0f) else Offset(0f, at)
    val end = if (guide.vertical) Offset(at, size.height) else Offset(size.width, at)
    drawLine(GUIDE_COLOR, start, end, GUIDE_WIDTH.toPx())
}

/** A red box around the item that takes the most of an image that is too big. */
internal fun DrawScope.drawHeaviest(bounds: Rect, scale: Float) {
    val topLeft = bounds.topLeft * scale
    val size = Size(bounds.width * scale, bounds.height * scale)
    drawRect(Color.White, topLeft, size, style = Stroke(HEAVY_WIDTH.toPx() * 2))
    drawRect(Color.Red, topLeft, size, style = Stroke(HEAVY_WIDTH.toPx()))
}

/** A dashed box around [bounds], in black and white so that it shows on any image, and a knob on each handle. */
internal fun DrawScope.drawSelection(bounds: Rect, handles: List<Offset>, scale: Float) {
    val topLeft = bounds.topLeft * scale
    val size = Size(bounds.width * scale, bounds.height * scale)
    val dash = DASH.toPx()
    val line = OUTLINE_WIDTH.toPx()
    drawRect(Color.White, topLeft, size, style = Stroke(line))
    drawRect(
        color = Color.Black,
        topLeft = topLeft,
        size = size,
        style = Stroke(line, pathEffect = PathEffect.dashPathEffect(floatArrayOf(dash, dash))),
    )
    handles.forEach {
        drawCircle(Color.White, HANDLE_RADIUS.toPx(), it * scale)
        drawCircle(Color.Black, HANDLE_RADIUS.toPx(), it * scale, style = Stroke(line))
    }
}
