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

import org.meshtastic.feature.map.terrain.spatial.SpatialFrame
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RooftopCityTest {
    /** A roof 200 m up on ground at sea level: the eye is at 201.15 m. */
    private val roof = RooftopSite(SEATTLE, groundElevationMeters = 0.0, buildingHeightMeters = 200.0)

    @Test
    fun `the city is decoded out to three and a half kilometers each way`() {
        val box = RooftopCity.bounds(roof)
        assertEquals(7_000.0, (box.north - box.south) * SpatialFrame.METERS_PER_DEGREE_LATITUDE, 1.0)
        // A degree of longitude at 47.6062 north is 111320 m times cos 47.6062, 75055 m.
        assertEquals(7_000.0, (box.east - box.west) * 75_055.0, 5.0)
        assertEquals(SEATTLE.latitude, (box.north + box.south) / 2, 1e-9)
    }

    @Test
    fun `the building stood on and ones past the radius or off the terrain are left out and the nearest come first`() {
        val footprints =
            listOf(
                block(20.0, east = 2_000.0, height = 50.0),
                block(40.0, height = 200.0),
                block(20.0, east = 1_000.0, height = 50.0),
                block(20.0, east = 3_600.0, height = 50.0),
                block(20.0, north = 1_500.0, height = 50.0),
            )
        val city = RooftopCity.select(roof, footprints, listOf(10.0, 10.0, 10.0, 10.0, null))
        // Each block's nearest corners are 10 m nearer than its middle, and 10 m to the side.
        assertEquals(2, city.size)
        assertEquals(990.05, city[0].distanceMeters, 0.01)
        assertEquals(1_990.03, city[1].distanceMeters, 0.01)
        assertEquals(listOf(10.0 to 60.0, 10.0 to 60.0), city.map { it.bottomMeters to it.topMeters })
    }

    @Test
    fun `a rooftop deck hides low buildings near its foot and a sky deck glass floor hides none`() {
        // 6 m of building is 195 m below the eye: 100 m off that is 63 degrees down, and 1000 m off 11 degrees.
        val footprints = listOf(block(20.0, east = 100.0, height = null), block(20.0, east = 1_000.0, height = null))
        val grounds = listOf(0.0, 0.0)
        assertEquals(1, RooftopCity.select(roof, footprints, grounds).size)
        assertTrue(RooftopCity.select(roof, footprints, grounds).single().distanceMeters > 900)
        assertEquals(2, RooftopCity.select(roof.copy(facing = 90.0), footprints, grounds).size)
    }

    @Test
    fun `a sky deck leaves out the tower behind its seat and not the building across the street`() {
        // The seat hangs 2.2 m east of a tower 40 m square; another building starts 20 m further east.
        val deck = RooftopSite(seattle(22.2, 0.0), 0.0, 200.0, facing = 90.0)
        val tower = block(40.0, height = 200.0)
        val across = block(20.0, east = 52.2, height = 80.0)
        val city = RooftopCity.select(deck, listOf(tower, across), listOf(0.0, 0.0))
        assertEquals(listOf(80.0), city.map { it.topMeters })
    }

    @Test
    fun `a part of a tower starts at its own height and a building with no height stands two floors`() {
        val footprints =
            listOf(
                block(20.0, east = 1_000.0, height = 90.0, minHeight = 60.0),
                block(20.0, east = 2_000.0, height = null),
                block(20.0, east = 3_000.0, height = 3.0, minHeight = 60.0),
            )
        val city = RooftopCity.select(roof, footprints, listOf(5.0, 5.0, 5.0))
        assertEquals(listOf(65.0 to 95.0, 5.0 to 11.0, 7.0 to 8.0), city.map { it.bottomMeters to it.topMeters })
    }

    @Test
    fun `the nearest buildings are kept when the triangle budget runs out`() {
        // A 20 m block this far off is two roof triangles and four walls of one piece each: 10 triangles.
        val footprints = listOf(2_000.0, 1_000.0, 1_500.0).map { block(20.0, east = it, height = 50.0) }
        val grounds = listOf(0.0, 0.0, 0.0)
        assertEquals(listOf(10, 10, 10), RooftopCity.select(roof, footprints, grounds).map { it.triangles })
        val city = RooftopCity.select(roof, footprints, grounds, triangleBudget = 25)
        assertEquals(2, city.size)
        assertTrue(city.all { it.distanceMeters < 1_600 })
    }

    @Test
    fun `a wall is cut so no piece is longer than forty meters or spans more than five degrees`() {
        // 100 m long at 1 km: three pieces of 40 m cover it, more than the two its 5.7 degrees across need.
        val far =
            RooftopCity.wallGrid(Meters(-50.0, 1_000.0), Meters(50.0, 1_000.0), bottom = 0.0, top = 10.0, eye = 5.0)
        assertEquals(WallGrid(across = 3, up = 1), far)
        // 20 m long 12 m off spans 80 degrees across, 16 pieces, and 20 m either side of the eye 118 degrees up, 24.
        val near = RooftopCity.wallGrid(Meters(-10.0, 12.0), Meters(10.0, 12.0), bottom = -20.0, top = 20.0, eye = 0.0)
        assertEquals(WallGrid(across = 16, up = 24), near)
        // A wall the eye stands against is capped, not cut without end.
        val against =
            RooftopCity.wallGrid(Meters(-2_000.0, 0.5), Meters(2_000.0, 0.5), bottom = -500.0, top = 500.0, eye = 0.0)
        assertEquals(WallGrid(across = 64, up = 32), against)
    }
}
