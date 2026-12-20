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

import kotlinx.coroutines.test.runTest
import org.meshtastic.core.common.util.Geodesy
import org.meshtastic.feature.map.terrain.spatial.LatLon
import org.meshtastic.feature.map.terrain.spatial.SpatialCircle
import org.meshtastic.feature.map.terrain.spatial.SpatialFrame
import org.meshtastic.feature.map.terrain.spatial.SpatialHeightGrid
import org.meshtastic.feature.map.terrain.spatial.SpatialModelTransform
import org.meshtastic.feature.map.terrain.spatial.SpatialNodeSnapshot
import org.meshtastic.feature.map.terrain.spatial.SpatialSignal
import org.meshtastic.feature.map.terrain.spatial.SpatialTerrainGeometry
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class NodeLayerKeyTest {
    private val circle = SpatialCircle(47.61, -122.33, 800.0)
    private val here = LatLon(47.61, -122.33)
    private val node = SpatialNodeSnapshot(1, here, shortName = "A", lastHeard = 100)

    private fun northBy(meters: Double, from: LatLon = here) =
        LatLon(from.latitude + meters / Geodesy.METERS_PER_DEGREE_LATITUDE, from.longitude)

    @Test
    fun `a node heard again leaves the key as it was`() {
        assertEquals(nodeLayerKey(listOf(node), circle), nodeLayerKey(listOf(node.copy(lastHeard = 200)), circle))
    }

    @Test
    fun `a node's online state signal name or place changes the key`() {
        val before = nodeLayerKey(listOf(node), circle)

        assertNotEquals(before, nodeLayerKey(listOf(node.copy(isOnline = false)), circle))
        assertNotEquals(before, nodeLayerKey(listOf(node.copy(signal = SpatialSignal.BAD)), circle))
        assertNotEquals(before, nodeLayerKey(listOf(node.copy(shortName = "B")), circle))
        assertNotEquals(before, nodeLayerKey(listOf(node.copy(coordinate = northBy(300.0))), circle))
    }

    @Test
    fun `the key holds only nodes inside the circle in id order`() {
        val far = node.copy(id = 9, coordinate = northBy(5_000.0))
        val key = nodeLayerKey(listOf(node.copy(id = 3), far, node.copy(id = 2)), circle)

        assertEquals(listOf(2L, 3L), key.map { it.id })
    }

    @Test
    fun `a cell is the box's width over the grid's columns`() {
        val geometry =
            SpatialTerrainGeometry(
                SpatialHeightGrid(5, 5, FloatArray(25), BooleanArray(25) { true }, 0f, 0f),
                SpatialModelTransform(SpatialFrame(circle.bounds), 0.0, 0.0),
            )

        // The circle's box is 1600 m across; the mesh may draw the grid at its own resolution.
        assertEquals(1600.0 / geometry.columns, cellMeters(geometry), 1e-3)
    }

    @Test
    fun `half a cell is not a move and one and a half cells is`() {
        assertFalse(movedBeyond(here, northBy(50.0), 100.0))
        assertTrue(movedBeyond(here, northBy(150.0), 100.0))
        val east = LatLon(here.latitude, here.longitude + 150.0 / circle.metersPerDegreeLongitude)
        assertTrue(movedBeyond(here, east, 100.0), "east is measured in meters too")
        assertFalse(
            movedBeyond(here, LatLon(here.latitude, here.longitude + 50.0 / circle.metersPerDegreeLongitude), 100.0),
        )
    }

    @Test
    fun `a node jittering a tenth of a cell either side of where it was drawn never redraws`() {
        val drawn = listOf(node.copy(lastHeard = 0))
        for (fix in 1..6) {
            val offset = if (fix % 2 == 0) 10.0 else -10.0
            val now = listOf(node.copy(lastHeard = 0, coordinate = northBy(offset)))
            assertFalse(layersStale(drawn, now, 100.0), "fix $fix")
        }
    }

    @Test
    fun `a node drifting is measured from where it was drawn and redraws past a cell`() {
        val drawn = listOf(node.copy(lastHeard = 0))
        fun after(meters: Double) = layersStale(drawn, listOf(drawn[0].copy(coordinate = northBy(meters))), 100.0)

        assertFalse(after(40.0))
        assertFalse(after(80.0))
        assertTrue(after(120.0))
    }

    @Test
    fun `any change but a position redraws at once and so does a node coming or going`() {
        val drawn = listOf(node.copy(lastHeard = 0))

        assertTrue(layersStale(drawn, listOf(drawn[0].copy(isOnline = false)), 100.0))
        assertTrue(layersStale(drawn, listOf(drawn[0].copy(shortName = "Z")), 100.0))
        assertTrue(layersStale(drawn, drawn + drawn[0].copy(id = 2), 100.0))
        assertTrue(layersStale(drawn, emptyList(), 100.0))
        assertFalse(layersStale(drawn, drawn, 100.0))
    }

    @Test
    fun `a swap waits while a comet flies and goes ahead as it lands`() = runTest {
        var frames = 0
        awaitNoFlight({ frames < 3 }, boundSeconds = 10.0) {
            frames++
            0.5
        }

        assertEquals(3, frames)
    }

    @Test
    fun `a swap does not wait for a flight longer than its bound`() = runTest {
        var frames = 0
        awaitNoFlight({ true }, boundSeconds = 1.0) {
            frames++
            0.5
        }

        assertEquals(2, frames)
    }

    @Test
    fun `with nothing flying a swap does not wait`() = runTest {
        var frames = 0
        awaitNoFlight({ false }, boundSeconds = 1.0) {
            frames++
            0.5
        }

        assertEquals(0, frames)
    }
}
