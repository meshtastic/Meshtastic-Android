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

import kotlinx.coroutines.test.runTest
import org.meshtastic.feature.map.terrain.ElevationTile
import org.meshtastic.feature.map.terrain.GeoBounds
import org.meshtastic.feature.map.terrain.TileIndex
import org.meshtastic.feature.map.terrain.bounds
import org.meshtastic.feature.map.terrain.spatial.ElevationTileSource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.seconds

/** Apple's highestGrid rule: one pixel far over the next in its cell is a spike over water, not a summit. */
class LookoutSearchTest {
    private val index = TileIndex(LookoutSearch.GRID_ZOOM, 300, 400)

    private class OneTile(val index: TileIndex, val tile: ElevationTile) : ElevationTileSource {
        override suspend fun elevationTile(z: Int, x: Int, y: Int) = tile.takeIf {
            z == index.zoom && x == index.x && y == index.y
        }

        override suspend fun coverage(z: Int, x: Int, y: Int): GeoBounds? = null

        override suspend fun finestDataZoom(): Int = index.zoom
    }

    private fun tileWith(peaks: Int): ElevationTile =
        ElevationTile(SIZE, SIZE, FloatArray(SIZE * SIZE) { if (it < peaks) 500f else 10f })

    private suspend fun oneCell(tile: ElevationTile): Float {
        val sampler = LookoutSampler(OneTile(index, tile))
        return LookoutSearch.highestGrid(index.bounds(), 1, 1, index.zoom, sampler)!!.heights[0]
    }

    @Test
    fun `a lone pixel 490 m over the rest of its cell is taken at the next height`() = runTest(timeout = 10.seconds) {
        assertEquals(10f, oneCell(tileWith(peaks = 1)))
    }

    @Test
    fun `a summit two pixels wide keeps its full height`() = runTest(timeout = 10.seconds) {
        assertEquals(500f, oneCell(tileWith(peaks = 2)))
    }

    private companion object {
        const val SIZE = 256
    }
}
