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

/** A photo as unpremultiplied `0xAARRGGBB` pixels, row by row. */
internal class ArgbPhoto(val width: Int, val height: Int, val argb: IntArray) {
    /** The photo turned 90 degrees clockwise. */
    fun rotated(): ArgbPhoto {
        val turned = IntArray(argb.size) { index -> argb[(height - 1 - index % height) * width + index / height] }
        return ArgbPhoto(height, width, turned)
    }
}

/** The square part of a photo that fills the sketch, in the photo's pixels. */
internal data class PhotoCrop(val left: Float, val top: Float, val side: Float)

/** How the photo sits in the sketch: the crop's center as a fraction of the photo, and how far it is zoomed in. */
internal data class PhotoTransform(val zoom: Float = 1f, val centerX: Float = 0.5f, val centerY: Float = 0.5f) {
    fun crop(photo: ArgbPhoto): PhotoCrop {
        val side = minOf(photo.width, photo.height) / zoom
        return PhotoCrop(centerX * photo.width - side / 2, centerY * photo.height - side / 2, side)
    }

    /**
     * Zoomed by [zoomChange], then moved so that the picture follows a drag of ([panX], [panY]) canvas widths. The crop
     * stays inside the photo.
     */
    fun moved(photo: ArgbPhoto, panX: Float, panY: Float, zoomChange: Float): PhotoTransform {
        val zoomed = (zoom * zoomChange).coerceIn(1f, MAX_ZOOM)
        val side = minOf(photo.width, photo.height) / zoomed
        val halfX = side / 2 / photo.width
        val halfY = side / 2 / photo.height
        return PhotoTransform(
            zoom = zoomed,
            centerX = (centerX - panX * side / photo.width).coerceIn(halfX, 1 - halfX),
            centerY = (centerY - panY * side / photo.height).coerceIn(halfY, 1 - halfY),
        )
    }

    companion object {
        const val MAX_ZOOM = 4f
    }
}

/**
 * Decodes an image file to at most [maxSide] pixels on its long side, or returns null when this platform can't read it.
 * Android applies the EXIF orientation; the other targets do not.
 */
internal expect fun decodePhoto(bytes: ByteArray, maxSide: Int): ArgbPhoto?
