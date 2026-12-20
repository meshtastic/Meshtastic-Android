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
package org.meshtastic.feature.xr.showcase

import org.meshtastic.feature.map.terrain.spatial.LatLon
import org.meshtastic.feature.map.terrain.spatial.SpatialNodeSnapshot
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The order is apple's `ShowcaseNodeOrdering`; the cell color is its `texel`, worked by hand. */
class ShowcaseNodeOrderTest {
    private fun node(id: Long, lastHeard: Int = 0, favorite: Boolean = false, radio: Boolean = false) =
        SpatialNodeSnapshot(
            id,
            LatLon(0.0, 0.0),
            isConnectedRadio = radio,
            isFavorite = favorite,
            lastHeard = lastHeard,
        )

    @Test
    fun `the connected radio comes first then favorites then the most recently heard then never heard`() {
        val nodes =
            listOf(
                node(5),
                node(4, lastHeard = 100),
                node(3, lastHeard = 200),
                node(2, favorite = true),
                node(9, radio = true),
            )
        assertEquals(listOf(9L, 2L, 3L, 4L, 5L), ShowcaseNodeOrder.order(nodes).map { it.id })
    }

    @Test
    fun `nodes heard at the same time go by node number and the list stops at the limit`() {
        val nodes = listOf(node(7, lastHeard = 50), node(6, lastHeard = 50), node(8, lastHeard = 10))
        assertEquals(listOf(6L, 7L), ShowcaseNodeOrder.order(nodes, limit = 2).map { it.id })
    }

    @Test
    fun `a node last heard before the online window goes offline on the rack without a new snapshot`() {
        val rack =
            ShowcaseNodeOrder.rackNodes(listOf(node(1, lastHeard = 100), node(2, lastHeard = 300)), onlineSince = 200)
        assertEquals(listOf(false, true), rack.map { it.isOnline })
    }

    // Online: 1.0 x 0.9. Offline: (1.0 x 0.3 + 0.5 x 0.7) x 0.3 = 0.195, and a zero channel (0.5 x 0.7) x 0.3 = 0.105.
    @Test
    fun `an online cell is lit and an offline one is dim and mostly gray`() {
        val red = 0xFFFF0000.toInt()
        assertNear(listOf(0.9f, 0f, 0f), ShowcaseRackColors.cell(red, isOnline = true).toList())
        assertNear(listOf(0.195f, 0.105f, 0.105f), ShowcaseRackColors.cell(red, isOnline = false).toList())
    }

    private fun assertNear(expected: List<Float>, actual: List<Float>) {
        assertEquals(expected.size, actual.size, "expected $expected, was $actual")
        expected.zip(actual).forEach { (e, a) -> assertTrue(abs(e - a) < 1e-4f, "expected $expected, was $actual") }
    }
}
