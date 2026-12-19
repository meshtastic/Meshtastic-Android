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

import org.meshtastic.feature.map.terrain.GeoBounds
import org.meshtastic.feature.map.terrain.spatial.SpatialCircle
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LookoutCoastTest {
    /** A grid of [SIZE] cells a side, land where [land] says at [height], sea elsewhere. */
    private fun heights(height: Float = 30f, land: (column: Int, row: Int) -> Boolean) =
        FloatArray(SIZE * SIZE) { if (land(it % SIZE, it / SIZE)) height else 0f }

    private fun candidates(heights: FloatArray, covered: BooleanArray = BooleanArray(heights.size) { true }) =
        LookoutCoast.candidates(CoastGrid(heights, covered, SIZE, SIZE, CELL, CELL))

    private fun angle(a: Double, b: Double) = abs((a - b + 540) % 360 - 180)

    private fun open(vararg bearings: Int) = List(LookoutCoast.BEARINGS) { it in bearings }

    @Test
    fun `a straight shore with the sea to the east faces east from the land at the water edge`() {
        val found = candidates(heights { column, _ -> column < 30 })
        val best = found.first()
        assertTrue(best.index % SIZE in 30 - LookoutCoast.SHORE_CELLS until 30)
        assertTrue(angle(best.facing, 90.0) <= 360.0 / LookoutCoast.BEARINGS)
        // Land well back from the shore is not a candidate.
        assertTrue(found.all { it.index % SIZE >= 30 - LookoutCoast.SHORE_CELLS })
    }

    @Test
    fun `the tip of a headland reaching north looks out on more water than its sides and faces north`() {
        // A coast along the south, and a headland four cells wide reaching north from it to row 20.
        val best = candidates(heights { column, row -> row >= 50 || (row >= 20 && column in 28..31) }).first()
        assertTrue(best.index / SIZE <= 22)
        assertTrue(best.index % SIZE in 27..32)
        assertTrue(angle(best.facing, 0.0) <= 360.0 / LookoutCoast.BEARINGS * 2)
        assertTrue(best.openBearings > LookoutCoast.BEARINGS / 2)
    }

    @Test
    fun `on equal water the higher headland ranks first`() {
        val heights = heights { column, _ -> column < 30 }
        val low = 30 * SIZE + 29
        val high = 10 * SIZE + 29
        heights[high] = 90f
        val found = candidates(heights).map { it.index }
        assertTrue(found.indexOf(high) >= 0 && found.indexOf(high) < found.indexOf(low))
    }

    @Test
    fun `no sea or no land or sea the terrain does not cover gives no candidates`() {
        assertTrue(candidates(heights { _, _ -> true }).isEmpty())
        assertTrue(candidates(heights { _, _ -> false }).isEmpty())
        val heights = heights { column, _ -> column < 30 }
        assertTrue(candidates(heights, BooleanArray(heights.size) { it % SIZE < 30 }).isEmpty())
    }

    @Test
    fun `a narrow inlet does not count the land across the water as open sea`() {
        // A channel three cells wide between two shores: never 90% sea out to the reach.
        assertTrue(candidates(heights { column, _ -> column !in 29..31 }).isEmpty())
    }

    @Test
    fun `a strip of sea at the edge of the terrain is too little to call open water`() {
        // Two cells of sea, then the terrain ends: every walk east sees only sea, for 2 of its 24 steps.
        assertTrue(candidates(heights { column, _ -> column < 58 }).isEmpty())
    }

    @Test
    fun `the facing is the middle of the widest run of open water going round past north`() {
        assertEquals(0.0, LookoutCoast.facing(open(30, 31, 0, 1, 2)))
        assertEquals(90.0, LookoutCoast.facing(open(4, 5, 6, 7, 8, 9, 10, 11, 12, 20, 21)))
        assertEquals(0.0, LookoutCoast.facing(List(LookoutCoast.BEARINGS) { true }))
    }

    @Test
    fun `headlands are offered best first three kilometers apart inside the map area and no more than asked`() {
        // 60 cells over 0.6 degrees: a cell is 0.01 degrees, 1.1 km, and its middle half a cell in.
        val bounds = GeoBounds(south = 0.0, west = 0.0, north = 0.6, east = 0.6)
        val best = CoastCandidate(index = 0, elevation = 40f, openBearings = 20, facing = 270.0)
        val beside = CoastCandidate(index = 1, elevation = 30f, openBearings = 18, facing = 180.0)
        val along = CoastCandidate(index = 5, elevation = 20f, openBearings = 10, facing = 45.0)
        val ranked = listOf(best, beside, along)
        val found = LookoutCoast.headlands(ranked, bounds, SIZE, SIZE)
        assertEquals(listOf(270.0, 45.0), found.map { it.facing })
        assertEquals(0.595, found[0].coordinate.latitude, 1e-9)
        assertEquals(0.005, found[0].coordinate.longitude, 1e-9)
        assertEquals(0.055, found[1].coordinate.longitude, 1e-9)
        assertEquals(listOf(40f), LookoutCoast.headlands(ranked, bounds, SIZE, SIZE, count = 1).map { it.elevation })
        // A circle 2 km round the third cell's middle holds neither of the others, 4.4 and 5.6 km west.
        val area = SpatialCircle(0.595, 0.055, 2_000.0)
        assertEquals(listOf(45.0), LookoutCoast.headlands(ranked, bounds, SIZE, SIZE, area).map { it.facing })
    }

    @Test
    fun `the terrain is read a reach past the search box and no further than it goes`() {
        val box = GeoBounds(south = -0.1, west = 10.0, north = 0.1, east = 10.2)
        val limit = GeoBounds(south = -0.12, west = 9.0, north = 5.0, east = 10.21)
        val read = LookoutCoast.searchBounds(box, limit)
        // 6 km is 6000 / 111320 = 0.0539 degrees, the same both ways on the equator.
        assertEquals(-0.12, read.south)
        assertEquals(0.1539, read.north, 1e-4)
        assertEquals(9.9461, read.west, 1e-4)
        assertEquals(10.21, read.east)
        assertEquals(listOf(48, 100, 600), listOf(1_000.0, 25_000.0, 400_000.0).map(LookoutCoast::cells))
    }

    private companion object {
        const val SIZE = 60
        const val CELL = 250.0
    }
}
