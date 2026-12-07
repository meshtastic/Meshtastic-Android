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
package org.meshtastic.feature.xr

import org.meshtastic.feature.map.terrain.spatial.LatLon
import org.meshtastic.feature.map.terrain.spatial.SpatialCircle
import org.meshtastic.feature.map.terrain.spatial.SpatialFrame
import org.meshtastic.feature.map.terrain.spatial.SpatialHeightGrid
import org.meshtastic.feature.map.terrain.spatial.SpatialModelTransform
import org.meshtastic.feature.map.terrain.spatial.SpatialNodeSnapshot
import org.meshtastic.feature.map.terrain.spatial.SpatialTerrainGeometry
import org.meshtastic.feature.map.terrain.spatial.SpatialWaypointSnapshot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WaypointLayerTest {
    private val circle = SpatialCircle(47.61, -122.33, 800.0)

    /** Flat sea-level ground over the circle's box, 1600 m across. */
    private val geometry =
        SpatialTerrainGeometry(
            SpatialHeightGrid(5, 5, FloatArray(25), BooleanArray(25) { true }, 0f, 0f),
            SpatialModelTransform(SpatialFrame(circle.bounds), 0.0, 0.0),
        )

    private fun eastOfCentre(meters: Double) =
        LatLon(circle.latitude, circle.longitude + meters / circle.metersPerDegreeLongitude)

    private fun waypoint(id: Int, meters: Double = 0.0, name: String = "Camp") =
        SpatialWaypointSnapshot(id, eastOfCentre(meters), name, "📍")

    @Test
    fun `a waypoint outside the circle has no marker or chip`() {
        val layer = waypointLayer(geometry, listOf(waypoint(1, 100.0), waypoint(2, 2_000.0)), circle)

        assertEquals(listOf(1), layer.markers.map { it.waypoint.id })
        assertEquals(listOf(1), layer.chips.map { it.id })
    }

    @Test
    fun `a waypoint stands on the ground and its pin is twenty millimeters tall`() {
        val marker = waypointLayer(geometry, listOf(waypoint(1, 400.0)), circle).markers.single()

        assertEquals(400f / 1600f, marker.foot.x, 1e-4f)
        assertEquals(0f, marker.foot.y, 1e-6f)
        assertEquals(geometry.surfacePosition(marker.waypoint.coordinate), marker.foot)
        assertEquals(0.02f, marker.top.y - marker.foot.y, 1e-6f)
    }

    @Test
    fun `a waypoint's chip stands above its pin by the chip lift and half its height`() {
        val marker = waypointLayer(geometry, listOf(waypoint(1)), circle).markers.single()
        val chip = waypointLayer(geometry, listOf(waypoint(1)), circle).chips.single()

        // The chip's quad is 0.034 wide and 112 by 320 pixels: 0.00595 half-height.
        assertEquals(marker.top.y + 0.011f + 0.017f * 112 / 320, chip.at.y, 1e-6f)
        assertEquals(marker.top.x, chip.at.x)
        assertEquals(marker.top.z, chip.at.z)
    }

    @Test
    fun `the chip says the icon and the name and cuts a long name short`() {
        assertEquals("📍 Camp", waypointLabel(waypoint(1)))
        assertEquals("📍", waypointLabel(waypoint(1, name = "  ")))
        assertEquals("📍 12345678…", waypointLabel(waypoint(1, name = "123456789")))
        assertEquals("📍 1234567🏠…", waypointLabel(waypoint(1, name = "1234567🏠X")))
    }

    @Test
    fun `there are only so many waypoint chips`() {
        val layer = waypointLayer(geometry, List(30) { waypoint(it + 1, meters = it * 10.0) }, circle)

        assertEquals(12, layer.chips.size)
        assertEquals((1..12).toList(), layer.chips.map { it.id })
        assertEquals(30, layer.markers.size)
    }

    @Test
    fun `no waypoints in view means no pin mesh`() {
        assertNull(waypointLayer(geometry, listOf(waypoint(1, 2_000.0)), circle).mesh)
        assertNotNull(waypointLayer(geometry, listOf(waypoint(1)), circle).mesh)
    }

    @Test
    fun `a waypoint is not a node a relay can reach`() {
        val node = SpatialNodeSnapshot(1, eastOfCentre(300.0), shortName = "N")
        val nodes = nodeLayers(geometry, listOf(node), circle, null)
        val waypoints = waypointLayer(geometry, listOf(waypoint(2, 200.0)), circle)

        val plan = relayPlan(geometry, nodes.markers, eastOfCentre(-300.0), 10.0, 915.0) { 2.0 }

        assertEquals(1, waypoints.markers.size)
        assertEquals(1, plan.links.size)
        assertTrue(plan.links.all { it.first.node.id == 1L })
    }
}
