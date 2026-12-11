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
package org.meshtastic.core.ui.component

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

// Bands from firmware#12611's device screen: 1-150 normal, 151-300 Elevated, 301-500 High.
class VocSeverityTest {

    @Test
    fun `VOC bands change at the firmware screen thresholds`() {
        assertEquals(VocSeverity.NORMAL, VocSeverity.fromIndex(100))
        assertEquals(VocSeverity.NORMAL, VocSeverity.fromIndex(150))
        assertEquals(VocSeverity.ELEVATED, VocSeverity.fromIndex(151))
        assertEquals(VocSeverity.ELEVATED, VocSeverity.fromIndex(300))
        assertEquals(VocSeverity.HIGH, VocSeverity.fromIndex(301))
        assertEquals(VocSeverity.HIGH, VocSeverity.fromIndex(500))
    }

    @Test
    fun `a fractional index rounds before banding so the number shown matches its band`() {
        val shown = VocSeverity.displayIndex(150.5f)
        assertEquals(151, shown)
        assertEquals(VocSeverity.ELEVATED, VocSeverity.fromIndex(shown!!))
    }

    @Test
    fun `a non-finite index from the radio is dropped instead of crashing the rounding`() {
        assertNull(VocSeverity.displayIndex(Float.NaN))
        assertNull(VocSeverity.displayIndex(Float.POSITIVE_INFINITY))
        assertNull(VocSeverity.displayIndex(null))
    }

    @Test
    fun `a negative index is dropped and zero is kept`() {
        assertNull(VocSeverity.displayIndex(-1f))
        assertEquals(0, VocSeverity.displayIndex(0f))
    }
}
