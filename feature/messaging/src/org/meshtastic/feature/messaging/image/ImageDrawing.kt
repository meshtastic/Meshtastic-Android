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
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import org.meshtastic.kim4.Im4Align
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

private const val ARROW_TURN = 150.0 * PI / 180.0
private const val ARROW_HEAD_WIDTHS = 3

/** Draws the part [crop] of the source photo over the whole canvas. */
internal fun DrawScope.drawCrop(bitmap: ImageBitmap, crop: PhotoCrop) {
    drawImage(
        image = bitmap,
        srcOffset = IntOffset(crop.left.roundToInt(), crop.top.roundToInt()),
        srcSize = IntSize(crop.width.roundToInt(), crop.height.roundToInt()),
        dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()),
    )
}

/** Draws [item] as the sketch has it, before it is encoded. */
internal fun DrawScope.drawItem(item: SketchItem, scale: Float, measurer: TextMeasurer, sans: FontFamily?) {
    fun stroke(width: Float) = Stroke(width = width * scale, cap = StrokeCap.Square, join = StrokeJoin.Miter)

    when (item) {
        is SketchItem.Stroke -> {
            val path = pathThrough(item.points, scale)
            if (item.fill) {
                path.close()
                drawPath(path, Color(item.argb))
            }
            drawPath(path, Color(item.argb), style = stroke(item.width))
        }

        is SketchItem.Line -> {
            drawPath(pathThrough(listOf(item.start, item.end), scale), Color(item.argb), style = stroke(item.width))
            if (item.arrow) drawArrowHead(item, scale)
        }

        is SketchItem.Box -> {
            val bounds = Rect(item.start * scale, item.end * scale).normalized()
            val styles = listOfNotNull(stroke(item.width), Fill.takeIf { item.fill })
            styles.forEach {
                if (item.ellipse) {
                    drawOval(Color(item.argb), bounds.topLeft, Size(bounds.width, bounds.height), style = it)
                } else {
                    drawRect(Color(item.argb), bounds.topLeft, Size(bounds.width, bounds.height), style = it)
                }
            }
        }

        is SketchItem.Label -> drawLabel(item, scale, measurer, sans)
    }
}

private fun DrawScope.drawLabel(label: SketchItem.Label, scale: Float, measurer: TextMeasurer, sans: FontFamily?) {
    val align =
        when (label.align) {
            Im4Align.Left -> TextAlign.Left
            Im4Align.Center -> TextAlign.Center
            Im4Align.Right -> TextAlign.Right
        }
    val style =
        TextStyle(
            color = Color(label.argb),
            fontSize = (label.size * scale).toSp(),
            fontFamily = sans,
            textAlign = align,
        )
    val width = (label.boxWidth * scale).roundToInt().coerceAtLeast(1)
    val layout = measurer.measure(label.text, style, constraints = Constraints.fixedWidth(width))
    val at = label.at * scale
    if (label.boxArgb != 0) drawRect(Color(label.boxArgb), at, Size(width.toFloat(), layout.size.height.toFloat()))
    drawText(layout, topLeft = at)
}

private fun Rect.normalized() = Rect(minOf(left, right), minOf(top, bottom), maxOf(left, right), maxOf(top, bottom))

private fun pathThrough(points: List<Offset>, scale: Float): Path = Path().apply {
    val first = points.first() * scale
    moveTo(first.x, first.y)
    // A single point still has to paint a dot.
    points.forEach { lineTo(it.x * scale, it.y * scale) }
}

private fun DrawScope.drawArrowHead(line: SketchItem.Line, scale: Float) {
    val travel = atan2((line.end.y - line.start.y).toDouble(), (line.end.x - line.start.x).toDouble())
    listOf(travel + ARROW_TURN, travel - ARROW_TURN).forEach { angle ->
        val length = ARROW_HEAD_WIDTHS * line.width
        val tip = line.end + Offset((length * cos(angle)).toFloat(), (length * sin(angle)).toFloat())
        drawLine(Color(line.argb), line.end * scale, tip * scale, line.width * scale, StrokeCap.Square)
    }
}
