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
import org.meshtastic.feature.map.terrain.GeoBounds
import org.meshtastic.feature.map.terrain.cinema.LookoutSampler
import org.meshtastic.feature.map.terrain.cinema.LookoutSite
import org.meshtastic.feature.map.terrain.cinema.LookoutSiteKind
import org.meshtastic.feature.map.terrain.spatial.ElevationTileSource
import org.meshtastic.feature.map.terrain.spatial.LatLon
import org.meshtastic.feature.map.terrain.spatial.SpatialNodeSnapshot
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

/** A node's marker must stand where the node really is out the windows, relative to the way the room faces. */
class LookoutSightingsTest {
    private object NoTiles : ElevationTileSource {
        override suspend fun elevationTile(z: Int, x: Int, y: Int) = null

        override suspend fun coverage(z: Int, x: Int, y: Int): GeoBounds? = null

        override suspend fun finestDataZoom(): Int? = null
    }

    private val site = LatLon(0.0, 0.0)

    // A ground 100 m below the eye everywhere, out to 20 km.
    private fun ground(facing: Double?, at: LatLon = site) = LookoutGround(
        site = LookoutSite(at, 0f, LookoutSiteKind.COAST, facing),
        eye = 100.0,
        elevations = FloatArray(1),
        distances = doubleArrayOf(20.0, 20_000.0),
        lowest = 0f,
        highest = 0f,
    )

    private fun nodeAt(id: Long, northMeters: Double, eastMeters: Double) = SpatialNodeSnapshot(
        id = id,
        coordinate =
        LatLon(
            northMeters / Geodesy.METERS_PER_DEGREE_LATITUDE,
            eastMeters / Geodesy.METERS_PER_DEGREE_LATITUDE,
        ),
    )

    @Test
    fun `a node in the direction a headland faces is straight ahead`() = runTest(timeout = 10.seconds) {
        val seen = lookoutSightings(ground(facing = 90.0), listOf(nodeAt(1, 0.0, 1_000.0)), LookoutSampler(NoTiles))
        assertTrue(abs(seen.single().point.azimuth) < 0.01)
    }

    @Test
    fun `a node due south of an east-facing room is to its right`() = runTest(timeout = 10.seconds) {
        val seen =
            lookoutSightings(ground(facing = 90.0), listOf(nodeAt(1, -1_000.0, 0.0)), LookoutSampler(NoTiles))
        assertTrue(abs(seen.single().point.azimuth - 90) < 0.01)
    }

    @Test
    fun `a node 100 m below the eye 1 km out is about 5_7 degrees down`() = runTest(timeout = 10.seconds) {
        // atan(100 / 1000) = 5.71 degrees, plus the curve: 1000² / (2 · 7450000) = 0.067 m more drop.
        val seen = lookoutSightings(ground(facing = 0.0), listOf(nodeAt(1, 1_000.0, 0.0)), LookoutSampler(NoTiles))
        assertTrue(abs(seen.single().point.elevation + 5.714) < 0.01)
    }

    @Test
    fun `a node 2 km east across the antimeridian is seen due east`() = runTest(timeout = 10.seconds) {
        // 0.02 degrees of longitude at the equator is 0.02 * 111320 = 2226 m.
        val ground = ground(facing = 0.0, at = LatLon(0.0, 179.99))
        val node = SpatialNodeSnapshot(id = 1, coordinate = LatLon(0.0, -179.99))
        val seen = lookoutSightings(ground, listOf(node), LookoutSampler(NoTiles)).single()
        assertTrue(abs(seen.distance - 2_226.4) < 1)
        assertTrue(abs(seen.point.azimuth - 90) < 0.1)
    }

    @Test
    fun `nodes past the ground and under the tower are left out and the rest come nearest first`() =
        runTest(timeout = 10.seconds) {
            val nodes =
                listOf(nodeAt(1, 5_000.0, 0.0), nodeAt(2, 30_000.0, 0.0), nodeAt(3, 5.0, 0.0), nodeAt(4, 1_000.0, 0.0))
            val seen = lookoutSightings(ground(facing = 0.0), nodes, LookoutSampler(NoTiles))
            assertEquals(listOf(4L, 1L), seen.map { it.node.id })
        }
}
