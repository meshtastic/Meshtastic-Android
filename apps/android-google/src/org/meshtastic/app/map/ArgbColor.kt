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
package org.meshtastic.app.map

import kotlin.math.roundToInt

private const val ALPHA_SHIFT = 24
private const val RED_SHIFT = 16
private const val GREEN_SHIFT = 8
private const val CHANNEL_MASK = 0xFF
private const val BITS_PER_CHANNEL = 8
private const val HEX_RADIX = 16
private const val HEX_LENGTH_RGB_SHORT = 4
private const val HEX_LENGTH_RGBA_SHORT = 5
private const val HEX_DIGITS_RGB = 6
private const val HEX_DIGITS_RGBA = 8

private const val OPAQUE_BLACK = 0xFF000000.toInt()
private const val DARK_GRAY = 0xFF444444.toInt()
private const val GRAY = 0xFF888888.toInt()
private const val LIGHT_GRAY = 0xFFCCCCCC.toInt()
private const val WHITE = 0xFFFFFFFF.toInt()
private const val RED = 0xFFFF0000.toInt()
private const val GREEN = 0xFF00FF00.toInt()
private const val BLUE = 0xFF0000FF.toInt()
private const val YELLOW = 0xFFFFFF00.toInt()
private const val CYAN = 0xFF00FFFF.toInt()
private const val MAGENTA = 0xFFFF00FF.toInt()
private const val MAROON = 0xFF800000.toInt()
private const val NAVY = 0xFF000080.toInt()
private const val OLIVE = 0xFF808000.toInt()
private const val PURPLE = 0xFF800080.toInt()
private const val SILVER = 0xFFC0C0C0.toInt()
private const val TEAL = 0xFF008080.toInt()

/**
 * ARGB `Int` math with the semantics of `android.graphics.Color`, so styling runs on the plain JVM. [parse] follows
 * AOSP's `Color.parseColor` for names, and CSS Color 4 for hex, as MapLibre reads it: `#RGB`, `#RGBA`, `#RRGGBB` (alpha
 * forced to FF) or `#RRGGBBAA`, so one GeoJSON file draws the same on both map flavors.
 */
internal object ArgbColor {
    const val BLACK: Int = OPAQUE_BLACK
    const val TRANSPARENT: Int = 0
    const val OPAQUE: Int = CHANNEL_MASK

    fun alpha(color: Int): Int = color ushr ALPHA_SHIFT

    fun red(color: Int): Int = (color shr RED_SHIFT) and CHANNEL_MASK

    fun green(color: Int): Int = (color shr GREEN_SHIFT) and CHANNEL_MASK

    fun blue(color: Int): Int = color and CHANNEL_MASK

    fun argb(alpha: Int, red: Int, green: Int, blue: Int): Int =
        (alpha shl ALPHA_SHIFT) or (red shl RED_SHIFT) or (green shl GREEN_SHIFT) or blue

    /** [color] with its alpha replaced by [opacity] (clamped to 0..1) of full. */
    fun withAlpha(color: Int, opacity: Float): Int =
        argb((opacity.coerceIn(0f, 1f) * OPAQUE).roundToInt(), red(color), green(color), blue(color))

    /** [color] with its own alpha multiplied by [opacity] (clamped to 0..1). */
    fun scaleAlpha(color: Int, opacity: Float): Int =
        argb((alpha(color) * opacity.coerceIn(0f, 1f)).roundToInt(), red(color), green(color), blue(color))

    /**
     * Throws [IllegalArgumentException] for an empty string, an unknown name, or hex of any length but 3, 4, 6 or 8.
     */
    fun parse(value: String): Int {
        require(value.isNotEmpty()) { "Unknown color" }
        if (value[0] != '#') return requireNotNull(NAMED[value.lowercase()]) { "Unknown color" }
        val shorthand = value.length == HEX_LENGTH_RGB_SHORT || value.length == HEX_LENGTH_RGBA_SHORT
        val hex = if (shorthand) value.drop(1).map { "$it$it" }.joinToString("") else value.drop(1)
        require(
            (hex.length == HEX_DIGITS_RGB || hex.length == HEX_DIGITS_RGBA) &&
                hex.all { it.digitToIntOrNull(HEX_RADIX) != null },
        ) {
            "Unknown color"
        }
        val digits = hex.toLong(HEX_RADIX).toInt()
        // #RRGGBBAA: the alpha is the low byte, where Android's packed int keeps it in the high one.
        return if (hex.length == HEX_DIGITS_RGB) {
            digits or OPAQUE_BLACK
        } else {
            ((digits and CHANNEL_MASK) shl ALPHA_SHIFT) or (digits ushr BITS_PER_CHANNEL)
        }
    }

    private val NAMED: Map<String, Int> =
        mapOf(
            "black" to OPAQUE_BLACK,
            "darkgray" to DARK_GRAY,
            "gray" to GRAY,
            "lightgray" to LIGHT_GRAY,
            "white" to WHITE,
            "red" to RED,
            "green" to GREEN,
            "blue" to BLUE,
            "yellow" to YELLOW,
            "cyan" to CYAN,
            "magenta" to MAGENTA,
            "aqua" to CYAN,
            "fuchsia" to MAGENTA,
            "darkgrey" to DARK_GRAY,
            "grey" to GRAY,
            "lightgrey" to LIGHT_GRAY,
            "lime" to GREEN,
            "maroon" to MAROON,
            "navy" to NAVY,
            "olive" to OLIVE,
            "purple" to PURPLE,
            "silver" to SILVER,
            "teal" to TEAL,
        )
}
