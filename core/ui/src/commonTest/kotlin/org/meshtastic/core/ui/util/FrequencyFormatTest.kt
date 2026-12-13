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
import kotlin.test.Test
import kotlin.test.assertEquals

class FrequencyFormatTest {
    @Test
    fun preservesPrecisionBeyondThreeDecimalsWithoutTrailingZeros() {
        assertEquals("869.44165", formatFrequencyMhz(869.441650f))
        assertEquals("869.525", formatFrequencyMhz(869.525f))
        assertEquals("906.875", formatFrequencyMhz(906.875f))
        assertEquals("433.175", formatFrequencyMhz(433.175f))
        assertEquals("869.4", formatFrequencyMhz(869.4f))
    }

    @Test
    fun omitsTrailingZerosForWholeNumbersAndZero() {
        assertEquals("0", formatFrequencyMhz(0f))
        assertEquals("0", formatFrequencyMhz(-0f))
        assertEquals("915", formatFrequencyMhz(915f))
        assertEquals("2403", formatFrequencyMhz(2403f))
    }

    @Test
    fun formatsSmallNonScientificAndNonFiniteValues() {
        assertEquals("0.0001", formatFrequencyMhz(0.0001f))
        assertEquals("0.000123456", formatFrequencyMhz(0.000123456f))
        assertEquals("-0.000123456", formatFrequencyMhz(-0.000123456f))
        assertEquals("10000000", formatFrequencyMhz(10_000_000f))
        assertEquals("—", formatFrequencyMhz(Float.NaN))
        assertEquals("—", formatFrequencyMhz(Float.POSITIVE_INFINITY))
        assertEquals("—", formatFrequencyMhz(Float.NEGATIVE_INFINITY))
    }

    @Test
    fun roundTripsStoredFloatLosslessly() {
        val values =
            listOf(
                0f,
                0.000123456f,
                -0.000123456f,
                433.175f,
                869.4f,
                869.441650f,
                869.525f,
                906.875f,
                915.5f,
                2403f,
                2412f,
                10_000_000f,
            )
        for (value in values) {
            val formatted = formatFrequencyMhz(value)
            val parsed = NumberFormatter.parseDecimalOrNull(formatted)?.toFloat()
            assertEquals(value, parsed, "Failed round-trip for $value (formatted as $formatted)")
        }
    }
}
