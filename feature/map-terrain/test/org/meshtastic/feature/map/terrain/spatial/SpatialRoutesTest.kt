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
import kotlin.test.assertNull

class SpatialRoutesTest {
    private val origin = 1L
    private val relay = 2L
    private val target = 3L
    private val everywhere =
        mapOf(origin to LatLon(47.60, -122.33), relay to LatLon(47.61, -122.33), target to LatLon(47.62, -122.33))

    private fun record(
        id: String,
        timeMillis: Long = 0,
        forward: List<Long> = listOf(origin, relay, target),
        back: List<Long> = listOf(target, relay, origin),
        positions: Map<Long, LatLon> = everywhere,
    ) = SpatialRouteRecord(id, timeMillis, "Base", "Ridge", forward, back, positions)

    @Test
    fun `a route needs two positioned nodes on its way out`() {
        val entries =
            spatialRouteEntries(
                listOf(
                    record("origin only", positions = everywhere - relay - target),
                    record("back only", forward = listOf(origin, 9L), back = listOf(target, relay, origin)),
                    record("ends", positions = everywhere - relay),
                ),
            )

        assertEquals(listOf("ends"), entries.map { it.id })
    }

    @Test
    fun `a hop with no position is passed over and still counted`() {
        val entry = spatialRouteEntries(listOf(record("a", positions = everywhere - relay))).single()

        assertEquals(listOf(origin, target), entry.forward.map { it.num })
        assertEquals(listOf(target, origin), entry.back.map { it.num })
        assertEquals(LatLon(47.62, -122.33), entry.forward.last().coordinate)
        assertEquals(1, entry.hopsTowards)
        assertEquals(1, entry.hopsBack)
    }

    @Test
    fun `an answer with no return path has no hops back`() {
        val entry = spatialRouteEntries(listOf(record("a", back = emptyList()))).single()

        assertNull(entry.hopsBack)
        assertEquals(emptyList(), entry.back)
        assertEquals(SpatialRouteHops.Each(1), entry.hops)
    }

    @Test
    fun `the newest comes first and a tie goes to the greater id`() {
        val entries =
            spatialRouteEntries(
                listOf(
                    record("1", 1_000_000),
                    record("3", 1_600_000),
                    record("4", 1_060_000),
                    record("5", 1_600_000),
                ),
            )

        assertEquals(listOf("5", "3", "4", "1"), entries.map { it.id })
    }

    @Test
    fun `the list stops at twenty after the undrawable are dropped`() {
        val undrawable = (100L..160L).map { record("u$it", timeMillis = it, positions = everywhere - relay - target) }
        val drawable = (1L..21L).map { record("d$it", timeMillis = it) }

        val entries = spatialRouteEntries(undrawable + drawable)

        assertEquals((21L downTo 2L).map { "d$it" }, entries.map { it.id })
    }

    @Test
    fun `hops read as direct or one count or a count each way`() {
        fun hops(forward: List<Long>, back: List<Long>) =
            spatialRouteEntries(listOf(record("a", forward = forward, back = back))).single().hops

        assertEquals(SpatialRouteHops.Direct, hops(listOf(origin, target), listOf(target, origin)))
        assertEquals(SpatialRouteHops.Direct, hops(listOf(origin, target), emptyList()))
        assertEquals(SpatialRouteHops.Each(1), hops(listOf(origin, relay, target), listOf(target, relay, origin)))
        assertEquals(SpatialRouteHops.OutAndBack(1, 0), hops(listOf(origin, relay, target), listOf(target, origin)))
        assertEquals(SpatialRouteHops.OutAndBack(0, 1), hops(listOf(origin, target), listOf(target, relay, origin)))
    }

    @Test
    fun `an answer stamped ahead of the clock is shown as now`() {
        val entry = spatialRouteEntries(listOf(record("a", timeMillis = 1_030_000))).single()

        assertEquals(1_000_000, entry.shownTimeMillis(nowMillis = 1_000_000))
        assertEquals(1_030_000, entry.shownTimeMillis(nowMillis = 1_300_000))
    }
}
