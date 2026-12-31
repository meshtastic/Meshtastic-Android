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

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.media.ExifInterface
import android.os.Build
import org.meshtastic.core.common.util.safeCatching
import java.io.ByteArrayInputStream
import java.nio.ByteBuffer

private const val QUARTER_TURN = 90f
private const val HALF_TURN = 180f

internal actual fun decodePhoto(bytes: ByteArray, maxSide: Int): ArgbPhoto? {
    val bitmap =
        safeCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                decodeOriented(bytes, maxSide)
            } else {
                decodeByTag(bytes, maxSide)
            }
        }
            .getOrNull() ?: return null
    val argb = IntArray(bitmap.width * bitmap.height)
    bitmap.getPixels(argb, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
    return ArgbPhoto(bitmap.width, bitmap.height, argb).also { bitmap.recycle() }
}

@androidx.annotation.RequiresApi(Build.VERSION_CODES.P)
private fun decodeOriented(bytes: ByteArray, maxSide: Int): Bitmap =
    ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(bytes))) { decoder, info, _ ->
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        decoder.setTargetSampleSize(sampleSize(info.size.width, info.size.height, maxSide))
    }

/** BitmapFactory ignores the EXIF orientation, so it is read and applied here. */
private fun decodeByTag(bytes: ByteArray, maxSide: Int): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    val options =
        BitmapFactory.Options().apply {
            inSampleSize = sampleSize(bounds.outWidth, bounds.outHeight, maxSide)
        }
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)?.turnedUpright(orientationMatrix(bytes))
}

private fun Bitmap.turnedUpright(turn: Matrix?): Bitmap = if (turn == null) {
    this
} else {
    Bitmap.createBitmap(this, 0, 0, width, height, turn, true).also { if (it !== this) recycle() }
}

/** What turns the stored pixels upright, or null when they already are. */
private fun orientationMatrix(bytes: ByteArray): Matrix? {
    val orientation = safeCatching {
        ExifInterface(ByteArrayInputStream(bytes))
            .getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
    }
        .getOrDefault(ExifInterface.ORIENTATION_NORMAL)
    return Matrix()
        .apply {
            when (orientation) {
                ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> postScale(-1f, 1f)

                ExifInterface.ORIENTATION_ROTATE_180 -> postRotate(HALF_TURN)

                ExifInterface.ORIENTATION_FLIP_VERTICAL -> postScale(1f, -1f)

                ExifInterface.ORIENTATION_TRANSPOSE -> {
                    postRotate(QUARTER_TURN)
                    postScale(-1f, 1f)
                }

                ExifInterface.ORIENTATION_ROTATE_90 -> postRotate(QUARTER_TURN)

                ExifInterface.ORIENTATION_TRANSVERSE -> {
                    postRotate(-QUARTER_TURN)
                    postScale(-1f, 1f)
                }

                ExifInterface.ORIENTATION_ROTATE_270 -> postRotate(-QUARTER_TURN)
            }
        }
        .takeUnless { it.isIdentity }
}

/** The smallest power of two that brings both sides to [maxSide] or less. */
private fun sampleSize(width: Int, height: Int, maxSide: Int): Int {
    var sample = 1
    while (maxOf(width, height) / sample > maxSide) sample *= 2
    return sample
}
