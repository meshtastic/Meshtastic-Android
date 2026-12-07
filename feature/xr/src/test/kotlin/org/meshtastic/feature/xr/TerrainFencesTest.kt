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
import org.meshtastic.feature.map.terrain.spatial.SpatialCircle
import org.meshtastic.feature.map.terrain.spatial.SpatialFrame
import org.meshtastic.feature.map.terrain.spatial.SpatialHeightGrid
import org.meshtastic.feature.map.terrain.spatial.SpatialModelTransform
import org.meshtastic.feature.map.terrain.spatial.SpatialTerrainGeometry
import org.meshtastic.feature.map.terrain.spatial.SpatialWaypointSnapshot
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TerrainFencesTest {
    /** The table's circle, 800 m round and so 1600 m across: a ground meter is 1/1600 of a model unit. */
    private val circle = SpatialCircle(47.61, -122.33, 800.0)
    private val centre = LatLon(circle.latitude, circle.longitude)
    private val frame = SpatialFrame(circle.bounds)

    private fun geometry(top: Float): SpatialTerrainGeometry {
        val size = 9
        // Rising evenly from sea level in the west to [top] meters in the east.
        val heights = FloatArray(size * size) { top * (it % size) / (size - 1) }
        val grid = SpatialHeightGrid(size, size, heights, BooleanArray(size * size) { true }, 0f, top)
        return SpatialTerrainGeometry(grid, SpatialModelTransform(frame, 0.0, top.toDouble()))
    }

    private val flat = geometry(0f)

    private fun fence(at: LatLon = centre, radius: Int? = null, box: GeoBounds? = null) =
        SpatialWaypointSnapshot(1, at, "", "", radius, box)

    private fun eastOf(from: LatLon, meters: Double) =
        LatLon(from.latitude, from.longitude + meters / circle.metersPerDegreeLongitude)

    /**
     * One rod is eight quads, each with two corners round the start and two round the end. A rod's four corners sum to
     * nothing round either end, so the vertices average to the middle of the rod. Each side is drawn twice, the second
     * time reversed: of the first, the first two vertices of a quad are round the start and the last two round the end.
     */
    private class Rod(val vertices: List<FloatArray>) {
        val middle = FloatArray(3) { axis -> vertices.sumOf { it[axis].toDouble() }.toFloat() / vertices.size }
        val start = ends(0)
        val end = ends(2)

        private fun ends(first: Int) = FloatArray(3) { axis ->
            // Four quads wound the first way: every other one, each twice round the end.
            vertices
                .filterIndexed { i, _ -> (i / 4) % 2 == 0 && (i % 4 == first || i % 4 == first + 1) }
                .sumOf { it[axis].toDouble() }
                .toFloat() / (vertices.size / 4)
        }
    }

    private fun rods(mesh: TerrainMeshData?): List<Rod> {
        mesh ?: return emptyList()
        assertEquals(0, mesh.vertexCount % VERTICES_PER_ROD)
        return List(mesh.vertexCount / VERTICES_PER_ROD) { rod ->
            Rod(List(VERTICES_PER_ROD) { v -> FloatArray(3) { mesh.positions[(rod * VERTICES_PER_ROD + v) * 3 + it] } })
        }
    }

    @Test
    fun `a ring sits at its radius from its centre in table units whatever the latitude`() {
        val mesh = fenceMeshData(flat, listOf(fence(radius = 20)), circle)

        val ring = rods(mesh)
        // 20 m is the radius, so the rods' middles are on its chords: the radius times the half step's cosine.
        val expected = 20f / 1600f * cos(PI / ring.size).toFloat()
        assertTrue(ring.size >= 24, "a small ring still has a round outline")
        for (rod in ring) assertEquals(expected, hypot(rod.middle[0], rod.middle[2]), 1e-5f)
        // East and west are as far out as north and south.
        assertEquals(ring.maxOf { it.middle[0] }, ring.maxOf { -it.middle[2] }, 1e-3f)
    }

    @Test
    fun `an outline is draped on a tilted ground and rides the fence lift above it`() {
        val tilted = geometry(top = 300f)
        val box = TINY_BOX

        val mesh = fenceMeshData(tilted, listOf(fence(box = box)), circle)

        val edges = rods(mesh)
        assertEquals(4, edges.size, "the box is under a grid cell on a side: one rod an edge")
        val corners =
            listOf(
                LatLon(box.south, box.west) to LatLon(box.south, box.east),
                LatLon(box.south, box.east) to LatLon(box.north, box.east),
                LatLon(box.north, box.east) to LatLon(box.north, box.west),
                LatLon(box.north, box.west) to LatLon(box.south, box.west),
            )
        for ((index, corner) in corners.withIndex()) {
            val from = tilted.surfacePosition(corner.first, FENCE_LIFT)
            val to = tilted.surfacePosition(corner.second, FENCE_LIFT)
            assertEquals((from.x + to.x) / 2, edges[index].middle[0], 1e-5f)
            assertEquals((from.y + to.y) / 2, edges[index].middle[1], 1e-5f)
            assertEquals((from.z + to.z) / 2, edges[index].middle[2], 1e-5f)
        }
        assertTrue(edges[1].middle[1] > edges[3].middle[1], "the east edge is higher than the west on this ground")
    }

    @Test
    fun `a box is four straight edges, the north one along one z and the west one along one x`() {
        val box = TINY_BOX

        val edges = rods(fenceMeshData(flat, listOf(fence(box = box)), circle))

        val north = frame.localPosition(box.north, centre.longitude, 0.0).z / 1600f
        val west = frame.localPosition(centre.latitude, box.west, 0.0).x / 1600f
        // Rods: south, east, north, west. The ends of a rod sit half its width either side of its middle.
        assertEquals(north, edges[2].middle[2], 1e-5f)
        assertEquals(0f, edges[2].middle[0], 1e-5f)
        assertEquals(west, edges[3].middle[0], 1e-5f)
        assertEquals(0f, edges[3].middle[2], 1e-5f)
        assertTrue(edges[2].vertices.all { kotlin.math.abs(it[2] - north) < 2 * FENCE_HALF })
        assertTrue(edges[3].vertices.all { kotlin.math.abs(it[0] - west) < 2 * FENCE_HALF })
    }

    @Test
    fun `a fence wholly outside the table or with no shape draws nothing`() {
        val far = eastOf(centre, 5_000.0)

        assertNull(fenceMeshData(flat, listOf(fence(at = far, radius = 100)), circle))
        assertNull(fenceMeshData(flat, listOf(fence()), circle))
        assertNull(fenceMeshData(flat, emptyList(), circle))
    }

    @Test
    fun `a ring larger than the table is not drawn although its centre is on it`() {
        assertNull(fenceMeshData(flat, listOf(fence(radius = 5_000)), circle))
    }

    @Test
    fun `a ring too small to show is left out`() {
        // One meter is 0.000625 of a model unit: thinner than the rod is wide.
        assertNull(fenceMeshData(flat, listOf(fence(radius = 1)), circle))
        assertNotNull(fenceMeshData(flat, listOf(fence(radius = 20)), circle))
    }

    @Test
    fun `a ring over the rim is cut at it`() {
        val whole = rods(fenceMeshData(flat, listOf(fence(radius = 300)), circle))

        val cut = rods(fenceMeshData(flat, listOf(fence(at = eastOf(centre, 700.0), radius = 300)), circle))

        assertTrue(cut.isNotEmpty())
        assertTrue(cut.size < whole.size, "some of the ring is off the table")
        // The table is a disk of radius 0.5 model units: both ends of every segment drawn are on it.
        for (rod in cut) {
            assertTrue(hypot(rod.start[0], rod.start[2]) <= 0.5f + 1e-4f, "a segment starts off the disk")
            assertTrue(hypot(rod.end[0], rod.end[2]) <= 0.5f + 1e-4f, "a segment ends off the disk")
        }
        // The ring crosses the rim twice, and the segments crossing it are drawn up to it.
        val ends = cut.flatMap { listOf(it.start, it.end) }
        assertEquals(2, ends.count { kotlin.math.abs(hypot(it[0], it[2]) - 0.5f) < 1e-4f })
    }

    @Test
    fun `a ring reaching half a meter onto the table is still drawn`() {
        // 900.5 m out with a 101 m radius, its nearest point is 799.5 m from the centre of the 800 m table: one of its
        // points is on the table and both segments either side of it run off.
        val mesh = fenceMeshData(flat, listOf(fence(at = eastOf(centre, 900.5), radius = 101)), circle)

        val cut = rods(mesh)
        assertTrue(cut.isNotEmpty())
        for (rod in cut) {
            assertTrue(hypot(rod.start[0], rod.start[2]) <= 0.5f + 1e-4f, "a segment starts off the disk")
            assertTrue(hypot(rod.end[0], rod.end[2]) <= 0.5f + 1e-4f, "a segment ends off the disk")
        }
    }

    @Test
    fun `a waypoint just outside the table still draws the part of its ring that crosses it`() {
        val outside = fence(at = eastOf(centre, 900.0), radius = 300)
        val far = fence(at = eastOf(centre, 5_000.0), radius = 300)

        val wanted = waypointKey(listOf(outside, far.copy(id = 2)), circle)
        val layer = waypointLayer(flat, wanted, circle)

        assertEquals(listOf(1), wanted.map { it.id })
        assertTrue(layer.markers.isEmpty(), "its pin is off the table")
        val cut = rods(layer.fences)
        assertTrue(cut.isNotEmpty())
        for (rod in cut) {
            assertTrue(hypot(rod.start[0], rod.start[2]) <= 0.5f + 1e-4f, "a segment starts off the disk")
            assertTrue(hypot(rod.end[0], rod.end[2]) <= 0.5f + 1e-4f, "a segment ends off the disk")
        }
    }

    @Test
    fun `a circle and a box on one waypoint are both drawn`() {
        val box = GeoBounds(south = 47.6095, west = -122.3305, north = 47.6105, east = -122.3295)

        val both = fenceMeshData(flat, listOf(fence(radius = 100, box = box)), circle)
        val ring = fenceMeshData(flat, listOf(fence(radius = 100)), circle)
        val rectangle = fenceMeshData(flat, listOf(fence(box = box)), circle)

        assertEquals(
            assertNotNull(ring).vertexCount + assertNotNull(rectangle).vertexCount,
            assertNotNull(both).vertexCount,
        )
    }
}

private const val VERTICES_PER_ROD = 32

/** About 9 m by 8 m round the table's middle: each edge is shorter than a grid cell, so it is one rod. */
private val TINY_BOX = GeoBounds(south = 47.60996, west = -122.33006, north = 47.61004, east = -122.32994)
