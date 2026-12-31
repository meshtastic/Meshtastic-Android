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
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import org.meshtastic.kim4.Im4Align
import org.meshtastic.kim4.Im4Encoding
import org.meshtastic.kim4.Im4Look
import org.meshtastic.kim4.Im4Sketch
import org.meshtastic.kim4.Im4SketchBuilder
import org.meshtastic.kim4.im4Sketch

/** The long side of the sketch, in its own units. */
internal const val SKETCH_SIDE = 320f

private const val SHORT_SIDE = 240f

/** How far from an element a tap still selects it, in sketch units. */
internal const val SELECT_SLOP = 12f

internal const val WIDTH_THIN = 4f
internal const val WIDTH_MEDIUM = 10f
internal const val WIDTH_THICK = 20f

internal const val TEXT_SMALL = 24f
internal const val TEXT_MEDIUM = 36f
internal const val TEXT_LARGE = 56f

private const val BLACK = 0xFF000000.toInt()

/** The most colors of each band the encoder offers alternatives from. */
private val COLOR_BANDS = listOf(2, 4, 8, 16)

/** Which band of color counts [colors] is in. */
internal fun colorBand(colors: Int): Int = COLOR_BANDS.indexOfFirst { colors <= it }

/** The encoding of [band], or the first one, which is the winner, when that band is not offered. */
internal fun List<Im4Encoding>.ofBand(band: Int?): Im4Encoding? =
    firstOrNull { colorBand(it.photoColors) == band } ?: firstOrNull()

/**
 * The thumbnail row for these encodings, few colors to many so that none swaps places. A band of [previous] that these
 * do not offer keeps its thumbnail.
 */
internal fun List<Im4Encoding>.inRow(previous: List<Im4Encoding> = emptyList()): List<Im4Encoding> {
    val bands = map { colorBand(it.photoColors) }
    return (this + previous.filter { colorBand(it.photoColors) !in bands }).sortedBy { it.photoColors }
}

internal enum class ImageTool {
    Select,
    Pen,
    Line,
    Arrow,
    Rectangle,
    Ellipse,
    Text,
    Photo,
}

private val SHAPE_TOOLS = setOf(ImageTool.Line, ImageTool.Arrow, ImageTool.Rectangle, ImageTool.Ellipse)

internal val ImageTool.isShape: Boolean
    get() = this in SHAPE_TOOLS

/** Whether a drag with [this] makes a new item. */
internal val ImageTool.draws: Boolean
    get() = this == ImageTool.Pen || isShape

/** A line across the image that a drag has snapped to, [at] sketch units from its left or top edge. */
@Immutable internal data class SnapGuide(val vertical: Boolean, val at: Float)

/** The photo controls that are open. */
internal enum class PhotoGroup {
    Look,
    Crop,
    Adjust,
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

/** What undo and redo move between. */
@Immutable
internal data class ImageSnapshot(
    val items: List<SketchItem> = emptyList(),
    val photo: ArgbPhoto? = null,
    /** How many quarter turns clockwise [photo] is shown at. */
    val quarterTurns: Int = 0,
    val transform: PhotoTransform = PhotoTransform(),
    val adjust: PhotoAdjust = PhotoAdjust(),
    val shape: ImageShape = ImageShape.Square,
    val look: Im4Look = Im4Look.Automatic,
    /** The color band of the alternative picked, or null to show the encoder's winner. */
    val band: Int? = null,
) {
    val isEmpty: Boolean
        get() = items.isEmpty() && photo == null

    fun turnedPhoto(): ArgbPhoto? = photo?.turned(quarterTurns)

    /** Whether [other] encodes to the same choices: they differ at most in which one is picked. */
    fun sameImage(other: ImageSnapshot): Boolean = copy(band = null) == other.copy(band = null)

    /** Whether [other] places the same part of the same photo. */
    fun sameFraming(other: ImageSnapshot): Boolean = photo === other.photo &&
        quarterTurns == other.quarterTurns &&
        transform == other.transform &&
        shape == other.shape

    fun toSketch(): Im4Sketch = im4Sketch(shape.width, shape.height) {
        turnedPhoto()?.let {
            photo(it.forSketch)
            val crop = transform.crop(it, shape.aspect)
            photoCrop(crop.left, crop.top, crop.left + crop.width, crop.top + crop.height)
            photoAdjust(adjust.brightness, adjust.contrast, adjust.saturation)
        }
        items.forEach { add(it) }
    }

    /** The drawing alone, whose element numbers are the indexes of [items]. For hit tests and outlines. */
    fun itemsSketch(): Im4Sketch = im4Sketch(shape.width, shape.height) { items.forEach { add(it) } }

    val frame: Size
        get() = Size(shape.width, shape.height)

    /** What the item at [index] covers, strokes and all. */
    fun boundsOf(index: Int): Rect {
        val item = items[index]
        if (item is SketchItem.Label) return Rect(item.at, Size(item.boxWidth, item.height))
        return itemsSketch().boundsOf(index).let { Rect(it.left, it.top, it.right, it.bottom) }
    }

    /** The topmost item near [at], or null. A caption covers what [captionBounds] says. */
    fun itemAt(at: Offset, captionBounds: (Int) -> Rect = ::boundsOf): Int? =
        items.indices.lastOrNull { covers(it, at, captionBounds) }

    /** Whether [at] is near the item at [index] itself: its line, its filled inside, or a caption's box. */
    fun covers(index: Int, at: Offset, captionBounds: (Int) -> Rect = ::boundsOf): Boolean {
        val item = items[index]
        return if (item is SketchItem.Label) {
            captionBounds(index).inflate(SELECT_SLOP).contains(at)
        } else {
            im4Sketch(shape.width, shape.height) { add(item) }.elementAt(at.x, at.y, SELECT_SLOP) >= 0
        }
    }
}

/** A caption being typed on the canvas. [index] is the item being edited, or null for a new one. */
@Immutable internal data class Typing(val index: Int?, val anchor: Offset, val draft: SketchItem.Label)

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

