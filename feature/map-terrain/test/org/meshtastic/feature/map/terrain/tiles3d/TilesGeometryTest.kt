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
package org.meshtastic.feature.map.terrain.tiles3d

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TilesGeometryTest {

    private val a = Wgs84.SEMI_MAJOR_AXIS
    private val b = 6_356_752.314245 // WGS84 semi-minor axis, a(1 - f)

    private fun assertEcef(expected: Ecef, actual: Ecef) {
        assertEquals(expected.x, actual.x, absoluteTolerance = 1e-3)
        assertEquals(expected.y, actual.y, absoluteTolerance = 1e-3)
        assertEquals(expected.z, actual.z, absoluteTolerance = 1e-3)
    }

    @Test
    fun `geodetic to ecef matches the equator and the poles`() {
        assertEcef(Ecef(a, 0.0, 0.0), Wgs84.toEcef(Geodetic(0.0, 0.0, 0.0)))
        assertEcef(Ecef(0.0, a, 0.0), Wgs84.toEcef(Geodetic(0.0, 90.0, 0.0)))
        assertEcef(Ecef(-a - 100, 0.0, 0.0), Wgs84.toEcef(Geodetic(0.0, 180.0, 100.0)))
        assertEcef(Ecef(0.0, 0.0, b), Wgs84.toEcef(Geodetic(90.0, 0.0, 0.0)))
        assertEcef(Ecef(0.0, 0.0, -b - 50), Wgs84.toEcef(Geodetic(-90.0, 0.0, 50.0)))
    }

    @Test
    fun `ecef to geodetic recovers the poles and round trips elsewhere`() {
        val pole = Wgs84.toGeodetic(Ecef(0.0, 0.0, b + 100))
        assertEquals(90.0, pole.latitude, absoluteTolerance = 1e-9)
        assertEquals(100.0, pole.height, absoluteTolerance = 1e-4)
        assertEquals(-90.0, Wgs84.toGeodetic(Ecef(0.0, 0.0, -b)).latitude, absoluteTolerance = 1e-9)
        listOf(Geodetic(37.7749, -122.4194, 30.0), Geodetic(-33.86, 151.2, 2000.0), Geodetic(89.9, 10.0, -50.0))
            .forEach { point ->
                val back = Wgs84.toGeodetic(Wgs84.toEcef(point))
                assertEquals(point.latitude, back.latitude, absoluteTolerance = 1e-9)
                assertEquals(point.longitude, back.longitude, absoluteTolerance = 1e-9)
                assertEquals(point.height, back.height, absoluteTolerance = 1e-4)
            }
    }

    // At lat 0 lon 0 east is +y, north +z and up +x in ECEF.
    private val region = TableRegion(latitude = 0.0, longitude = 0.0, radiusMeters = 1000.0, maxHeightMeters = 1000.0)

    private fun box(east: Double, north: Double, up: Double, halfEast: Double, halfNorth: Double, halfUp: Double) =
        OrientedBox(
            Ecef(a + up, east, north),
            listOf(Ecef(0.0, halfEast, 0.0), Ecef(0.0, 0.0, halfNorth), Ecef(halfUp, 0.0, 0.0)),
        )

    @Test
    fun `a box meets the region only when its footprint reaches the circle`() {
        assertTrue(region.intersects(box(0.0, 0.0, 0.0, 10.0, 10.0, 10.0)))
        assertTrue(region.intersects(box(1500.0, 0.0, 0.0, 600.0, 10.0, 10.0)))
        assertFalse(region.intersects(box(1500.0, 0.0, 0.0, 400.0, 10.0, 10.0)))
        // Inside the circle's bounding square but 1061 m from the center.
        assertFalse(region.intersects(box(800.0, 800.0, 0.0, 50.0, 50.0, 10.0)))
    }

    @Test
    fun `a box wider than the region around its center still meets it`() {
        assertTrue(region.intersects(box(0.0, 0.0, 0.0, 2000.0, 2000.0, 10.0)))
    }

    @Test
    fun `boxes above the height cap below the floor or across the earth miss`() {
        assertFalse(region.intersects(box(0.0, 0.0, 5000.0, 10.0, 10.0, 10.0)))
        assertFalse(region.intersects(box(0.0, 0.0, -3000.0, 10.0, 10.0, 10.0)))
        assertFalse(region.intersects(OrientedBox(Ecef(-a, 0.0, 0.0), box(0.0, 0.0, 0.0, 10.0, 10.0, 10.0).halfAxes)))
    }

    @Test
    fun `a box turned 45 degrees is measured along its own axes`() {
        val diagonal = 1 / kotlin.math.sqrt(2.0)
        fun turned(halfLength: Double) = OrientedBox(
            Ecef(a, 1300.0, 1300.0),
            listOf(
                Ecef(0.0, halfLength * diagonal, halfLength * diagonal),
                Ecef(0.0, -200 * diagonal, 200 * diagonal),
                Ecef(10.0, 0.0, 0.0),
            ),
        )
        // The center is 1838.5 m out along the diagonal, so the near face sits at 1838.5 - halfLength; the box's
        // east-north bounds would reach 1838.5 - halfLength - 200.
        assertTrue(region.intersects(turned(900.0)))
        assertFalse(region.intersects(turned(800.0)))
    }
}
