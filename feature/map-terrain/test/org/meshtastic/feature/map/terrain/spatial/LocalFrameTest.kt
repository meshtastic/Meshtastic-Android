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
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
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

    // The two nodes are 0.02 degrees apart across 180: the center is on 180 and each is 0.01 x 111,320 m from it,
    // padded by 15 percent.
    @Test
    fun `the mesh circle around nodes either side of 180 degrees stays local`() {
        val circle = assertNotNull(SpatialCircle.around(listOf(LatLon(0.0, 179.99), LatLon(0.0, -179.99))))
        assertEquals(1_280.2, circle.radiusMeters, absoluteTolerance = 1.0)
        assertEquals(180.0, abs(circle.longitude), absoluteTolerance = 1e-9)
    }

    @Test
    fun `zooming on a node across 180 degrees keeps it in view`() {
        val peer = LatLon(0.0, -179.99)
        val full = assertNotNull(SpatialCircle.around(listOf(LatLon(0.0, 179.99), peer)))
        val zoomed = SpatialZoom.circle(full, zoom = 4.0, center = peer)
        // Zoom 4 is clamped to the 1 km floor: 1,280.2 m / 1,000 m.
        assertEquals(1_000.0, zoomed.radiusMeters, absoluteTolerance = 1e-6)
        assertTrue(zoomed.contains(peer))
    }

    @Test
    fun `a zoom past a full circle that cannot hold it stays on the near side`() {
        val full = SpatialCircle(latitude = 80.0, longitude = 0.0, radiusMeters = 1_333_805.54)
        val zoomed = SpatialZoom.circle(full, zoom = 1.1, center = LatLon(84.0, 0.0))
        assertTrue(zoomed.latitude >= full.latitude)
    }

    @Test
    fun `a zoomed circle pulled toward the pole keeps its rim inside the full circle`() {
        val full = SpatialCircle(latitude = 70.0, longitude = 0.0, radiusMeters = 100_000.0)
        val zoomed = SpatialZoom.circle(full, zoom = 4.0, center = LatLon(71.0, 3.0))
        val offset = full.localFrame.of(LatLon(zoomed.latitude, zoomed.longitude))
        val scale = zoomed.radiusMeters / offset.length
        val outerRim = zoomed.localFrame.coordinate(east = offset.east * scale, north = offset.north * scale)
        assertTrue(full.localFrame.of(outerRim).length <= full.radiusMeters + 1.0)
    }
}
