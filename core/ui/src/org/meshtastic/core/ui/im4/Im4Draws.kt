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

package org.meshtastic.core.ui.im4

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.sp
import org.meshtastic.kim4.Im4Align
import org.meshtastic.kim4.Im4Document
import org.meshtastic.kim4.Im4FontFamily
import org.meshtastic.kim4.Im4PathSink
import org.meshtastic.kim4.Im4Raster
import org.meshtastic.kim4.Im4Shape
import org.meshtastic.kim4.Im4Text
import kotlin.math.roundToInt

private typealias Draw = DrawScope.() -> Unit

/** The draw calls for [document] at [scale] pixels a cell. */
internal fun im4Draws(
    document: Im4Document,
    scale: Float,
    measurer: TextMeasurer,
    fontFamily: (Im4FontFamily) -> FontFamily,
): List<Draw> {
    if (scale <= 0f) return emptyList()
    val background: Draw = { drawRect(Color(document.backgroundArgb)) }
    return listOf(background) +
        document.figures.map { figure ->
            when (figure) {
                is Im4Shape -> shapeDraw(figure, scale)
                is Im4Raster -> rasterDraw(figure, scale)
                is Im4Text -> textDraw(figure, scale, document.height, measurer, fontFamily(figure.fontFamily))
            }
        }
}

// The points are scaled here, not the canvas: Android before API 28 blurs a path drawn through a scaled canvas.
private class ScaledPath(private val scale: Float) : Im4PathSink {
    val path = Path()

    override fun moveTo(x: Float, y: Float) = path.moveTo(x * scale, y * scale)

    override fun lineTo(x: Float, y: Float) = path.lineTo(x * scale, y * scale)

    override fun quadTo(controlX: Float, controlY: Float, x: Float, y: Float) =
        path.quadraticTo(controlX * scale, controlY * scale, x * scale, y * scale)

    override fun cubicTo(control1X: Float, control1Y: Float, control2X: Float, control2Y: Float, x: Float, y: Float) =
        path.cubicTo(
            control1X * scale,
            control1Y * scale,
            control2X * scale,
            control2Y * scale,
            x * scale,
            y * scale,
        )

    override fun close() = path.close()
}

private fun shapeDraw(shape: Im4Shape, scale: Float): Draw {
    val path = ScaledPath(scale).also(shape::trace).path
    // Miters to 4, which is Stroke's default.
    val stroke = Stroke(width = shape.strokeWidth * scale, cap = StrokeCap.Square)
    return {
        drawPath(path, Color(shape.fillArgb))
        drawPath(path, Color(shape.strokeArgb), style = stroke)
    }
}

private fun rasterDraw(raster: Im4Raster, scale: Float): Draw {
    val image = argbImageBitmap(raster.toArgbArray(), raster.width, raster.height)
    val topLeft = IntOffset((raster.x * scale).roundToInt(), (raster.y * scale).roundToInt())
    val size =
        IntSize(
            ((raster.x + raster.width) * scale).roundToInt() - topLeft.x,
            ((raster.y + raster.height) * scale).roundToInt() - topLeft.y,
        )
    return { drawImage(image, dstOffset = topLeft, dstSize = size, filterQuality = FilterQuality.None) }
}

private fun textDraw(
    text: Im4Text,
    scale: Float,
    imageHeight: Int,
    measurer: TextMeasurer,
    fontFamily: FontFamily,
): Draw {
    val style =
        TextStyle(
            fontSize = (text.fontSize * scale).sp,
            fontFamily = fontFamily,
            fontWeight = if (text.bold) FontWeight.Bold else FontWeight.Normal,
            fontStyle = if (text.italic) FontStyle.Italic else FontStyle.Normal,
        )
    // A density of one makes sp mean pixels: the text scales with the image, not with the reader's font size.
    val measure = { line: String ->
        measurer.measure(line, style, softWrap = false, maxLines = 1, density = Density(1f))
    }
    val lines = text.wrap { measure(it).multiParagraph.maxIntrinsicWidth / scale }
    val glyphs = Color(text.glyphArgb)
    val placed =
        lines
            .takeWhileIndexed { index -> text.y + index * text.lineHeight < imageHeight }
            .mapIndexed { index, line ->
                val layout = measure(line)
                val free = text.boxWidth * scale - layout.multiParagraph.maxIntrinsicWidth
                val indent =
                    when (text.align) {
                        Im4Align.Left -> 0f
                        Im4Align.Center -> free / 2
                        Im4Align.Right -> free
                    }
                val baseline = (text.y + index * text.lineHeight + text.baseline) * scale
                layout to Offset(text.x * scale + indent, baseline - layout.firstBaseline)
            }
    return {
        drawRect(
            color = Color(text.boxArgb),
            topLeft = Offset(text.x * scale, text.y * scale),
            size = Size(text.boxWidth * scale, lines.size * text.lineHeight * scale),
        )
        if (text.glyphArgb != 0) placed.forEach { (layout, topLeft) -> drawText(layout, glyphs, topLeft) }
    }
}

private inline fun <T> List<T>.takeWhileIndexed(predicate: (Int) -> Boolean): List<T> {
    var count = 0
    while (count < size && predicate(count)) count++
    return take(count)
}
