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

// Bands from meshtastic/design#53 rules 12 and 13.
class GasIndexTest {

    @Test
    fun `VOC bands change at 100 then 250 then 400`() {
        assertEquals(GasIndexSeverity.NORMAL, GasIndex.VOC.severity(1))
        assertEquals(GasIndexSeverity.NORMAL, GasIndex.VOC.severity(100))
        assertEquals(GasIndexSeverity.MODERATE, GasIndex.VOC.severity(101))
        assertEquals(GasIndexSeverity.MODERATE, GasIndex.VOC.severity(250))
        assertEquals(GasIndexSeverity.HIGH, GasIndex.VOC.severity(251))
        assertEquals(GasIndexSeverity.HIGH, GasIndex.VOC.severity(400))
        assertEquals(GasIndexSeverity.VERY_HIGH, GasIndex.VOC.severity(401))
        assertEquals(GasIndexSeverity.VERY_HIGH, GasIndex.VOC.severity(500))
    }

    @Test
    fun `NOx bands change at 20 then 150 then 300`() {
        assertEquals(GasIndexSeverity.NORMAL, GasIndex.NOX.severity(1))
        assertEquals(GasIndexSeverity.NORMAL, GasIndex.NOX.severity(20))
        assertEquals(GasIndexSeverity.MODERATE, GasIndex.NOX.severity(21))
        assertEquals(GasIndexSeverity.MODERATE, GasIndex.NOX.severity(150))
        assertEquals(GasIndexSeverity.HIGH, GasIndex.NOX.severity(151))
        assertEquals(GasIndexSeverity.HIGH, GasIndex.NOX.severity(300))
        assertEquals(GasIndexSeverity.VERY_HIGH, GasIndex.NOX.severity(301))
        assertEquals(GasIndexSeverity.VERY_HIGH, GasIndex.NOX.severity(500))
    }

    @Test
    fun `the bar and legend scales band a value as the text does`() {
        val scales = mapOf(GasIndex.VOC to IndexScale.Voc, GasIndex.NOX to IndexScale.Nox)
        for ((index, scale) in scales) {
            for (value in listOf(0, 20, 21, 100, 101, 150, 151, 250, 251, 300, 301, 400, 401, 500)) {
                assertEquals(index.severity(value).labelRes, scale.bandOf(value).label, "$index at $value")
            }
        }
    }

    @Test
    fun `a fractional index rounds before banding so the number shown matches its band`() {
        val shown = GasIndex.displayIndex(100.5f)
        assertEquals(101, shown)
        assertEquals(GasIndexSeverity.MODERATE, GasIndex.VOC.severity(shown!!))
    }

    @Test
    fun `a non-finite index from the radio is dropped instead of crashing the rounding`() {
        assertNull(GasIndex.displayIndex(Float.NaN))
        assertNull(GasIndex.displayIndex(Float.POSITIVE_INFINITY))
        assertNull(GasIndex.displayIndex(null))
    }

    @Test
    fun `a negative index is dropped and zero is kept`() {
        assertNull(GasIndex.displayIndex(-1f))
        assertEquals(0, GasIndex.displayIndex(0f))
    }
}
