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
package org.meshtastic.feature.xr

import org.meshtastic.feature.map.terrain.spatial.Vec2
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class TerrainContourLabelsTest {
    // Powers of two, so every distance along a line is exact.
    private val metrics =
        ContourLabelMetrics(
            height = 0.03125f,
            charWidth = 0.03125f,
            gap = 0.015625f,
            spacing = 0.25f,
            clearance = 0.0625f,
        )

    private fun line(elevation: Double, vararg points: Pair<Float, Float>) =
        ContourLine(elevation, points.map { Vec2(it.first, it.second) })

    private fun place(vararg lines: ContourLine, reach: Float = 4f) =
        ContourLabels.place(lines.toList(), ContourUnits.Metric, metrics, reach)

    @Test
    fun `labels start half a spacing in and stand a spacing apart along a line`() {
        val labels = place(line(50.0, 0f to 0f, 1f to 0f))

        assertEquals(
            listOf(Vec2(0.125f, 0f), Vec2(0.375f, 0f), Vec2(0.625f, 0f), Vec2(0.875f, 0f)),
            labels.map { it.center },
        )
        assertEquals(listOf("50"), labels.map { it.text }.distinct())
    }

    @Test
    fun `a label whose corner is past the rim is left out`() {
        // "50" is 0.0625 wide: the label at 0.375 reaches 0.40625, the next spot along the line is past 0.5.
        val labels = place(line(50.0, 0f to 0f, 1f to 0f), reach = 0.5f)

        assertEquals(listOf(0.125f, 0.375f), labels.map { it.center.x })
    }

    @Test
    fun `a line is cut for the width of its number and the clear space each side`() {
        val label = place(line(50.0, 0f to 0f, 1f to 0f)).first()

        // Half of "50" is 0.03125 and the gap 0.015625: 0.046875 each side of 0.125 along the line.
        assertEquals(0.078125f..0.171875f, label.gap(Vec2(0f, 0f), Vec2(1f, 0f)))
        // A line crossing it is cut for half the text's height and the gap, 0.03125 each side: 1/64 of a run of 2.
        assertEquals(0.484375f..0.515625f, label.gap(Vec2(0.125f, -1f), Vec2(0.125f, 1f)))
        assertNull(label.gap(Vec2(0f, 0.05f), Vec2(1f, 0.05f)), "a line 0.05 off passes clear")
    }

    @Test
    fun `a number is not set across a bend`() {
        // The first spot, 0.125 along, is the corner; the next, 0.1875 along, lies on the straight run south of it.
        val labels = place(line(50.0, 0f to 0f, 0.125f to 0f, 0.125f to 0.125f))

        assertEquals(listOf(Vec2(0.125f, 0.0625f)), labels.map { it.center })
    }

    @Test
    fun `a shorter line gets no label within the clearance of a longer line's`() {
        // "100" is 0.09375 wide, so with the clearance its box is 0.15625 wide: wider than the 0.125 left between the
        // boxes of the labels on the line 0.03125 north of it, which are 0.125 wide every 0.25.
        val near = line(100.0, 0f to 0.03125f, 0.9375f to 0.03125f)

        assertEquals(4, place(near).size)
        assertEquals(listOf("50"), place(line(50.0, 0f to 0f, 1f to 0f), near).map { it.text }.distinct())
    }

    @Test
    fun `a line that runs west is labeled to read from the south`() {
        val label = assertNotNull(place(line(50.0, 1f to 0f, 0f to 0f)).firstOrNull())

        assertEquals(1f, label.along.x, 1e-6f, "reads east")
        assertEquals(0f, label.along.y, 1e-6f)
        assertEquals(-1f, label.up.y, 1e-6f, "north is up")
    }

    @Test
    fun `lines spaced in feet are labeled in feet`() {
        assertEquals("500", ContourLabels.text(500 * 0.3048, ContourUnits.Imperial))
        assertEquals("1250", ContourLabels.text(1250.0, ContourUnits.Metric))
    }
}
