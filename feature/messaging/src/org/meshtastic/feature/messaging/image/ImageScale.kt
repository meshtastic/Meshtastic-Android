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

/** [this] scaled about its center by [factor]. */
internal fun SketchItem.scaled(factor: Float, bounds: Rect, frame: Size): SketchItem = when (this) {
    is SketchItem.Line -> {
        val center = (start + end) / 2f
        val length = (end - start).getDistance()
        val applied = if (length > 0f) factor.coerceAtLeast(minOf(1f, MIN_SIZE / length)) else 1f
        copy(start = center + (start - center) * applied, end = center + (end - center) * applied)
    }

    is SketchItem.Box -> {
        val center = (start + end) / 2f
        val half = (end - start) / 2f
        val wide = half.x.scaledHalf(factor)
        val high = half.y.scaledHalf(factor)
        copy(start = center - Offset(wide, high), end = center + Offset(wide, high))
    }

    is SketchItem.Stroke -> scaledAbout(points.extent().center, factor)

    is SketchItem.Label -> {
        val center = bounds.center
        sized(size * factor, bounds, frame, fixed = center + (at - center) * sizeRatio(size * factor, frame))
    }
}

/** Half a box side scaled by [factor], keeping its direction and at least half the minimum. */
private fun Float.scaledHalf(factor: Float): Float {
    val scaled = kotlin.math.abs(this) * factor
    val least = minOf(kotlin.math.abs(this), MIN_SIZE / 2)
    return scaled.coerceAtLeast(least) * if (this < 0) -1 else 1
}

/** A stroke keeps its proportions, so only its longer side is held to the minimum. */
internal fun SketchItem.Stroke.scaledAbout(anchor: Offset, factor: Float): SketchItem.Stroke {
    val extent = points.extent()
    val longer = maxOf(extent.width, extent.height)
    if (longer == 0f) return this
    val applied = factor.coerceAtLeast(minOf(1f, MIN_SIZE / longer))
    return copy(points = points.map { anchor + (it - anchor) * applied })
}

/** What a caption's size is multiplied by when [wanted] is asked for, its box never wider than the sketch. */
private fun SketchItem.Label.sizeRatio(wanted: Float, frame: Size): Float {
    val widest = minOf(TEXT_MAX, size * frame.width / boxWidth).coerceAtLeast(TEXT_MIN)
    return wanted.coerceIn(TEXT_MIN, widest) / size
}

/** A caption at [wanted] size, its box following, with its corner at [fixed] unless that leaves the sketch. */
internal fun SketchItem.Label.sized(wanted: Float, bounds: Rect, frame: Size, fixed: Offset = at): SketchItem.Label {
    val ratio = sizeRatio(wanted, frame)
    val width = minOf(boxWidth * ratio, frame.width)
    val left = fixed.x.coerceIn(0f, frame.width - width)
    val top = fixed.y.coerceIn(0f, (frame.height - bounds.height * ratio).coerceAtLeast(0f))
    return copy(size = size * ratio, boxWidth = width, at = Offset(left, top), height = height * ratio)
}
