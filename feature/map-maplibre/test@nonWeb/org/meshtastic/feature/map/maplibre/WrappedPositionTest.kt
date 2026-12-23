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
package org.meshtastic.feature.map.maplibre

import org.maplibre.spatialk.geojson.Position
import kotlin.test.Test
import kotlin.test.assertEquals

// Expected values are the same meridians within the ±180° RFC 7946 gives a longitude.
class WrappedPositionTest {
    @Test
    fun aPositionPastTheAntimeridianComesBackWithinRange() {
        assertEquals(-170.0, longitudeOf(190.0), TOLERANCE)
        assertEquals(170.0, longitudeOf(-190.0), TOLERANCE)
        assertEquals(-96.8, longitudeOf(623.2), TOLERANCE)
    }

    @Test
    fun aPositionAlreadyInRangeStaysPut() {
        assertEquals(-96.8, longitudeOf(-96.8), TOLERANCE)
        assertEquals(179.9, longitudeOf(179.9), TOLERANCE)
        assertEquals(32.7, Position(longitude = 190.0, latitude = 32.7).wrapped().latitude)
    }

    private fun longitudeOf(longitude: Double) = Position(longitude = longitude, latitude = 0.0).wrapped().longitude

    private companion object {
        const val TOLERANCE = 1e-9
    }
}
