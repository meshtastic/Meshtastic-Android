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
import org.meshtastic.kim4.Im4Photo
import kotlin.concurrent.Volatile

/** A photo as unpremultiplied `0xAARRGGBB` pixels, row by row. */
internal class ArgbPhoto(val width: Int, val height: Int, val argb: IntArray) {
    /** The copy a sketch holds, made once however often the sketch is built. */
    val forSketch: Im4Photo by lazy { Im4Photo(argb, width, height) }
}

private class Turned(val source: ArgbPhoto, val quarterTurns: Int, val photo: ArgbPhoto)

/** This photo, or a smaller one with no side over [maxSide], each pixel the average of a block. */
internal fun ArgbPhoto.reduced(maxSide: Int): ArgbPhoto {
    val factor = (maxOf(width, height) + maxSide - 1) / maxSide
    if (factor <= 1) return this
    val outWidth = (width / factor).coerceAtLeast(1)
    val outHeight = (height / factor).coerceAtLeast(1)
    val across = minOf(factor, width)
    val down = minOf(factor, height)
    val out =
        IntArray(outWidth * outHeight) { index ->
            val sums = IntArray(CHANNELS)
            for (y in 0 until down) {
                for (x in 0 until across) {
                    val pixel = argb[(index / outWidth * factor + y) * width + index % outWidth * factor + x]
                    for (channel in 0 until CHANNELS) {
                        sums[channel] += pixel ushr channel * Byte.SIZE_BITS and CHANNEL_MASK
                    }
                }
            }
            sums.foldIndexed(0) { channel, pixel, sum -> pixel or (sum / (across * down) shl channel * Byte.SIZE_BITS) }
        }
    return ArgbPhoto(outWidth, outHeight, out)
}

private const val CHANNELS = 4
private const val CHANNEL_MASK = 0xFF

// One entry, so that undo history holds a count of turns instead of a turned copy a step.
@Volatile private var lastTurned: Turned? = null

/** The photo turned [quarterTurns] times 90 degrees clockwise. */
internal fun ArgbPhoto.turned(quarterTurns: Int): ArgbPhoto {
    if (quarterTurns == 0) return this
    val cached = lastTurned?.takeIf { it.source === this && it.quarterTurns == quarterTurns }
    return cached?.photo ?: turnedAnew(quarterTurns).also { lastTurned = Turned(this, quarterTurns, it) }
}

// One pass whatever the turn, as this can run during composition.
private fun ArgbPhoto.turnedAnew(quarterTurns: Int): ArgbPhoto = when (quarterTurns) {
    1 -> ArgbPhoto(height, width, IntArray(argb.size) { argb[(height - 1 - it % height) * width + it / height] })
    2 -> ArgbPhoto(width, height, IntArray(argb.size) { argb[argb.lastIndex - it] })
    else -> ArgbPhoto(height, width, IntArray(argb.size) { argb[it % height * width + width - 1 - it / height] })
}

internal fun forgetTurnedPhoto() {
    lastTurned = null
}

/** The part of a photo that fills the sketch, in the photo's pixels. */
internal data class PhotoCrop(val left: Float, val top: Float, val width: Float, val height: Float)

/** How the photo sits in the sketch: the crop's center as a fraction of the photo, and how far it is zoomed in. */
internal data class PhotoTransform(val zoom: Float = 1f, val centerX: Float = 0.5f, val centerY: Float = 0.5f) {
    /** The crop of the shape [aspect], width over height, kept inside the photo. */
    fun crop(photo: ArgbPhoto, aspect: Float): PhotoCrop {
        val width = minOf(photo.width.toFloat(), photo.height * aspect) / zoom
        val height = width / aspect
        val x = clampCenter(centerX, width / photo.width)
        val y = clampCenter(centerY, height / photo.height)
        return PhotoCrop(x * photo.width - width / 2, y * photo.height - height / 2, width, height)
    }

    /**
     * Zoomed by [zoomChange], then moved so that the picture follows a drag of ([panX], [panY]) canvas widths. The crop
     * stays inside the photo.
     */
    fun moved(photo: ArgbPhoto, aspect: Float, panX: Float, panY: Float, zoomChange: Float): PhotoTransform {
        val zoomed = (zoom * zoomChange).coerceIn(1f, MAX_ZOOM)
        val crop = copy(zoom = zoomed).crop(photo, aspect)
        return PhotoTransform(
            zoom = zoomed,
            centerX = clampCenter(centerX - panX * crop.width / photo.width, crop.width / photo.width),
            centerY = clampCenter(centerY - panY * crop.width / photo.height, crop.height / photo.height),
        )
    }

    // [share] is how much of the photo's side the crop takes, which rounding can put just over 1.
    private fun clampCenter(center: Float, share: Float): Float {
        val half = minOf(share, 1f) / 2
        return center.coerceIn(half, 1 - half)
    }

    companion object {
        const val MAX_ZOOM = 4f
    }
}

/** How much of the canvas one press moves the photo. */
private const val PAN_STEP = 0.1f

/** The photo moved one step in the [direction], or null when its edge is already there. */
internal fun ImageSnapshot.panned(direction: Offset): ImageAction.Transform? {
    val photo = turnedPhoto() ?: return null
    val to = transform.moved(photo, shape.aspect, direction.x * PAN_STEP, direction.y * PAN_STEP, zoomChange = 1f)
    return ImageAction.Transform(to).takeIf { to != transform }
}

/**
 * Decodes an image file to at most [maxSide] pixels on its long side, or returns null when this platform can't read it.
 * The EXIF orientation is applied.
 */
internal expect fun decodePhoto(bytes: ByteArray, maxSide: Int): ArgbPhoto?

private const val OPAQUE = 0xFF000000.toInt()

/** Takes the photo's color under [at], a point of the sketch, as the drawing color. */
internal fun ImageComposeUiState.eyedropped(at: Offset): ImageComposeUiState {
    val photo = sketch.turnedPhoto() ?: return this
    val crop = sketch.transform.crop(photo, sketch.shape.aspect)
    val x = (crop.left + at.x / sketch.shape.width * crop.width).toInt().coerceIn(0, photo.width - 1)
    val y = (crop.top + at.y / sketch.shape.height * crop.height).toInt().coerceIn(0, photo.height - 1)
    val color = photo.argb[y * photo.width + x] or OPAQUE
    return copy(picked = color).withColor(color)
}
