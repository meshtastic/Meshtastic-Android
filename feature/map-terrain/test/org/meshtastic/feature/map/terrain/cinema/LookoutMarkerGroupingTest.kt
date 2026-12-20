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

import org.meshtastic.feature.map.terrain.cinema.LookoutMarkerGrouping.ViewPoint
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Apple's LookoutMarkerTests: markers clear each other by rising before they ever merge. */
class LookoutMarkerGroupingTest {
    private val grouping = LookoutMarkerGrouping

    @Test
    fun `a node below the view gets a marker at the bottom of it`() {
        assertEquals(grouping.center(grouping.LOWEST_MARKER_DEGREES), grouping.center(-30.0))
        assertEquals(grouping.LOWEST_MARKER_DEGREES, grouping.stemFoot(-30.0))
    }

    @Test
    fun `a marker that would cover one already placed rises a marker width`() {
        val markers = grouping.markers(listOf(ViewPoint(100.0, 0.0), ViewPoint(100.5, 0.0)))
        assertEquals(listOf(listOf(0), listOf(1)), markers.map { it.members })
        assertTrue(abs(markers[1].center - markers[0].center - grouping.MARKER_WIDTH_DEGREES) < 1e-9)
    }

    @Test
    fun `a raised marker takes the lowest height that is clear`() {
        val markers = grouping.markers(listOf(ViewPoint(100.0, 0.0), ViewPoint(101.0, 0.0), ViewPoint(102.2, 0.0)))
        assertEquals(listOf(listOf(0), listOf(1), listOf(2)), markers.map { it.members })
        assertEquals(grouping.center(0.0), markers[2].center)
    }

    @Test
    fun `nodes share a marker only when every height is taken`() {
        val markers = grouping.markers((0 until 4).map { ViewPoint(100 + it * 0.1, 0.0) })
        assertEquals(grouping.LEVELS, markers.size)
        assertEquals(listOf(0, 3), markers[0].members)
    }

    @Test
    fun `markers either side of the front are still close`() {
        val markers = grouping.markers(listOf(ViewPoint(359.5, 0.0), ViewPoint(0.5, 0.0)))
        assertTrue(markers[1].center > markers[0].center)
    }

    @Test
    fun `bearings a whole turn apart are the same bearing`() {
        assertEquals(5.0, grouping.azimuthGap(725.0, 0.0), 1e-9)
    }
}
