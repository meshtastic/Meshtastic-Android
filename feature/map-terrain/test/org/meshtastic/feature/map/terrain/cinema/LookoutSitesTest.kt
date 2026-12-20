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
package org.meshtastic.feature.map.terrain.cinema

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Summits are picked by prominence with apple's falling bar, and seen at their true bearing and drop. */
class LookoutSitesTest {

    @Test
    fun `mountain country keeps the 300 m bar`() {
        assertEquals(300f, LookoutSummitBar.bar(List(12) { 600f }))
        // Apple's rule counts a summit exactly on the bar as clearing it.
        assertEquals(300f, LookoutSummitBar.bar(List(10) { 300f }))
    }

    @Test
    fun `with only a few real mountains hills join them`() {
        val prominences = listOf(900f, 700f, 400f) + List(9) { 200f } + List(20) { 60f }
        assertEquals(150f, LookoutSummitBar.bar(prominences))
    }

    @Test
    fun `a lowland goes down to small hills then to any summit`() {
        assertEquals(50f, LookoutSummitBar.bar(List(15) { 80f }))
        assertEquals(0f, LookoutSummitBar.bar(listOf(20f, 10f)))
    }

    @Test
    fun `a lower top rises only from the saddle joining it to the higher one`() {
        // One row: 100 at column 0, a 40 saddle, a 70 top at column 4.
        val heights = floatArrayOf(100f, 60f, 40f, 55f, 70f, 20f)
        val peaks = LookoutPeaks.prominent(HighGrid(heights, BooleanArray(6) { true }, columns = 6, rows = 1))
        assertEquals(listOf(0, 4), peaks.map { it.index })
        assertEquals(100f, peaks[0].prominence)
        assertEquals(30f, peaks[1].prominence)
    }

    @Test
    fun `a far ridge at eye height drops below level with the curve of the Earth`() {
        val near = LookoutView.direction(bearing = LookoutView.FRONT_HEADING, distance = 10.0, rise = 0.0)
        assertTrue(abs(near.z + 1f) < 1e-6f && abs(near.y) < 1e-5f)
        // 74.5 km out the drop is 74500² / (2 · 7450000) = 372.5 m: about 0.286 degrees down.
        val far = LookoutView.direction(bearing = LookoutView.FRONT_HEADING + 90, distance = 74_500.0, rise = 0.0)
        assertTrue(abs(far.y - (-372.5 / 74_500.0).toFloat()) < 1e-4f)
        assertTrue(far.x > 0.99f)
    }
}
