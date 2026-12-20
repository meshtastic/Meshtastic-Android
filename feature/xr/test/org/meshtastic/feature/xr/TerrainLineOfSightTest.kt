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
import org.meshtastic.feature.map.terrain.spatial.SpatialFrame
import org.meshtastic.feature.map.terrain.spatial.SpatialHeightGrid
import org.meshtastic.feature.map.terrain.spatial.SpatialModelTransform
import org.meshtastic.feature.map.terrain.spatial.SpatialNodeSnapshot
import org.meshtastic.feature.map.terrain.spatial.SpatialTerrainGeometry
import org.meshtastic.feature.map.terrain.spatial.Vec3
import org.meshtastic.feature.map.terrain.spatial.terrainHit
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TerrainLineOfSightTest {
    private val west = LatLon(0.0, -0.006)
    private val east = LatLon(0.0, 0.006)

    @Test
    fun `flat profile has physical distances bulge and Fresnel radius regardless of display exaggeration`() {
        val profile = linkProfile(ground(), LinkEnd(west, 100.0), LinkEnd(east, 100.0), 915.0)
        val middle = profile.samples[profile.samples.size / 2]
        val distance = profile.distanceMeters
        assertEquals(1335.84, distance, 0.1)
        assertEquals(distance * distance / (8 * (6371000.0 * 4 / 3)), middle.ground, 1e-5)
        assertEquals(sqrt((299792458.0 / 915e6) * distance / 4), middle.radius, 1e-5)
        assertEquals(100.0, middle.line, 1e-5)
        assertEquals(0.0, profile.samples.first().radius)
        assertEquals(0.0, profile.samples.last().radius)
        assertEquals(LinkVerdict.Clear, profile.verdict)
    }

    @Test
    fun `low antennas lose Fresnel clearance before losing line of sight`() {
        val profile = linkProfile(ground(), LinkEnd(west, 2.0), LinkEnd(east, 2.0), 915.0)
        assertEquals(LinkVerdict.Marginal, profile.verdict)
        assertTrue(profile.worst.clearance > 0)
        assertTrue(profile.worst.fraction < 0.6)
        assertEquals(LinkVerdict.Blocked, linkProfile(ground(), LinkEnd(west, 0.0), LinkEnd(east, 0.0), 915.0).verdict)
    }

    @Test
    fun `ridge blocks link and reversing endpoints preserves verdict`() {
        val terrain = ground(ridge = 200f)
        val profile = linkProfile(terrain, LinkEnd(west, 10.0), LinkEnd(east, 20.0), 915.0)
        val reverse = linkProfile(terrain, LinkEnd(east, 20.0), LinkEnd(west, 10.0), 915.0)
        assertEquals(LinkVerdict.Blocked, profile.verdict)
        assertEquals(profile.verdict, reverse.verdict)
        assertEquals(profile.distanceMeters, reverse.distanceMeters, 1e-5)
        assertTrue(profile.worst.ground > profile.worst.line)
    }

    @Test
    fun `a narrow ridge between the original 96 sample positions still blocks the link`() {
        val columns = 257
        val rows = 129
        val heights = FloatArray(columns * rows) { if (it % columns == 135) 20f else 0f }
        val grid = SpatialHeightGrid(columns, rows, heights, BooleanArray(heights.size) { true }, 0f, 20f)
        val frame = SpatialFrame(GeoBounds(south = -0.01, west = -0.01, north = 0.01, east = 0.01))
        val terrain = SpatialTerrainGeometry(grid, SpatialModelTransform(frame, 0.0, 20.0))
        val profile = linkProfile(terrain, LinkEnd(west, 10.0), LinkEnd(east, 10.0), 915.0)
        assertEquals(LinkVerdict.Blocked, profile.verdict)
    }

    @Test
    fun `coincident antennas have a finite profile and invalid parameters fail explicitly`() {
        val profile = linkProfile(ground(), LinkEnd(west, 2.0), LinkEnd(west, 2.0), 915.0)
        assertEquals(0.0, profile.distanceMeters)
        assertTrue(profile.samples.all { it.radius == 0.0 && it.line.isFinite() })
        assertEquals(LinkVerdict.Clear, profile.verdict)
        assertEquals(LinkVerdict.Blocked, ProfileSample(0.0, 5.0, 4.0, 0.0).verdict)
        assertFailsWith<IllegalArgumentException> { linkProfile(ground(), LinkEnd(west, 2.0), LinkEnd(east, 2.0), 0.0) }
        assertFailsWith<IllegalArgumentException> {
            linkProfile(ground(), LinkEnd(west, 2.0), LinkEnd(east, 2.0), 915.0, count = 0)
        }
    }

    @Test
    fun `relay sees the same-side node but cannot see through the ridge`() {
        val terrain = ground(ridge = 200f)
        val near = SpatialNodeSnapshot(1, LatLon(0.0, -0.004))
        val far = SpatialNodeSnapshot(2, east)
        val markers = listOf(near, far).map { NodeMarker(it, terrain.surfacePosition(it.coordinate)) }
        val plan = relayPlan(terrain, markers, west, 20.0, 915.0) { 20.0 }
        assertEquals(1, plan.seen)
        assertEquals(
            listOf(1L),
            plan.links.filter { it.second.verdict != LinkVerdict.Blocked }.map { it.first.node.id },
        )
        assertEquals(LinkVerdict.Blocked, plan.links.single { it.first.node.id == 2L }.second.verdict)
        assertEquals(terrain.surfacePosition(west), plan.foot)
        assertTrue(plan.top.y > plan.foot.y)
        assertEquals(0, relayPlan(terrain, emptyList(), west, 20.0, 915.0) { 20.0 }.seen)
    }

    @Test
    fun `relay counts a visible node even when Fresnel clearance is only marginal`() {
        val terrain = ground()
        val node = SpatialNodeSnapshot(1, east)
        val plan = relayPlan(terrain, listOf(NodeMarker(node, terrain.surfacePosition(east))), west, 2.0, 915.0) { 2.0 }
        assertEquals(LinkVerdict.Marginal, plan.links.single().second.verdict)
        assertEquals(1, plan.seen)
        assertEquals(LinkVerdict.Clear, ProfileSample(0.5, 0.0, 6.0, 10.0).verdict)
        assertEquals(LinkVerdict.Marginal, ProfileSample(0.5, 0.0, 0.0, 10.0).verdict)
    }

    @Test
    fun `relay surface hit follows relief and excludes skirt misses and rays beneath the surface`() {
        val terrain = ground(ridge = 200f)
        val hit = assertNotNull(terrainHit(terrain, Vec3(0f, 1f, 0f), Vec3(0f, -1f, 0f)))
        assertEquals(0.0, hit.latitude, 1e-5)
        assertEquals(0.0, hit.longitude, 1e-5)
        assertNull(terrainHit(terrain, Vec3(1f, 1f, 0f), Vec3(1f, -1f, 0f)))
        assertNull(terrainHit(terrain, Vec3(0f, -0.1f, 0f), Vec3(0.3f, -0.2f, 0f)))
        assertNull(terrainHit(terrain, Vec3(0f, 1f, 0f), Vec3(0.3f, 1f, 0f)))
        assertNull(terrainHit(terrain, Vec3(0f, -1f, 0f), Vec3(0f, 1f, 0f)))
    }

    @Test
    fun `missing terrain is unknown and never visible but measured flat ground keeps verdicts`() {
        val missing = ground(coverage = { _, _ -> false })
        assertEquals(LinkVerdict.Unknown, linkProfile(missing, LinkEnd(west, 10.0), LinkEnd(east, 10.0), 915.0).verdict)
        val node = SpatialNodeSnapshot(1, east)
        val plan =
            relayPlan(missing, listOf(NodeMarker(node, missing.surfacePosition(east))), west, 10.0, 915.0) { 10.0 }
        assertEquals(0, plan.seen)
        assertEquals(LinkVerdict.Unknown, plan.links.single().second.verdict)
        assertEquals(LinkVerdict.Clear, linkProfile(ground(), LinkEnd(west, 10.0), LinkEnd(east, 10.0), 915.0).verdict)
    }

    @Test
    fun `coverage checks the path and its endpoints without invalidating other links`() {
        val missingMiddle = ground(coverage = { column, _ -> column != 2 })
        assertEquals(
            LinkVerdict.Unknown,
            linkProfile(missingMiddle, LinkEnd(west, 10.0), LinkEnd(east, 10.0), 915.0).verdict,
        )
        val sameSide = LatLon(0.0, -0.004)
        assertEquals(
            LinkVerdict.Clear,
            linkProfile(missingMiddle, LinkEnd(west, 10.0), LinkEnd(sameSide, 10.0), 915.0).verdict,
        )
        val missingEnd = ground(coverage = { column, _ -> column != 1 })
        assertEquals(
            LinkVerdict.Unknown,
            linkProfile(missingEnd, LinkEnd(west, 10.0), LinkEnd(sameSide, 10.0), 915.0).verdict,
        )
        assertEquals(
            LinkVerdict.Unknown,
            linkProfile(missingEnd, LinkEnd(west, 10.0), LinkEnd(west, 10.0), 915.0).verdict,
        )
    }

    @Test
    fun `coincident antennas keep their profile but have no link mesh`() {
        val profile = linkProfile(ground(), LinkEnd(west, 2.0), LinkEnd(west, 2.0), 915.0)
        assertEquals(LinkVerdict.Clear, profile.verdict)
        assertNull(linkMeshData(profile))
        assertNotNull(linkMeshData(linkProfile(ground(), LinkEnd(west, 2.0), LinkEnd(east, 2.0), 915.0)))
    }

    @Test
    fun `a link of one verdict is drawn as one rod`() {
        // Without elevation in the middle, every interval reads Unknown, so the whole link is one color.
        val profile =
            linkProfile(ground(coverage = { column, _ -> column != 2 }), LinkEnd(west, 2.0), LinkEnd(east, 2.0), 915.0)
        assertEquals(LinkVerdict.Unknown, profile.verdict)
        assertTrue(profile.samples.size > 2)
        val oneRod =
            MeshAccumulator().apply { rod(profile.from, profile.to, 0.01f, verdictColor(profile.verdict)) }.build()

        assertEquals(oneRod.vertexCount, assertNotNull(linkMeshData(profile)).vertexCount)
    }

    @Test
    fun `analysis rods use profile antennas and the terrain vertical transform`() {
        val terrain = ground(ridge = 10f)
        val profile = linkProfile(terrain, LinkEnd(west, 2.0), LinkEnd(east, 2.0), 915.0)
        assertEquals(LinkVerdict.Blocked, profile.verdict)
        assertEquals(terrain.transform.height(profile.samples.first().line), profile.from.y)
        assertEquals(terrain.transform.height(profile.samples.last().line), profile.to.y)
        val mesh = assertNotNull(linkMeshData(profile))
        assertTrue(
            mesh.positions.filterIndexed { i, _ -> i % 3 == 1 }.all { it < terrain.groundHeight(LatLon(0.0, 0.0)) },
        )
        val node = SpatialNodeSnapshot(1, east)
        val plan = relayPlan(terrain, listOf(NodeMarker(node, terrain.surfacePosition(east))), west, 7.0, 915.0) { 2.0 }
        assertEquals(terrain.transform.height(7.0), plan.top.y, 1e-6f)
        assertEquals(plan.top, plan.links.single().second.from)
        assertEquals(profile.to, plan.links.single().second.to)
        assertTrue(relayMeshData(plan).vertexCount > 0)
    }

    @Test
    fun `a nearer back face prevents a relay hitting the farther side of a valley`() {
        val size = 5
        val heights = FloatArray(size * size) { kotlin.math.abs(it % size - 2) * 100f }
        val grid = SpatialHeightGrid(size, size, heights, BooleanArray(heights.size) { true }, 0f, 200f)
        val frame = SpatialFrame(GeoBounds(south = -0.01, west = -0.01, north = 0.01, east = 0.01))
        val terrain = SpatialTerrainGeometry(grid, SpatialModelTransform(frame, 0.0, 200.0, verticalExaggeration = 3.0))
        assertNull(terrainHit(terrain, Vec3(-0.4f, 0.1f, 0f), Vec3(0.4f, 0.1f, 0f)))
        assertNotNull(terrainHit(terrain, Vec3(0f, 0.1f, 0f), Vec3(0.4f, 0.1f, 0f)))
    }

    private fun ground(ridge: Float = 0f, coverage: (Int, Int) -> Boolean = { _, _ -> true }): SpatialTerrainGeometry {
        val size = 5
        val heights = FloatArray(size * size) { if (it % size == size / 2) ridge else 0f }
        val grid =
            SpatialHeightGrid(
                size,
                size,
                heights,
                BooleanArray(size * size) { coverage(it % size, it / size) },
                0f,
                ridge,
            )
        val frame = SpatialFrame(GeoBounds(south = -0.01, west = -0.01, north = 0.01, east = 0.01))
        return SpatialTerrainGeometry(
            grid,
            SpatialModelTransform(frame, 0.0, ridge.toDouble(), verticalExaggeration = 3.0),
        )
    }
}
