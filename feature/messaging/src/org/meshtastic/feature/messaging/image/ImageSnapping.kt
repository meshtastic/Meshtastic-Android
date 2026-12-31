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
import org.meshtastic.kim4.Im4StrokeShapeKind
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.withSign

private const val ANGLE_STEP = PI / 4

/** [point] after snapping, the guides it snapped to, and whether it was turned to a straight angle. */
internal data class Snapped(val point: Offset, val guides: List<SnapGuide> = emptyList(), val angled: Boolean = false)

private class Axis(val shift: Float, val guide: SnapGuide?)

/** The smallest move within [reach] that puts one of [values] on its target. */
private fun axis(vertical: Boolean, values: List<Pair<Float, Float>>, reach: Float): Axis {
    val nearest = values.minByOrNull { (value, target) -> abs(target - value) }
    return if (nearest != null && abs(nearest.second - nearest.first) <= reach) {
        Axis(nearest.second - nearest.first, SnapGuide(vertical, nearest.second))
    } else {
        Axis(0f, null)
    }
}

private fun targets(side: Float) = listOf(0f, side / 2, side)

/** How far to move [bounds] so that its center or an edge lines up with that of [frame]. */
internal fun snapBounds(bounds: Rect, frame: Size, reach: Float): Snapped {
    val x = axis(true, listOf(bounds.left, bounds.center.x, bounds.right).zip(targets(frame.width)), reach)
    val y = axis(false, listOf(bounds.top, bounds.center.y, bounds.bottom).zip(targets(frame.height)), reach)
    return Snapped(Offset(x.shift, y.shift), listOfNotNull(x.guide, y.guide))
}

private fun snapPoint(point: Offset, frame: Size, reach: Float): Snapped {
    val x = axis(true, targets(frame.width).map { point.x to it }, reach)
    val y = axis(false, targets(frame.height).map { point.y to it }, reach)
    return Snapped(point + Offset(x.shift, y.shift), listOfNotNull(x.guide, y.guide))
}

/** [to] turned about [from] to the nearest 45 degrees, when it is within [reach] of that or [always]. */
private fun straightAngle(from: Offset, to: Offset, reach: Float, always: Boolean): Offset? {
    val by = to - from
    val angle = (atan2(by.y.toDouble(), by.x.toDouble()) / ANGLE_STEP).roundToInt() * ANGLE_STEP
    val unit = Offset(cos(angle).toFloat(), sin(angle).toFloat())
    val off = abs(by.x * unit.y - by.y * unit.x)
    return (from + unit * (by.x * unit.x + by.y * unit.y)).takeIf { always || off <= reach }
}

private fun squared(from: Offset, to: Offset): Offset {
    val by = to - from
    val side = maxOf(abs(by.x), abs(by.y))
    return from + Offset(side.withSign(by.x), side.withSign(by.y))
}

/** Where the end of a [line] or a box dragged from [from] to [to] goes. [constrain] is a held Shift key. */
internal fun snapEnd(from: Offset, to: Offset, line: Boolean, constrain: Boolean, frame: Size, reach: Float): Snapped {
    val angled = if (line) straightAngle(from, to, reach, constrain) else null
    return when {
        angled != null -> Snapped(angled, angled = true)
        constrain && !line -> Snapped(squared(from, to))
        else -> snapPoint(to, frame, reach)
    }
}

/** Where handle number [handle] of [this], dragged to [to], goes. A stroke or caption keeps its proportions. */
internal fun SketchItem.snapHandle(
    handle: Int,
    to: Offset,
    bounds: Rect,
    constrain: Boolean,
    frame: Size,
    reach: Float,
): Snapped = when (this) {
    is SketchItem.Line -> snapEnd(if (handle == 0) end else start, to, true, constrain, frame, reach)

    is SketchItem.Box -> {
        val corners = handles(bounds)
        snapEnd(corners[(handle + 2) % corners.size], to, false, constrain, frame, reach)
    }

    is SketchItem.Stroke,
    is SketchItem.Label,
    -> Snapped(to)
}

/** The line or shape [stroke] nearly is, drawn as it was, or null. */
internal fun ImageSnapshot.straightened(stroke: SketchItem.Stroke): SketchItem? {
    val found = ImageSnapshot(shape = shape, items = listOf(stroke)).itemsSketch().strokeShape(0) ?: return null
    val start = Offset(found.startX, found.startY)
    val end = Offset(found.endX, found.endY)
    return when (found.kind) {
        Im4StrokeShapeKind.Line,
        Im4StrokeShapeKind.Arrow,
        ->
            SketchItem.Line(start, end, stroke.argb, stroke.width, found.kind == Im4StrokeShapeKind.Arrow)

        Im4StrokeShapeKind.Rectangle,
        Im4StrokeShapeKind.Ellipse,
        -> {
            val ellipse = found.kind == Im4StrokeShapeKind.Ellipse
            SketchItem.Box(start, end, stroke.argb, stroke.width, ellipse, stroke.fill)
        }
    }
}
