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
package org.meshtastic.core.ui.devicemodel

import android.graphics.Bitmap
import org.meshtastic.core.model.ScreenColors
import org.meshtastic.proto.DisplayFrame
import org.meshtastic.sdk.DisplayImage

/**
 * MONO_VLSB only: byte `(y / 8) * width + x`, bit `y % 8`; [colors] replace the default ink of a frame that references
 * no palette.
 */
fun DisplayImage.toBitmap(colors: ScreenColors? = null): Bitmap? {
    if (
        format == DisplayFrame.Format.RGB565 || pixels.size < (height + PIXELS_PER_PAGE - 1) / PIXELS_PER_PAGE * width
    ) {
        return null
    }
    val panel = colors?.takeIf { paletteSignature == 0 }
    val on = panel?.on ?: PIXEL_ON
    val off = panel?.off ?: PIXEL_OFF
    val argb =
        IntArray(width * height) { i ->
            val x = i % width
            val y = i / width
            val set = pixels[(y / PIXELS_PER_PAGE) * width + x].toInt() and (1 shl (y % PIXELS_PER_PAGE)) != 0
            if (set) on else off
        }
    return Bitmap.createBitmap(argb, width, height, Bitmap.Config.ARGB_8888)
}

private const val PIXELS_PER_PAGE = 8
private const val PIXEL_ON = 0xFFE8F4FF.toInt()
private const val PIXEL_OFF = 0xFF05070A.toInt()
