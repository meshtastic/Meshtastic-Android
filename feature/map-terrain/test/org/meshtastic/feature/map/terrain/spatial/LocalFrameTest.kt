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

import org.meshtastic.feature.map.terrain.GeoBounds
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LocalFrameTest {
    // 0.2 degrees of longitude at the equator is 0.2 x 111,320 m; a frame that does not wrap puts it 359.8 degrees
    // west.
    @Test
    fun `a point just over 180 degrees lands a short way east`() {
        val frame = LocalFrame(LatLon(0.0, 179.9))
        val point = frame.of(LatLon(0.0, -179.9))
        assertEquals(22_264.0, point.east, absoluteTolerance = 1.0)
        assertEquals(0.0, point.north, absoluteTolerance = 1e-6)
    }

    @Test
    fun `a circle on 180 degrees holds a node on its far side`() {
        val circle = SpatialCircle(latitude = 0.0, longitude = 179.99, radiusMeters = 5_000.0)
        assertTrue(circle.contains(LatLon(0.0, -179.99)))
    }

    // -179.99 is 0.015 degrees east of the frame's center at 179.995: 0.015 x 111,320 m at the equator.
    @Test
    fun `the spatial frame places a node over 180 degrees on the near side`() {
        val frame = SpatialFrame(GeoBounds(-0.01, 179.99, 0.01, 180.0))
        assertEquals(1_669.8f, frame.localPosition(0.0, -179.99, 0.0).x, absoluteTolerance = 1f)
    }
}
