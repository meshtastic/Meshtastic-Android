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
package org.meshtastic.core.common.util

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue

class GeodesyTest {

    @Test
    fun `walking one degree of arc north lands one degree of latitude away`() {
        // 1 degree of arc on the IUGG mean sphere is 111_195 m (R * pi / 180).
        val (latitude, longitude) = Geodesy.destination(45.0, 0.0, bearingDegrees = 0.0, distanceMeters = 111_195.0)

        assertTrue(abs(latitude - 46.0) < 0.001, "got $latitude")
        assertTrue(abs(longitude) < 1e-9, "got $longitude")
    }

    @Test
    fun `walking due east along the equator moves longitude by the same arc`() {
        val (latitude, longitude) = Geodesy.destination(0.0, 10.0, bearingDegrees = 90.0, distanceMeters = 111_195.0)

        assertTrue(abs(latitude) < 1e-9, "got $latitude")
        assertTrue(abs(longitude - 11.0) < 0.001, "got $longitude")
    }

    @Test
    fun `one degree of arc along a meridian is 111 kilometers`() {
        assertTrue(abs(Geodesy.distanceMeters(10.0, 20.0, 11.0, 20.0) - 111_195.0) < 1.0)
        assertTrue(abs(Geodesy.distanceKm(10.0, 20.0, 11.0, 20.0) - 111.195) < 0.001)
    }

    @Test
    fun `bearings follow the compass quadrants`() {
        assertTrue(abs(Geodesy.bearingDegrees(0.0, 0.0, 1.0, 0.0) - 0.0) < 1e-6)
        assertTrue(abs(Geodesy.bearingDegrees(0.0, 0.0, 0.0, 1.0) - 90.0) < 1e-6)
        assertTrue(abs(Geodesy.bearingDegrees(0.0, 0.0, -1.0, 0.0) - 180.0) < 1e-6)
        assertTrue(abs(Geodesy.bearingDegrees(0.0, 0.0, 0.0, -1.0) - 270.0) < 1e-6)
    }
}
