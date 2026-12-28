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
import org.meshtastic.kim4.Im4Look
import org.meshtastic.kim4.Im4Sketch
import org.meshtastic.kim4.Im4SketchBuilder
import org.meshtastic.kim4.im4Sketch

/** The long side of the sketch, in its own units. */
internal const val SKETCH_SIDE = 320f

private const val SHORT_SIDE = 240f

internal const val WIDTH_THIN = 4f
internal const val WIDTH_MEDIUM = 10f
internal const val WIDTH_THICK = 20f

internal const val TEXT_SMALL = 24f
internal const val TEXT_MEDIUM = 36f
internal const val TEXT_LARGE = 56f

private const val BLACK = 0xFF000000.toInt()

internal enum class ImageTool {
    Select,
    Pen,
    Line,
    Arrow,
    Rectangle,
    Ellipse,
    Text,
}

internal enum class ImageTab {
    Draw,
    Photo,
}

/** The shape of the image, as the size of its sketch. */
internal enum class ImageShape(val width: Float, val height: Float) {
    Square(SKETCH_SIDE, SKETCH_SIDE),
    Landscape(SKETCH_SIDE, SHORT_SIDE),
    Portrait(SHORT_SIDE, SKETCH_SIDE),
    ;

    val aspect: Float
        get() = width / height
}

/** Changes to a photo's light and color, each from -1 to 1. */
@Immutable
internal data class PhotoAdjust(val brightness: Float = 0f, val contrast: Float = 0f, val saturation: Float = 0f)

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

    /** The same item moved by [by]. */
    fun moved(by: Offset): SketchItem = when (this) {
        is Stroke -> copy(points = points.map { it + by })
        is Line -> copy(start = start + by, end = end + by)
        is Box -> copy(start = start + by, end = end + by)
        is Label -> copy(at = at + by)
    }
}

/** What undo and redo move between. */
@Immutable
internal data class ImageSnapshot(
    val items: List<SketchItem> = emptyList(),
    val photo: ArgbPhoto? = null,
    val transform: PhotoTransform = PhotoTransform(),
    val adjust: PhotoAdjust = PhotoAdjust(),
    val shape: ImageShape = ImageShape.Square,
    val look: Im4Look = Im4Look.Auto,
    /** The photo colors of the alternative picked, or 0 to leave the choice to the encoder. */
    val chosenColors: Int = 0,
) {
    val isEmpty: Boolean
        get() = items.isEmpty() && photo == null

    fun toSketch(): Im4Sketch = im4Sketch(shape.width, shape.height) {
        photo?.let {
            photo(it.argb, it.width, it.height)
            val crop = transform.crop(it, shape.aspect)
            photoCrop(crop.left, crop.top, crop.left + crop.width, crop.top + crop.height)
            photoAdjust(adjust.brightness, adjust.contrast, adjust.saturation)
        }
        items.forEach { add(it) }
    }

    /** The drawing alone, whose element numbers are the indexes of [items]. For hit tests and outlines. */
    fun itemsSketch(): Im4Sketch = im4Sketch(shape.width, shape.height) { items.forEach { add(it) } }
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

    /** [encoding] is what Send sends. [choices] are the encodings offered, [encoding] among them. */
    data class Fits(val encoding: Im4Encoding, val choices: List<Im4Encoding>, val refined: Boolean) : EncodeState {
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
    val tab: ImageTab = ImageTab.Draw,
    val tool: ImageTool = ImageTool.Pen,
    val argb: Int = BLACK,
    /** The color taken from the photo with the eyedropper. */
    val picked: Int? = null,
    val eyedropping: Boolean = false,
    val width: Float = WIDTH_MEDIUM,
    val fill: Boolean = false,
    /** The index in the sketch's items of the selected one. */
    val selected: Int? = null,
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
    /** An action that makes a new sketch, as one undo step. */
    sealed interface Edit : ImageAction {
        fun applyTo(sketch: ImageSnapshot): ImageSnapshot
    }

    data class Add(val item: SketchItem) : Edit {
        override fun applyTo(sketch: ImageSnapshot) = sketch.copy(items = sketch.items + item)
    }

    data class Transform(val transform: PhotoTransform) : Edit {
        override fun applyTo(sketch: ImageSnapshot) = sketch.copy(transform = transform)
    }

    data object RotatePhoto : Edit {
        override fun applyTo(sketch: ImageSnapshot) =
            sketch.copy(photo = sketch.photo?.rotated(), transform = PhotoTransform())
    }

    data class SetPhoto(val photo: ArgbPhoto) : Edit {
        override fun applyTo(sketch: ImageSnapshot) = RemovePhoto.applyTo(sketch).copy(photo = photo)
    }

    data object RemovePhoto : Edit {
        override fun applyTo(sketch: ImageSnapshot) = sketch.copy(
            photo = null,
            transform = PhotoTransform(),
            adjust = PhotoAdjust(),
            look = Im4Look.Auto,
            chosenColors = 0,
        )
    }

    data class Adjust(val adjust: PhotoAdjust) : Edit {
        override fun applyTo(sketch: ImageSnapshot) = sketch.copy(adjust = adjust)
    }

    /** Picking a look also gives the number of colors back to the encoder. */
    data class SetLook(val look: Im4Look) : Edit {
        override fun applyTo(sketch: ImageSnapshot) = sketch.copy(look = look, chosenColors = 0)
    }

    /** Keeps what is drawn centered. */
    data class SetShape(val shape: ImageShape) : Edit {
        override fun applyTo(sketch: ImageSnapshot): ImageSnapshot {
            val by = Offset((shape.width - sketch.shape.width) / 2, (shape.height - sketch.shape.height) / 2)
            return sketch.copy(shape = shape, items = sketch.items.map { it.moved(by) })
        }
    }

    data class Delete(val index: Int) : Edit {
        override fun applyTo(sketch: ImageSnapshot) =
            sketch.copy(items = sketch.items.filterIndexed { at, _ -> at != index })
    }

    data object Clear : Edit {
        override fun applyTo(sketch: ImageSnapshot) = ImageSnapshot(shape = sketch.shape)
    }

    data class SelectTab(val tab: ImageTab) : ImageAction

    data class SelectTool(val tool: ImageTool) : ImageAction

    data class SelectColor(val argb: Int) : ImageAction

    data class SelectWidth(val width: Float) : ImageAction

    data object ToggleFill : ImageAction

    data object ToggleEyedropper : ImageAction

    /** Takes the photo's color under [at], a point of the sketch. */
    data class Eyedrop(val at: Offset) : ImageAction

    data class Choose(val encoding: Im4Encoding) : ImageAction

    /** Selects the item at [at], a point of the sketch, or nothing when there is none. */
    data class SelectAt(val at: Offset) : ImageAction

    /** Selects the item [step] places on from the selected one. */
    data class StepSelection(val step: Int) : ImageAction

    /** Moves the selected item. Every [Drag] up to the next [DragEnd] is one undo step. */
    data class Drag(val by: Offset) : ImageAction

    data object DragEnd : ImageAction

    data object Undo : ImageAction

    data object Redo : ImageAction

    data object PhotoErrorShown : ImageAction
}
