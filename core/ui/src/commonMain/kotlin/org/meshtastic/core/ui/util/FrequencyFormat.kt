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
package org.meshtastic.core.ui.util

import org.meshtastic.core.common.util.NumberFormatter

/**
 * [mhz] as the LoRa frequency fields show it: dot separator, no grouping, and no unnecessary trailing zeros, preserving
 * the stored [Float] precision without rounding to three decimals.
 */
fun formatFrequencyMhz(mhz: Float): String = when {
    mhz.isNaN() || mhz.isInfinite() -> NumberFormatter.formatInvariant(mhz, 0)

    mhz == 0f -> "0"

    else -> {
        val raw = mhz.toString()
        val decimal = if ('E' in raw || 'e' in raw) expandScientificNotation(raw) else raw
        if ('.' in decimal) decimal.trimEnd('0').trimEnd('.') else decimal
    }
}

private fun expandScientificNotation(raw: String): String {
    val expIndex = raw.indexOfFirst { it == 'E' || it == 'e' }
    val mantissa = raw.substring(0, expIndex)
    val exponent = raw.substring(expIndex + 1).toInt()
    val sign = if (mantissa.startsWith('-')) "-" else ""
    val unsigned = mantissa.removePrefix("-")
    val dotIndex = unsigned.indexOf('.')
    val digits = if (dotIndex >= 0) unsigned.replace(".", "") else unsigned
    val newDot = (if (dotIndex >= 0) dotIndex else unsigned.length) + exponent
    return when {
        newDot <= 0 -> "${sign}0.${"0".repeat(-newDot)}$digits"
        newDot >= digits.length -> "$sign$digits${"0".repeat(newDot - digits.length)}"
        else -> "$sign${digits.substring(0, newDot)}.${digits.substring(newDot)}"
    }
}
