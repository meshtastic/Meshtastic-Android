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
package org.meshtastic.feature.settings.radio.component

import org.meshtastic.core.ui.util.formatFrequencyMhz
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class FrequencyOverrideInputTest {
    @Test
    fun blankInputClearsTheOverride() {
        assertEquals(0f, parseFrequencyOverride(""))
        assertEquals(0f, parseFrequencyOverride("   "))
    }

    @Test
    fun numberIsParsedAsMhz() {
        assertEquals(915.5f, parseFrequencyOverride("915.5"))
        assertEquals(869.441650f, parseFrequencyOverride("869.441650"))
    }

    @Test
    fun highPrecisionFrequencyRoundTripsWithoutRounding() {
        val parsed = parseFrequencyOverride("869.441650")!!
        val displayed = formatFrequencyMhz(parsed)
        assertEquals("869.44165", displayed)
        assertEquals(parsed, parseFrequencyOverride(displayed))
    }

    @Test
    fun partialDecimalIsNotCommitted() {
        assertNull(parseFrequencyOverride("-"))
    }
}
