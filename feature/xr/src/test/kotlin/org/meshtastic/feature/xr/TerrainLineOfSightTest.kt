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
        val profile = linkProfile(ground(), west, east, 100.0, 100.0, 915.0)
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
        val profile = linkProfile(ground(), west, east, 2.0, 2.0, 915.0)
        assertEquals(LinkVerdict.Marginal, profile.verdict)
        assertTrue(profile.worst.clearance > 0)
        assertTrue(profile.worst.fraction < 0.6)
        assertEquals(LinkVerdict.Blocked, linkProfile(ground(), west, east, 0.0, 0.0, 915.0).verdict)
    }

    @Test
    fun `ridge blocks link and reversing endpoints preserves verdict`() {
        val terrain = ground(ridge = 200f)
        val profile = linkProfile(terrain, west, east, 10.0, 20.0, 915.0)
        val reverse = linkProfile(terrain, east, west, 20.0, 10.0, 915.0)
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
        val profile = linkProfile(terrain, west, east, 10.0, 10.0, 915.0)
        assertEquals(LinkVerdict.Blocked, profile.verdict)
    }

    @Test
    fun `coincident antennas have a finite profile and invalid parameters fail explicitly`() {
        val profile = linkProfile(ground(), west, west, 2.0, 2.0, 915.0)
        assertEquals(0.0, profile.distanceMeters)
        assertTrue(profile.samples.all { it.radius == 0.0 && it.line.isFinite() })
        assertEquals(LinkVerdict.Clear, profile.verdict)
        assertEquals(LinkVerdict.Blocked, ProfileSample(0.0, 5.0, 4.0, 0.0).verdict)
        assertFailsWith<IllegalArgumentException> { linkProfile(ground(), west, east, 2.0, 2.0, 0.0) }
        assertFailsWith<IllegalArgumentException> { linkProfile(ground(), west, east, 2.0, 2.0, 915.0, count = 0) }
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

    private fun ground(ridge: Float = 0f): SpatialTerrainGeometry {
        val size = 5
        val heights = FloatArray(size * size) { if (it % size == size / 2) ridge else 0f }
        val grid = SpatialHeightGrid(size, size, heights, BooleanArray(size * size) { true }, 0f, ridge)
        val frame = SpatialFrame(GeoBounds(south = -0.01, west = -0.01, north = 0.01, east = 0.01))
        return SpatialTerrainGeometry(
            grid,
            SpatialModelTransform(frame, 0.0, ridge.toDouble(), verticalExaggeration = 3.0),
        )
    }
}
