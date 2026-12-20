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
package org.meshtastic.feature.map.terrain.spatial

import kotlin.test.Test
import kotlin.test.assertEquals

class HeardTrackerTest {
    private fun node(id: Long, lastHeard: Int) = SpatialNodeSnapshot(id, LatLon(0.0, 0.0)).copy(lastHeard = lastHeard)

    @Test
    fun `only a node whose last heard time changed counts and a first sighting does not`() {
        val tracker = HeardTracker()

        assertEquals(emptyList(), tracker.heardAgain(listOf(node(1, 10), node(2, 10))))
        assertEquals(emptyList(), tracker.heardAgain(listOf(node(1, 10), node(2, 10))))
        assertEquals(listOf(2L), tracker.heardAgain(listOf(node(1, 10), node(2, 20), node(3, 5))))
    }
}
