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

import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.SamplingMode
import org.meshtastic.core.common.util.safeCatching

private const val BYTES_PER_PIXEL = 4
private const val BYTE_MASK = 0xFF
private const val GREEN_SHIFT = 8
private const val RED_SHIFT = 16
private const val ALPHA_SHIFT = 24
private const val ALPHA_BYTE = 3

internal actual fun decodePhoto(bytes: ByteArray, maxSide: Int): ArgbPhoto? {
    val image = safeCatching { Image.makeFromEncoded(bytes) }.getOrNull() ?: return null
    return try {
        scaledPhoto(image, minOf(1f, maxSide.toFloat() / maxOf(image.width, image.height)))
    } finally {
        image.close()
    }
}

// Skia's Image and Bitmap own native memory, so each is closed as soon as its pixels are copied out.
private fun scaledPhoto(image: Image, scale: Float): ArgbPhoto? {
    val width = maxOf(1, (image.width * scale).toInt())
    val height = maxOf(1, (image.height * scale).toInt())
    val info = ImageInfo(width, height, ColorType.BGRA_8888, ColorAlphaType.UNPREMUL)
    val bitmap = Bitmap()
    try {
        val pixmap = if (bitmap.allocPixels(info)) bitmap.peekPixels() else null
        val drawn = pixmap != null && image.scalePixels(pixmap, SamplingMode.LINEAR, false)
        val raw = if (drawn) bitmap.readPixels(info, width * BYTES_PER_PIXEL, 0, 0) else null
        return raw?.let { ArgbPhoto(width, height, it.toArgb(width * height)) }
    } finally {
        bitmap.close()
    }
}

private fun ByteArray.toArgb(count: Int): IntArray = IntArray(count) { index ->
    val at = index * BYTES_PER_PIXEL
    val blue = this[at].toInt() and BYTE_MASK
    val green = this[at + 1].toInt() and BYTE_MASK
    val red = this[at + 2].toInt() and BYTE_MASK
    val alpha = this[at + ALPHA_BYTE].toInt() and BYTE_MASK
    (alpha shl ALPHA_SHIFT) or (red shl RED_SHIFT) or (green shl GREEN_SHIFT) or blue
}
