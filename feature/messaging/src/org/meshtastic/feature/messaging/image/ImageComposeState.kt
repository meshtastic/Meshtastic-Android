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

import androidx.compose.runtime.Immutable
import androidx.compose.ui.geometry.Offset
import org.meshtastic.kim4.Im4Align
import org.meshtastic.kim4.Im4Encoding
import org.meshtastic.kim4.Im4Sketch
import org.meshtastic.kim4.Im4SketchBuilder
import org.meshtastic.kim4.im4Sketch

/** The side of the square sketch, in its own units. */
internal const val SKETCH_SIDE = 320f

internal const val WIDTH_THIN = 4f
internal const val WIDTH_MEDIUM = 10f
internal const val WIDTH_THICK = 20f

internal const val TEXT_SMALL = 24f
internal const val TEXT_MEDIUM = 36f
internal const val TEXT_LARGE = 56f

private const val BLACK = 0xFF000000.toInt()

internal enum class ImageTool {
    Pen,
    Line,
    Arrow,
    Rectangle,
    Ellipse,
    Text,
    MovePhoto,
}

/** One thing drawn, in sketch units. */
@Immutable
internal sealed interface SketchItem {
    data class Stroke(val points: List<Offset>, val argb: Int, val width: Float, val fill: Boolean) : SketchItem

    data class Line(val start: Offset, val end: Offset, val argb: Int, val width: Float, val arrow: Boolean) :
        SketchItem

    /** A rectangle or ellipse between two opposite corners. */
    data class Box(
        val start: Offset,
        val end: Offset,
        val argb: Int,
        val width: Float,
        val ellipse: Boolean,
        val fill: Boolean,
    ) : SketchItem

    data class Label(
        val text: String,
        val at: Offset,
        val size: Float,
        val argb: Int,
        val boxArgb: Int,
        val boxWidth: Float,
        val align: Im4Align,
    ) : SketchItem
}

/** What undo and redo move between. */
@Immutable
internal data class ImageSnapshot(
    val items: List<SketchItem> = emptyList(),
    val photo: ArgbPhoto? = null,
    val transform: PhotoTransform = PhotoTransform(),
) {
    val isEmpty: Boolean
        get() = items.isEmpty() && photo == null

    fun toSketch(): Im4Sketch = im4Sketch(SKETCH_SIDE, SKETCH_SIDE) {
        photo?.let {
            photo(it.argb, it.width, it.height)
            val crop = transform.crop(it)
            photoCrop(crop.left, crop.top, crop.left + crop.side, crop.top + crop.side)
        }
        items.forEach { add(it) }
    }
}

private fun Im4SketchBuilder.add(item: SketchItem) {
    when (item) {
        is SketchItem.Stroke -> {
            beginStroke(item.argb, item.width)
            item.points.forEach { strokeTo(it.x, it.y) }
            if (item.fill) closeStroke(item.argb) else endStroke()
        }

        is SketchItem.Line ->
            if (item.arrow) {
                arrow(item.start.x, item.start.y, item.end.x, item.end.y, item.argb, item.width)
            } else {
                line(item.start.x, item.start.y, item.end.x, item.end.y, item.argb, item.width)
            }

        is SketchItem.Box -> {
            val fill = if (item.fill) item.argb else 0
            if (item.ellipse) {
                ellipse(item.start.x, item.start.y, item.end.x, item.end.y, item.argb, fill, item.width)
            } else {
                rectangle(item.start.x, item.start.y, item.end.x, item.end.y, item.argb, fill, item.width)
            }
        }

        is SketchItem.Label ->
            text(item.text, item.at.x, item.at.y, item.size, item.argb, item.boxArgb, item.boxWidth, item.align)
    }
}

/** What the encoder has made of the latest edit. */
@Immutable
internal sealed interface EncodeState {
    /** The encoding to draw: the current one, or the last one while there is no current one. */
    val preview: Im4Encoding?

    data object Empty : EncodeState {
        override val preview: Im4Encoding? = null
    }

    data class Working(override val preview: Im4Encoding?) : EncodeState

    data class Fits(val encoding: Im4Encoding, val alternatives: List<Im4Encoding>, val refined: Boolean) :
        EncodeState {
        override val preview: Im4Encoding
            get() = encoding
    }

    data class TooBig(val closest: Im4Encoding?, val last: Im4Encoding?) : EncodeState {
        override val preview: Im4Encoding?
            get() = closest ?: last
    }
}

@Immutable
internal data class ImageComposeUiState(
    val maxBytes: Int,
    val sketch: ImageSnapshot = ImageSnapshot(),
    val encode: EncodeState = EncodeState.Empty,
    val tool: ImageTool = ImageTool.Pen,
    val argb: Int = BLACK,
    val width: Float = WIDTH_MEDIUM,
    val fill: Boolean = false,
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val photoUnreadable: Boolean = false,
    val sending: Boolean = false,
    val sent: Boolean = false,
) {
    val canSend: Boolean
        get() = encode is EncodeState.Fits && !sending
}

internal sealed interface ImageAction {
    data class SelectTool(val tool: ImageTool) : ImageAction

    data class SelectColor(val argb: Int) : ImageAction

    data class SelectWidth(val width: Float) : ImageAction

    data object ToggleFill : ImageAction

    data class Add(val item: SketchItem) : ImageAction

    data class Transform(val transform: PhotoTransform) : ImageAction

    data object RotatePhoto : ImageAction

    data object RemovePhoto : ImageAction

    data object Undo : ImageAction

    data object Redo : ImageAction

    data object Clear : ImageAction

    data object PhotoErrorShown : ImageAction
}
