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
package org.meshtastic.feature.map.terrain

import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo

/**
 * Skia decode, shared by desktop, iOS and web; one bulk pixel read keeps web's per-call interop cost out of the loop.
 */
actual fun decodeTerrariumTile(webpBytes: ByteArray): ElevationTile {
    // Closed right away: a planner sweep decodes a hundred or more tiles, and native memory does not wait for the GC.
    val image = Image.makeFromEncoded(webpBytes)
    val bitmap = Bitmap()
    val width = image.width
    val height = image.height
    val rgba =
        try {
            // Unpremultiplied RGBA, explicitly: premultiplying by alpha would corrupt the elevation bits in the RGB
            // channels wherever a tile is not fully opaque, the same concern the Android actual guards with
            // inPremultiplied = false.
            val info = ImageInfo(width, height, ColorType.RGBA_8888, ColorAlphaType.UNPREMUL)
            check(bitmap.allocPixels(info)) {
                "Could not allocate a $width×$height bitmap for a decoded Terrarium tile"
            }
            check(image.readPixels(bitmap)) { "Could not read pixels from a decoded Terrarium tile" }
            checkNotNull(bitmap.readPixels(info, width * BYTES_PER_PIXEL)) { "Could not copy Terrarium tile pixels" }
        } finally {
            bitmap.close()
            image.close()
        }

    val elevations =
        FloatArray(width * height) { i ->
            val o = i * BYTES_PER_PIXEL
            terrariumElevationMeters(
                red = rgba[o].toInt() and COLOR_MASK,
                green = rgba[o + 1].toInt() and COLOR_MASK,
                blue = rgba[o + 2].toInt() and COLOR_MASK,
            )
        }
    return ElevationTile(width, height, elevations)
}

private const val BYTES_PER_PIXEL = 4
private const val COLOR_MASK = 0xFF
