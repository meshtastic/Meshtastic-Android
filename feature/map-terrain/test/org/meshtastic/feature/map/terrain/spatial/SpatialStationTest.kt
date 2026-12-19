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

import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals

class SpatialStationTest {
    @Test
    fun `the station floats over the highest of the terrain and the roofs and under the volume's top`() {
        val scale = 2f
        assertEquals(0.4f, SpatialStation.height(terrainTop = 0.2f, roofTop = null, counterScale = scale), 1e-6f)
        assertEquals(0.45f, SpatialStation.height(terrainTop = 0.2f, roofTop = 0.25f, counterScale = scale), 1e-6f)
        assertEquals(0.4f, SpatialStation.height(terrainTop = 0.2f, roofTop = 0.1f, counterScale = scale), 1e-6f)
        val low = SpatialStation.height(terrainTop = 0.2f, roofTop = null, counterScale = scale, ceiling = 0.35f)
        assertEquals(0.302f, low, 1e-4f)
        val tooLow = SpatialStation.height(terrainTop = 0.2f, roofTop = null, counterScale = scale, ceiling = 0.21f)
        assertEquals(0.248f, tooLow, 1e-4f)
    }

    @Test
    fun `the station grows with the map's zoom up to three times`() {
        assertEquals(1f, SpatialStation.growth(1.0))
        assertEquals(1f, SpatialStation.growth(0.5))
        assertEquals(2f, SpatialStation.growth(2.0))
        assertEquals(3f, SpatialStation.growth(40.0))
        assertEquals(1f, SpatialStation.growth(Double.NaN))
    }

    @Test
    fun `the station turns once round the mesh in four minutes at three tenths of the map's radius`() {
        assertEquals(0.15f, SpatialStation.orbitRadius(diskRadius = 1f, scale = 2f), 1e-6f)
        val start = SpatialStation.orbitPosition(0.0, radius = 0.15f)
        assertEquals(0.15f, start.x, 1e-6f)
        assertEquals(0f, start.z, 1e-6f)
        val quarter = SpatialStation.advance(0.0, seconds = 60.0, reduceMotion = false)
        assertEquals(PI / 2, quarter, 1e-9)
        // Counterclockwise seen from above: from +x toward the far side of the table, -z.
        val far = SpatialStation.orbitPosition(quarter, radius = 0.15f)
        assertEquals(0f, far.x, 1e-6f)
        assertEquals(-0.15f, far.z, 1e-6f)
        val round = SpatialStation.orbitPosition(SpatialStation.advance(quarter, 180.0, reduceMotion = false), 0.15f)
        assertEquals(0.15f, round.x, 1e-6f)
        assertEquals(0f, round.z, 1e-6f)
    }

    @Test
    fun `Reduce Motion holds the station where it is on its orbit`() {
        assertEquals(1.25, SpatialStation.advance(1.25, seconds = 60.0, reduceMotion = true))
    }
}
