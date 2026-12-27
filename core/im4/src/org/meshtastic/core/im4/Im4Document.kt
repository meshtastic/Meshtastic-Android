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

enum class Im4Profile(internal val colors: IntArray?, internal val indices: IntArray?, internal val blackEntry: Int) {
    Mono(MONO_COLORS, null, 1),
    Master4(MASTER4_COLORS, null, 3),
    Master8(MASTER8_COLORS, null, 2),
    Master16(MASTER16_COLORS, null, 2),
    Master32(MASTER32_COLORS, null, 3),
    Master64(MASTER64_COLORS, null, 7),
    Grayscale16(GRAYSCALE16_COLORS, null, 15),
    Grayscale32(GRAYSCALE32_COLORS, null, 31),
    Grayscale8(GRAYSCALE8_COLORS, null, 7),
    DynamicGlobal8(null, DYNAMIC_8_INDICES, 63),
    DynamicGlobal16(null, DYNAMIC_16_INDICES, 63),
    DynamicGlobal32(null, DYNAMIC_32_INDICES, 63),
    DynamicGlobal64(null, DYNAMIC_64_INDICES, 63),
    DynamicGlobal128(null, DYNAMIC_128_INDICES, 63),
    DynamicGlobal256(null, DYNAMIC_256_INDICES, 63),
    DynamicGlobal512(null, DYNAMIC_512_INDICES, 63),
    Rgb4096(null, null, 0),
    ;

    /** Number of color references the profile has. */
    internal val size: Int = colors?.size ?: indices?.size ?: 4096

    internal val whiteEntry: Int = if (colors == null && indices == null) 0xfff else 0

    internal val isDynamic: Boolean = indices != null

    internal val isGrayscale: Boolean
        get() = this == Grayscale8 || this == Grayscale16 || this == Grayscale32

    /** Bits in a color reference. */
    internal val colorBits: Int = maxOf(1, bitLength(size - 1))

    /** The palette entry [ref] names, or null when it is outside the profile. */
    internal fun entryOfRef(ref: Int): Int? = if (ref !in 0 until size) null else indices?.get(ref) ?: ref

    internal fun hasEntry(entry: Int): Boolean = indices?.contains(entry) ?: (entry in 0 until size)

    /** The opaque ARGB color of a palette [entry]. */
    fun argb(entry: Int): Int {
        val rgb =
            when {
                colors != null -> colors[entry]
                indices != null -> GLOBAL_512[entry]
                else -> ((entry shr 8) * 17 shl 16) or ((entry shr 4 and 15) * 17 shl 8) or ((entry and 15) * 17)
            }
        return rgb or (0xff shl 24)
    }
}

data class Im4Point(val x: Int, val y: Int) {
    internal fun moved(dx: Int, dy: Int) = Im4Point(x + dx, y + dy)
}

/** [fill] and [stroke] index [Im4Document.palette]; null draws none. */
data class Im4Style(val fill: Int?, val stroke: Int?, val strokeWidth: Int)

enum class Im4Align {
    Left,
    Center,
    Right,
}

enum class Im4FontFamily {
    Sans,
    Serif,
    Monospace,
}

data class Im4Font(
    val family: Im4FontFamily = Im4FontFamily.Sans,
    val bold: Boolean = false,
    val italic: Boolean = false,
)

sealed interface Im4Figure {
    /** A raster layer: [pixels] are profile palette entries, row by row, and [transparent] is one of them. */
    class Raster(
        val x: Int,
        val y: Int,
        val width: Int,
        val height: Int,
        val pixels: IntArray,
        val transparent: Int?,
    ) : Im4Figure

    sealed interface Styled : Im4Figure {
        val style: Im4Style
    }

    data class Dot(override val style: Im4Style, val point: Im4Point) : Styled

    data class Line(override val style: Im4Style, val start: Im4Point, val end: Im4Point) : Styled

    /** A parallelogram, or the ellipse inside it, given by three corners. */
    data class Area(
        override val style: Im4Style,
        val ellipse: Boolean,
        val first: Im4Point,
        val second: Im4Point,
        val third: Im4Point,
    ) : Styled

    data class Path(override val style: Im4Style, val points: List<Im4Point>, val closed: Boolean) : Styled

    data class Wave(
        override val style: Im4Style,
        val start: Im4Point,
        val end: Im4Point,
        val depth: Int,
        val closed: Boolean,
    ) : Styled

    /** A null [width] runs to the right edge. */
    data class Text(
        override val style: Im4Style,
        val origin: Im4Point,
        val width: Int?,
        val fontSize: Int,
        val align: Im4Align,
        val text: String,
        val font: Im4Font,
    ) : Styled

    data class Group(override val style: Im4Style, val figures: List<Styled>) : Styled
}

/** A decoded im4 image. [palette] holds profile entries; [background] indexes it, or is null when transparent. */
class Im4Document(
    val width: Int,
    val height: Int,
    val profile: Im4Profile,
    val palette: List<Int>,
    val background: Int?,
    val initialStyle: Im4Style,
    val figures: List<Im4Figure>,
)

sealed interface Im4Result {
    class Decoded(val document: Im4Document) : Im4Result

    /** Damaged, or not an im4 document. */
    class Invalid(val reason: String) : Im4Result

    /** Uses a mode, command or profile this decoder does not know. */
    class Unsupported(val reason: String) : Im4Result
}

object Im4 {
    /** Decodes the bytes of one `PacketMedia.im4` or `MapLayer.im4` field. Never throws on bad input. */
    fun decode(bytes: ByteArray): Im4Result = try {
        Im4Result.Decoded(DocumentDecoder(DocumentBits(bytes)).decode())
    } catch (e: Im4Exception) {
        if (e.unsupported) Im4Result.Unsupported(e.reason) else Im4Result.Invalid(e.reason)
    }
}

internal class Im4Exception(val reason: String, val unsupported: Boolean = false) : Exception(reason)

internal fun invalid(reason: String): Nothing = throw Im4Exception(reason)

internal fun unsupported(reason: String): Nothing = throw Im4Exception(reason, unsupported = true)

internal fun bitLength(value: Int): Int = Int.SIZE_BITS - value.countLeadingZeroBits()