    /** [encoding] is what Send sends. */
    data class Fits(val encoding: Im4Encoding, val refined: Boolean) : EncodeState {
        override val preview: Im4Encoding
            get() = encoding
    }

    data class TooBig(val closest: Im4Encoding?) : EncodeState {
        override val preview: Im4Encoding?
            get() = closest
    }
}

@Immutable
internal data class ImageComposeUiState(
    val maxBytes: Int,
    val sketch: ImageSnapshot = ImageSnapshot(),
    val encode: EncodeState = EncodeState.Empty,
    /** The encodings last offered for the photo, the winner first. */
    val offered: List<Im4Encoding> = emptyList(),
    /** The thumbnail row. It stays while the next encode runs. */
    val choices: List<Im4Encoding> = emptyList(),
    /** Whether the photo's framing has changed since the last result, so the canvas shows the source instead. */
    val showSource: Boolean = false,
    val tool: ImageTool = ImageTool.Pen,
    /** The shape tool last used. */
    val shapeTool: ImageTool = ImageTool.Rectangle,
    val argb: Int = BLACK,
    /** The color taken from the photo with the eyedropper. */
    val picked: Int? = null,
    val eyedropping: Boolean = false,
    val width: Float = WIDTH_MEDIUM,
    val fill: Boolean = false,
    /** The index in the sketch's items of the selected one. */
    val selected: Int? = null,
    val textSize: Float = TEXT_MEDIUM,
    val textBackground: Boolean = false,
    /** Whether the user has turned the caption background on or off, which then holds over a photo too. */
    val textBackgroundChosen: Boolean = false,
    val textAlign: Im4Align = Im4Align.Left,
    val typing: Typing? = null,
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val photoLoading: Boolean = false,
    val photoUnreadable: Boolean = false,
    val sending: Boolean = false,
    /** Send was pressed and waits for the encode to fit. */
    val sendQueued: Boolean = false,
    val guides: List<SnapGuide> = emptyList(),
    val sendFailed: Boolean = false,
    /** "Save draft" could not keep the work, so the editor stays. */
    val saveFailed: Boolean = false,
    val sent: Boolean = false,
    val photoGroup: PhotoGroup = PhotoGroup.Look,
    val looks: LookPreviews = LookPreviews(),
    val canSaveDraft: Boolean = false,
    /** The stored draft is still being read, and an edit made now would replace it. */
    val restoring: Boolean = false,
    /** A draft was opened, so leaving has to write it back or delete it. */
    val hasDraft: Boolean = false,
    /** The draft is dealt with and the editor can go. */
    val closed: Boolean = false,
) {
    /** What the item at [index] covers on the canvas. */
    fun boundsOf(index: Int): Rect = encodedCaptionBounds(index) ?: sketch.boundsOf(index)

    /** The topmost item near [at], by the same rectangles as [boundsOf]. */
    fun itemAt(at: Offset): Int? = sketch.itemAt(at, ::boundsOf)

    val canSend: Boolean
        get() {
            val something = !sketch.isEmpty || typing?.draft?.text?.isNotBlank() == true
            return something && !sending && !sendQueued && encode !is EncodeState.TooBig
        }

    val photoMode: Boolean
        get() = tool == ImageTool.Photo

    /** Whether a new caption gets a background. */
    val newCaptionBackground: Boolean
        get() = textBackground || (!textBackgroundChosen && sketch.photo != null)

    /** The item that takes the most bytes of an image that is too big, or null when removing none would help. */
    val heaviest: Int?
        get() {
            val bytes = (encode as? EncodeState.TooBig)?.closest?.elementBytes.orEmpty()
            return bytes.indices.maxByOrNull { bytes[it] }?.takeIf { bytes[it] > 0 && it in sketch.items.indices }
        }

    /** Whether the canvas draws the sketch itself, since nothing encoded shows it yet. */
    val showItems: Boolean
        get() = encode is EncodeState.Working || (encode is EncodeState.TooBig && encode.closest == null)

    /** The offered encoding that is marked as picked. */
    val marked: Im4Encoding?
        get() =
            (encode as? EncodeState.Fits)?.encoding
                ?: choices.firstOrNull { colorBand(it.photoColors) == sketch.band }
                ?: offered.firstOrNull()
}
