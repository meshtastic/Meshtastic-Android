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
import okio.Buffer
import org.meshtastic.core.common.util.safeCatching
import org.meshtastic.kim4.Im4Align
import org.meshtastic.kim4.Im4Look

private const val MAGIC = 0x494D3444
private const val VERSION = 1

/** The longest side of a kept photo. The image takes far fewer cells, even zoomed all the way in. */
private const val DRAFT_PHOTO_SIDE = 1024

private const val QUARTER_TURNS = 4
private const val MAX_ITEMS = 10_000
private const val MAX_POINTS = 100_000

private const val STROKE = 0
private const val LINE = 1
private const val BOX = 2
private const val LABEL = 3

// Stored codes are spelled out, so that reordering an enum cannot change what a kept draft means.
private val ImageShape.code: Int
    get() =
        when (this) {
            ImageShape.Square -> 0
            ImageShape.Landscape -> 1
            ImageShape.Portrait -> 2
        }

private val Im4Look.code: Int
    get() =
        when (this) {
            Im4Look.Automatic -> 0
            Im4Look.Photo -> 1
            Im4Look.Graphic -> 2
            Im4Look.LineArt -> 3
            Im4Look.BlackAndWhite -> 4
            Im4Look.Dithered -> 5
        }

private val Im4Align.code: Int
    get() =
        when (this) {
            Im4Align.Left -> 0
            Im4Align.Center -> 1
            Im4Align.Right -> 2
        }

/** [sketch] as the bytes of a draft, its photo reduced. */
internal fun encodeDraft(sketch: ImageSnapshot): ByteArray {
    val buffer = Buffer()
    buffer.writeInt(MAGIC).writeByte(VERSION)
    buffer.writeByte(sketch.shape.code).writeByte(sketch.look.code).writeByte(sketch.quarterTurns)
    buffer.writeInt(sketch.band ?: -1)
    with(sketch.transform) { buffer.writeFloats(zoom, centerX, centerY) }
    with(sketch.adjust) { buffer.writeFloats(brightness, contrast, saturation) }
    buffer.writeInt(sketch.items.size)
    sketch.items.forEach { buffer.writeItem(it) }
    val photo = sketch.photo?.reduced(DRAFT_PHOTO_SIDE)
    buffer.writeInt(photo?.width ?: 0).writeInt(photo?.height ?: 0)
    photo?.argb?.forEach { buffer.writeInt(it) }
    return buffer.readByteArray()
}

/** The sketch [bytes] hold, or null when they are damaged or of another version. */
internal fun decodeDraft(bytes: ByteArray): ImageSnapshot? = safeCatching {
    val buffer = Buffer().write(bytes)
    require(buffer.readInt() == MAGIC && buffer.readByte().toInt() == VERSION)
    val shape = buffer.readByte().toInt().let { code -> ImageShape.entries.first { it.code == code } }
    val look = buffer.readByte().toInt().let { code -> Im4Look.entries.first { it.code == code } }
    val quarterTurns = buffer.readByte().toInt()
    require(quarterTurns in 0 until QUARTER_TURNS)
    val band = buffer.readInt().takeIf { it >= 0 }
    val transform = PhotoTransform(buffer.readFloatValue(), buffer.readFloatValue(), buffer.readFloatValue())
    require(transform.zoom in 1f..PhotoTransform.MAX_ZOOM)
    val adjust = PhotoAdjust(buffer.readFloatValue(), buffer.readFloatValue(), buffer.readFloatValue())
    val items = List(buffer.readCount(MAX_ITEMS)) { buffer.readItem() }
    val photo = buffer.readPhoto()
    require(buffer.exhausted())
    ImageSnapshot(items, photo, quarterTurns, transform, adjust, shape, look, band)
}
    .getOrNull()

private fun Buffer.writeFloats(vararg values: Float) = values.forEach { writeInt(it.toRawBits()) }

private fun Buffer.readFloatValue(): Float = Float.fromBits(readInt()).also { require(it.isFinite()) }

private fun Buffer.readPoint() = Offset(readFloatValue(), readFloatValue())

private fun Buffer.readFlag() = readByte().toInt() != 0

private fun Buffer.writeFlag(flag: Boolean) = writeByte(if (flag) 1 else 0)

private fun Buffer.readCount(max: Int) = readInt().also { require(it in 0..max) }

private fun Buffer.writeItem(item: SketchItem) {
    when (item) {
        is SketchItem.Stroke -> {
            writeByte(STROKE).writeInt(item.argb)
            writeFloats(item.width)
            writeFlag(item.fill).writeInt(item.points.size)
            item.points.forEach { writeFloats(it.x, it.y) }
        }

        is SketchItem.Line -> {
            writeByte(LINE).writeInt(item.argb)
            writeFloats(item.start.x, item.start.y, item.end.x, item.end.y, item.width)
            writeFlag(item.arrow)
        }

        is SketchItem.Box -> {
            writeByte(BOX).writeInt(item.argb)
            writeFloats(item.start.x, item.start.y, item.end.x, item.end.y, item.width)
            writeFlag(item.ellipse).writeFlag(item.fill)
        }

        is SketchItem.Label -> {
            writeByte(LABEL).writeInt(item.argb)
            val text = item.text.encodeToByteArray()
            writeInt(text.size).write(text)
            writeFloats(item.at.x, item.at.y, item.size, item.boxWidth, item.height)
            writeInt(item.boxArgb).writeByte(item.align.code)
        }
    }
}

private fun Buffer.readItem(): SketchItem {
    val kind = readByte().toInt()
    val argb = readInt()
    return when (kind) {
        STROKE -> {
            val width = readFloatValue()
            val fill = readFlag()
            SketchItem.Stroke(List(readCount(MAX_POINTS)) { readPoint() }, argb, width, fill)
        }

        LINE -> SketchItem.Line(readPoint(), readPoint(), argb, readFloatValue(), readFlag())

        BOX -> SketchItem.Box(readPoint(), readPoint(), argb, readFloatValue(), readFlag(), readFlag())

        LABEL -> {
            val text = readByteArray(readCount(MAX_POINTS).toLong()).decodeToString()
            val at = readPoint()
            val size = readFloatValue()
            val boxWidth = readFloatValue()
            val height = readFloatValue()
            val boxArgb = readInt()
            val align = readByte().toInt().let { code -> Im4Align.entries.first { it.code == code } }
            SketchItem.Label(text, at, size, argb, boxArgb, boxWidth, align, height)
        }

        else -> error("Unknown item $kind")
    }
}

private fun Buffer.readPhoto(): ArgbPhoto? {
    val width = readCount(DRAFT_PHOTO_SIDE)
    val height = readCount(DRAFT_PHOTO_SIDE)
    if (width == 0 || height == 0) return null
    require(size >= width.toLong() * height * Int.SIZE_BYTES)
    return ArgbPhoto(width, height, IntArray(width * height) { readInt() })
}
