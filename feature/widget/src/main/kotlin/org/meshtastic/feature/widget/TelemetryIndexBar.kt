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
package org.meshtastic.feature.widget

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import androidx.compose.ui.graphics.toArgb
import org.meshtastic.core.ui.component.IndexScale

/**
 * [value] on [scale]'s gradient bar with a dot at the value, as node details draws it. Glance has no canvas, so the bar
 * is a bitmap the tile scales to fit, which keeps the dot round.
 */
internal fun indexBarBitmap(scale: IndexScale, value: Int): Bitmap {
    val bitmap = Bitmap.createBitmap(BAR_WIDTH_PX, BAR_HEIGHT_PX, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val stops = scale.gradientStops()
    val barHeight = BAR_HEIGHT_PX / 2f
    val top = (BAR_HEIGHT_PX - barHeight) / 2
    val radius = BAR_HEIGHT_PX / 2f
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    paint.shader =
        LinearGradient(
            radius,
            0f,
            BAR_WIDTH_PX - radius,
            0f,
            stops.map { it.second.toArgb() }.toIntArray(),
            stops.map { it.first }.toFloatArray(),
            Shader.TileMode.CLAMP,
        )
    canvas.drawRoundRect(RectF(0f, top, BAR_WIDTH_PX.toFloat(), top + barHeight), barHeight / 2, barHeight / 2, paint)
    val x = (scale.fraction(value) * BAR_WIDTH_PX).coerceIn(radius, BAR_WIDTH_PX - radius)
    val dot = Paint(Paint.ANTI_ALIAS_FLAG)
    dot.color = android.graphics.Color.WHITE
    canvas.drawCircle(x, radius, radius, dot)
    dot.color = scale.bandOf(value).color.toArgb()
    canvas.drawCircle(x, radius, radius * DOT_FRACTION, dot)
    return bitmap
}

private const val BAR_WIDTH_PX = 240
private const val BAR_HEIGHT_PX = 24
private const val DOT_FRACTION = 0.7f
