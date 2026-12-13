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

private const val MAX_FREQUENCY_DECIMALS = 6

/**
 * [mhz] as the LoRa frequency fields show it: dot separator, no grouping, and no unnecessary trailing zeros, preserving
 * the stored [Float] precision without rounding to three decimals.
 */
fun formatFrequencyMhz(mhz: Float): String = when {
    mhz.isNaN() || mhz.isInfinite() -> NumberFormatter.formatInvariant(mhz, 0)

    mhz == 0f -> "0"

    else -> {
        val raw = mhz.toString()
        val decimal =
            if ('E' in raw || 'e' in raw) {
                NumberFormatter.formatInvariant(mhz, MAX_FREQUENCY_DECIMALS)
            } else {
                raw
            }
        if ('.' in decimal) decimal.trimEnd('0').trimEnd('.') else decimal
    }
}
