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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.meshtastic.kim4.Im4Align

/** Nothing is resized below this, in sketch units. */
internal const val MIN_SIZE = 8f

internal const val TEXT_MIN = 12f
internal const val TEXT_MAX = 72f

private const val BLACK_ARGB = 0xFF000000.toInt()
private const val WHITE_ARGB = 0xFFFFFFFF.toInt()

private const val HALF_LUMINANCE = 0.5f

internal const val LINE_HEIGHT = 1.209f

/** The box behind a caption of color [argb]: black or white, whichever it shows on. */
internal fun captionBox(argb: Int): Int = if (Color(argb).luminance() > HALF_LUMINANCE) BLACK_ARGB else WHITE_ARGB

/** One thing drawn, in sketch units. */
@Immutable
internal sealed interface SketchItem {
    val argb: Int

    data class Stroke(val points: List<Offset>, override val argb: Int, val width: Float, val fill: Boolean) :
        SketchItem

    data class Line(val start: Offset, val end: Offset, override val argb: Int, val width: Float, val arrow: Boolean) :
        SketchItem

    /** A rectangle or ellipse between two opposite corners. */
    data class Box(
        val start: Offset,
        val end: Offset,
        override val argb: Int,
        val width: Float,
        val ellipse: Boolean,
        val fill: Boolean,
    ) : SketchItem

    data class Label(
        val text: String,
        val at: Offset,
        val size: Float,
        override val argb: Int,
        val boxArgb: Int,
        val boxWidth: Float,
        val align: Im4Align,
        /** As laid out here. kim4 only estimates it, and it is not part of the encoded image. */
        val height: Float = size * LINE_HEIGHT,
    ) : SketchItem
}

/** The line width of [this], or null for a caption, which has none. */
internal val SketchItem.lineWidth: Float?
    get() =
        when (this) {
            is SketchItem.Stroke -> width
            is SketchItem.Line -> width
            is SketchItem.Box -> width
            is SketchItem.Label -> null
        }

/** Whether [this] is filled, or null for an item that cannot be. */
internal val SketchItem.filled: Boolean?
    get() =
        when (this) {
            is SketchItem.Stroke -> fill

            is SketchItem.Box -> fill

            is SketchItem.Line,
            is SketchItem.Label,
            -> null
        }

internal fun SketchItem.recolored(color: Int): SketchItem = when (this) {
    is SketchItem.Stroke -> copy(argb = color)
    is SketchItem.Line -> copy(argb = color)
    is SketchItem.Box -> copy(argb = color)
    is SketchItem.Label -> copy(argb = color, boxArgb = if (boxArgb != 0) captionBox(color) else 0)
}

internal fun SketchItem.widened(width: Float): SketchItem = when (this) {
    is SketchItem.Stroke -> copy(width = width)
    is SketchItem.Line -> copy(width = width)
    is SketchItem.Box -> copy(width = width)
    is SketchItem.Label -> this
}

internal fun SketchItem.withFill(fill: Boolean): SketchItem = when (this) {
    is SketchItem.Stroke -> copy(fill = fill)

    is SketchItem.Box -> copy(fill = fill)

    is SketchItem.Line,
    is SketchItem.Label,
    -> this
}

/** The same item moved by [by]. */
internal fun SketchItem.moved(by: Offset): SketchItem = when (this) {
    is SketchItem.Stroke -> copy(points = points.map { it + by })
    is SketchItem.Line -> copy(start = start + by, end = end + by)
    is SketchItem.Box -> copy(start = start + by, end = end + by)
    is SketchItem.Label -> copy(at = at + by)
}
