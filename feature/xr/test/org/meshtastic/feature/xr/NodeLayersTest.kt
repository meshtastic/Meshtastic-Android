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
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class NodeLayersTest {
    private val circle = SpatialCircle(47.61, -122.33, 800.0)

    /** Flat sea-level ground over the circle's box: 1600 m across, so a meter is 1/1600 of a model unit. */
    private val geometry =
        SpatialTerrainGeometry(
            SpatialHeightGrid(5, 5, FloatArray(25), BooleanArray(25) { true }, 0f, 0f),
            SpatialModelTransform(SpatialFrame(circle.bounds), 0.0, 0.0),
        )

    private fun eastOfCentre(meters: Double) =
        LatLon(circle.latitude, circle.longitude + meters / circle.metersPerDegreeLongitude)

    private val radio = SpatialNodeSnapshot(1, eastOfCentre(0.0), isConnectedRadio = true, shortName = "R")
    private val heard = SpatialNodeSnapshot(2, eastOfCentre(400.0), shortName = "H", hopsAway = 0)
    private val outside = SpatialNodeSnapshot(3, eastOfCentre(2000.0), shortName = "O", hopsAway = 0)

    @Test
    fun `a node stands on the ground at its own place and a pin is thirty millimeters tall`() {
        // Ground rising evenly from sea level at the west edge to 300 m at the east edge, in a 9 by 9 grid.
        val size = 9
        val top = 300f
        val heights = FloatArray(size * size) { top * (it % size) / (size - 1) }
        val transform = SpatialModelTransform(SpatialFrame(circle.bounds), 0.0, top.toDouble())
        val sloped =
            SpatialTerrainGeometry(
                SpatialHeightGrid(size, size, heights, BooleanArray(size * size) { true }, 0f, top),
                transform,
            )

        val layers = nodeLayers(sloped, listOf(radio, heard), circle, null)

        val foot = layers.markers.single { it.node.id == 2L }.foot
        // 400 m east of the middle is three quarters of the way across: 225 m up.
        val groundHeight = (225.0 * transform.verticalExaggeration * transform.scale).toFloat()
        assertTrue(groundHeight > 0.01f, "the ground there is well above the table's base")
        assertEquals(400f / 1600f, foot.x, 1e-4f)
        assertEquals(groundHeight, foot.y, 1e-4f)
        assertEquals(0f, foot.z, 1e-4f)
        assertEquals(0.03f, layers.markers.single { it.node.id == 2L }.top.y - foot.y, 1e-6f)
        // The radio in the middle is halfway up: 150 m.
        val middleHeight = (150.0 * transform.verticalExaggeration * transform.scale).toFloat()
        assertEquals(middleHeight, layers.markers.single { it.node.id == 1L }.foot.y, 1e-4f)
    }

    @Test
    fun `a node outside the circle has no marker chip or link`() {
        val layers = nodeLayers(geometry, listOf(radio, heard, outside), circle, null)

        assertEquals(setOf(1L, 2L), layers.markers.map { it.node.id }.toSet())
        assertEquals(setOf(1L, 2L), layers.chips.map { it.id }.toSet())
        assertEquals(setOf(2L), layers.links.keys)
    }

    @Test
    fun `a link flies from the heard node's top to the radio's top`() {
        val layers = nodeLayers(geometry, listOf(radio, heard), circle, null)

        val leg = layers.links.getValue(2L).legs.single()
        assertEquals(layers.markers.single { it.node.id == 2L }.top, leg.first)
        assertEquals(layers.markers.single { it.node.id == 1L }.top, leg.second)
        assertEquals(0f, leg.second.x, 1e-4f)
    }

    @Test
    fun `the marker mesh exists with nodes in view and not without`() {
        assertNotNull(nodeLayers(geometry, listOf(radio), circle, null).mesh)
        assertEquals(null, nodeLayers(geometry, listOf(outside), circle, null).mesh)
    }

    @Test
    fun `a route over two nodes is drawn as one way out`() {
        val layers = nodeLayers(geometry, listOf(radio, heard), circle, TerrainRoute(listOf(1, 2), emptyList()))

        assertEquals(1, layers.routes.size)
        assertEquals(1, layers.routes.single().legs.size)
        assertEquals(0, nodeLayers(geometry, listOf(radio, heard), circle, null).routes.size)
    }
}
