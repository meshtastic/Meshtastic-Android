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
@file:Suppress("MagicNumber")

package org.meshtastic.core.im4

/** Reads bits least significant first within each byte. */
internal abstract class LsbBits(private val bytes: ByteArray, start: Int) {
    private val limit = bytes.size * 8
    protected var index = start * 8
        private set

    val remaining: Int
        get() = limit - index

    fun bits(count: Int): Int {
        if (count > remaining) invalid("Unexpected end of bits")
        var value = 0
        for (shift in 0 until count) {
            value = value or ((bytes[index shr 3].toInt() shr (index and 7) and 1) shl shift)
            index++
        }
        return value
    }

    fun bit(): Boolean = bits(1) != 0

    abstract fun varUint(): Long

    /** 0 + 2 bits, 10 + 4 bits, 110 + 8 bits, 111 + varuint. */
    open fun compactUint(): Long = when {
        !bit() -> bits(2).toLong()
        !bit() -> bits(4) + 4L
        !bit() -> bits(8) + 20L
        else -> varUint()
    }

    /** Width and height, 1..256. Each size has one valid encoding. */
    fun dimensions(): Pair<Int, Int> {
        val mode = bits(2)
        val width: Int
        val height: Int
        val canonical: Boolean
        if (mode == 0) {
            width = bits(6) + 1
            height = width
            canonical = true
        } else if (mode == 1) {
            width = bits(5) + 1
            height = bits(5) + 1
            canonical = width != height
        } else if (mode == 2) {
            width = bits(6) + 1
            height = bits(6) + 1
            canonical = width != height && maxOf(width, height) > 32
        } else if (!bit()) {
            width = bits(8) + 1
            height = width
            canonical = width > 64
        } else {
            width = bits(8) + 1
            height = bits(8) + 1
            canonical = width != height && maxOf(width, height) > 64
        }
        if (!canonical) invalid("Non-canonical dimensions")
        return width to height
    }

    protected fun requireZeroPadding() {
        while (remaining > 0) if (bit()) invalid("Non-zero padding")
    }
}

/** The document's reader, whose integers have one valid encoding each. */
internal class DocumentBits(bytes: ByteArray) : LsbBits(bytes, 0) {
    override fun varUint(): Long {
        var result = 0L
        for (i in 0 until 5) {
            val byte = bits(8)
            result = result or ((byte and 0x7f).toLong() shl (7 * i))
            if (byte and 0x80 == 0) {
                if (i > 0 && byte == 0) invalid("Non-canonical varuint")
                if (result <= 275) invalid("Non-canonical compact uint")
                return result
            }
        }
        invalid("Varuint is too long")
    }

    fun finish() {
        if (remaining >= 8) invalid("Bytes after the document")
        requireZeroPadding()
    }
}

/** The raster body's reader. */
internal class RasterBits(body: ByteArray) : LsbBits(body, 1) {
    override fun varUint(): Long {
        var result = 0L
        for (i in 0 until 5) {
            val byte = bits(8)
            result = result or ((byte and 0x7f).toLong() shl (7 * i))
            if (byte and 0x80 == 0) return result
        }
        invalid("Varuint is too long")
    }

    /** A value in 0..[max]. */
    fun range(max: Int): Int {
        if (max < 0) invalid("Invalid range limit")
        val value = if (max <= 7) bits(bitLength(max)).toLong() else compactUint()
        if (value > max) invalid("Range value exceeds its limit")
        return value.toInt()
    }

    /** As [range] with a shorter escape. The format leaves a [max] of 7 or less unchecked, so callers check. */
    fun bounded(max: Int): Int {
        if (max < 0) invalid("Invalid bounded limit")
        if (max <= 7) return bits(bitLength(max))
        val value =
            when {
                !bit() -> bits(2)
                !bit() -> bits(4) + 4
                !bit() -> bits(8) + 20
                max < 276 -> invalid("Invalid bounded escape")
                else -> bits(bitLength(max - 276)) + 276
            }
        if (value > max) invalid("Bounded value exceeds its limit")
        return value
    }

    fun signed(): Long {
        val encoded = compactUint()
        return if (encoded and 1L == 0L) encoded / 2 else -((encoded + 1) / 2)
    }

    fun finish() {
        if (remaining >= 8) invalid("Trailing raster bytes")
        requireZeroPadding()
    }
}
