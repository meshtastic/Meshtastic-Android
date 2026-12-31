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

private const val CORNERS = 4

/**
 * The points that resize [this]: the ends of a line, the corners of a shape or stroke, and the far corner of a caption,
 * whose extent is [bounds]. A dot has none.
 */
internal fun SketchItem.handles(bounds: Rect): List<Offset> = when (this) {
    is SketchItem.Line -> listOf(start, end)
    is SketchItem.Box -> corners(Rect(start, end).sorted())
    is SketchItem.Stroke -> points.extent().let { if (it.width > 0 || it.height > 0) corners(it) else emptyList() }
    is SketchItem.Label -> listOf(bounds.bottomRight)
}

private fun corners(rect: Rect) = listOf(rect.topLeft, rect.topRight, rect.bottomRight, rect.bottomLeft)

private fun Rect.sorted() = Rect(minOf(left, right), minOf(top, bottom), maxOf(left, right), maxOf(top, bottom))

internal fun List<Offset>.extent() = Rect(minOf { it.x }, minOf { it.y }, maxOf { it.x }, maxOf { it.y })

/** [this] with handle number [handle] dragged to [to]. [frame] is the size of the sketch. */
internal fun SketchItem.resized(handle: Int, to: Offset, bounds: Rect, frame: Size): SketchItem = when (this) {
    is SketchItem.Line ->
        if (handle == 0) {
            copy(start = awayFrom(end, to, start))
        } else {
            copy(end = awayFrom(start, to, end))
        }

    is SketchItem.Box -> {
        val corners = corners(Rect(start, end).sorted())
        val anchor = corners[(handle + 2) % CORNERS]
        val from = corners[handle]
        // Each side stops at the minimum rather than passing through the anchor.
        copy(start = anchor, end = Offset(side(anchor.x, from.x, to.x), side(anchor.y, from.y, to.y)))
    }

    is SketchItem.Stroke -> {
        val corners = corners(points.extent())
        val anchor = corners[(handle + 2) % CORNERS]
        scaledAbout(anchor, along(corners[handle] - anchor, to - anchor))
    }

    is SketchItem.Label -> {
        val anchor = bounds.topLeft
        sized(size * along(bounds.bottomRight - anchor, to - anchor), bounds, frame, fixed = at)
    }
}

/** How far along [diagonal] the point [reached] is, as a factor. */
private fun along(diagonal: Offset, reached: Offset): Float {
    val square = diagonal.x * diagonal.x + diagonal.y * diagonal.y
    return if (square > 0f) (reached.x * diagonal.x + reached.y * diagonal.y) / square else 1f
}

private fun side(anchor: Float, from: Float, to: Float): Float {
    val direction = if (from < anchor) -1 else 1
    return anchor + direction * ((to - anchor) * direction).coerceAtLeast(MIN_SIZE)
}

/** The end of a line from [other] dragged to [to], no closer than the minimum. */
private fun awayFrom(other: Offset, to: Offset, was: Offset): Offset {
    val reach = (to - other).getDistance()
    if (reach >= MIN_SIZE) return to
    val toward = if (reach > 0f) to - other else was - other
    val length = toward.getDistance()
    return if (length > 0f) other + toward * (MIN_SIZE / length) else other + Offset(MIN_SIZE, 0f)
}
