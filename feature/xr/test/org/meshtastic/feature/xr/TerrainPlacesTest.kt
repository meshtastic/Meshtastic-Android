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

import org.meshtastic.feature.map.terrain.GeoBounds
import org.meshtastic.feature.map.terrain.spatial.LatLon
import org.meshtastic.feature.map.terrain.spatial.PlaceKind
import org.meshtastic.feature.map.terrain.spatial.PlaceLabel
import org.meshtastic.feature.map.terrain.spatial.PlacedLabel
import org.meshtastic.feature.map.terrain.spatial.SpatialFrame
import org.meshtastic.feature.map.terrain.spatial.SpatialHeightGrid
import org.meshtastic.feature.map.terrain.spatial.SpatialModelTransform
import org.meshtastic.feature.map.terrain.spatial.SpatialPlaceLabels
import org.meshtastic.feature.map.terrain.spatial.SpatialTerrainGeometry
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TerrainPlacesTest {
    /** About 2 km on a side, sea level in the west rising to 300 m in the east. */
    private val geometry: SpatialTerrainGeometry
        get() {
            val frame = SpatialFrame(GeoBounds(south = 47.60, west = -122.34, north = 47.62, east = -122.31))
            val heights = FloatArray(9) { (it % 3) * 150f }
            val grid = SpatialHeightGrid(3, 3, heights, BooleanArray(9) { true }, 0f, 300f)
            return SpatialTerrainGeometry(grid, SpatialModelTransform(frame, 0.0, 300.0))
        }

    @Test
    fun `a name that does not fit the row starts a new row below the tallest cell`() {
        val cells = TerrainPlaces.shelves(listOf(600 to 60, 300 to 40, 200 to 30, 100 to 20), width = 1024)

        assertEquals(
            listOf(
                AtlasCell(0, 0, 600, 60),
                AtlasCell(600, 0, 300, 40),
                AtlasCell(0, 60, 200, 30),
                AtlasCell(200, 60, 100, 20),
            ),
            cells,
        )
    }

    @Test
    fun `a name lies level on the highest ground under it with north at the top of its cell`() {
        val geometry = geometry
        val transform = geometry.transform
        val label = PlaceLabel("Aa", LatLon(47.61, -122.325), PlaceKind.Town, 0.0, 0)
        val cell = AtlasCell(left = 256, top = 30, width = 300, height = 60)

        val mesh =
            TerrainPlaces.meshData(
                listOf(PlacedLabel(label, "Aa", centerX = 0f, centerY = 0f, width = 96f, height = 16f)),
                listOf(cell),
                atlasHeight = 120,
                geometry,
            )

        fun x(v: Int) = mesh.positions[v * 3]
        fun y(v: Int) = mesh.positions[v * 3 + 1]
        fun z(v: Int) = mesh.positions[v * 3 + 2]
        val northWest = (0 until 4).first { x(it) < 0 && z(it) < 0 }
        val southEast = (0 until 4).first { x(it) > 0 && z(it) > 0 }
        // 300 pixels are 100 points of the 1024 across the table.
        val width = 100f / SpatialPlaceLabels.CANVAS_POINTS * 2 * transform.diskRadius
        assertEquals(width, x(southEast) - x(northWest), 1e-5f)
        assertEquals(width / 5, z(southEast) - z(northWest), 1e-5f)
        assertEquals(listOf(0.25f, 0.25f), listOf(mesh.uvs[northWest * 2], mesh.uvs[northWest * 2 + 1]))
        assertEquals(listOf(556f / 1024, 0.75f), listOf(mesh.uvs[southEast * 2], mesh.uvs[southEast * 2 + 1]))

        val eastEdge = geometry.groundHeight(transform.coordinate(x(southEast), 0f))
        assertTrue(eastEdge > geometry.groundHeight(label.position))
        (0 until 4).forEach { assertEquals(eastEdge + TerrainPlaces.LIFT, y(it), 1e-5f) }
    }
}
