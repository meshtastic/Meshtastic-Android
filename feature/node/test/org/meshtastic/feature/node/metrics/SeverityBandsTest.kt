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
package org.meshtastic.feature.node.metrics

import androidx.compose.ui.graphics.Color
import kotlin.test.Test
import kotlin.test.assertEquals

class SeverityBandsTest {

    private val bands =
        listOf(
            SeverityBand(0.0, 51.0, Color.Green, "good"),
            SeverityBand(51.0, 101.0, Color.Yellow, "fair"),
            SeverityBand(101.0, Double.POSITIVE_INFINITY, Color.Red, "bad"),
        )

    /** Vico does not clip decorations, so a band past the axis would paint over the rest of the screen. */
    @Test
    fun bands_are_cut_to_the_axis() {
        val visible = visibleBands(bands, minY = 60.0, maxY = 140.0)

        assertEquals(listOf("fair" to 60.0..101.0, "bad" to 101.0..140.0), visible.map { it.label to it.start..it.end })
    }
}
