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

import kotlinx.coroutines.test.runTest
import org.meshtastic.feature.map.terrain.ElevationTile
import org.meshtastic.feature.map.terrain.GeoBounds
import org.meshtastic.feature.map.terrain.TerrainTileMath
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SpatialLinkGroundTest {
    /** A ridge running north to south along [ridge], [RIDGE_METERS] high, over sea. */
    private class RidgeSource(private val ridge: Double = RIDGE_LONGITUDE) : ElevationTileSource {
        val asked = mutableSetOf<Triple<Int, Int, Int>>()

        override suspend fun elevationTile(z: Int, x: Int, y: Int): ElevationTile {
            asked += Triple(z, x, y)
            val edge = TerrainSampling.TILE_SIZE
            return ElevationTile(
                edge,
                edge,
                FloatArray(edge * edge) {
                    val longitude = TerrainTileMath.lonLatAt(z, x + (it % edge + 0.5) / edge, y + 0.5).longitude
                    (RIDGE_METERS - abs(longitude - ridge) * RIDGE_FALL).coerceAtLeast(0.0).toFloat()
                },
            )
        }

        override suspend fun coverage(z: Int, x: Int, y: Int): GeoBounds? = null

        override suspend fun finestDataZoom() = 12
    }

    // Regression: the path is read back to front, or a tile's column and row are swapped, and the hill between two
    // nodes lands somewhere else along the link or not on it at all.
    @Test
    fun `the ground along a link rises where the link crosses the ridge`() = runTest {
        val west = LatLon(0.0, 0.0)
        val east = LatLon(0.0, 1.0)
        val ground = SpatialLinkGround.heights(RidgeSource(), west, east)
        val peak = ground.indices.maxBy { ground[it] }
        assertEquals(RIDGE_LONGITUDE, peak.toDouble() / (ground.size - 1), 1e-3)
        assertEquals(RIDGE_METERS, ground[peak], 2.0)
        assertEquals(0.0, ground.first(), 1e-6)
        assertEquals(0.0, ground.last(), 1e-6)
        val back = SpatialLinkGround.heights(RidgeSource(), east, west)
        assertEquals(1 - RIDGE_LONGITUDE, back.indices.maxBy { back[it] }.toDouble() / (back.size - 1), 1e-3)
    }

    // Regression: past the antimeridian the longitude runs on over 180 and every point there reads the map's last
    // column.
    @Test
    fun `a link across the antimeridian reads the ground on its far side`() = runTest {
        val ground = SpatialLinkGround.heights(RidgeSource(ridge = -179.8), LatLon(0.0, 179.5), LatLon(0.0, -179.5))
        val peak = ground.indices.maxBy { ground[it] }
        assertEquals(0.7, peak.toDouble() / (ground.size - 1), 1e-3)
        assertEquals(RIDGE_METERS, ground[peak], 2.0)
    }

    // Regression: a long link is read at the finest zoom, which is hundreds of megabyte-sized tiles on a phone.
    @Test
    fun `a link across a thousand kilometers reads no more than thirteen tiles`() = runTest {
        val source = RidgeSource()
        SpatialLinkGround.heights(source, LatLon(10.0, 0.0), LatLon(10.0, 9.0))
        assertTrue(source.asked.size <= 13, "read ${source.asked.size} tiles")
    }

    private companion object {
        const val RIDGE_LONGITUDE = 0.25
        const val RIDGE_METERS = 500.0

        /** Meters the ridge falls per degree away from its crest: it is a tenth of a degree wide on each side. */
        const val RIDGE_FALL = 5000.0
    }
}
