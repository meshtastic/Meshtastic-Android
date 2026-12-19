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

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.meshtastic.feature.map.terrain.GeoBounds
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class SpatialTerrainKeeperTest {
    private val seattle = LatLon(47.6, -122.33)
    private val tacoma = LatLon(47.25, -122.44)
    private val berlin = LatLon(52.5, 13.4)
    private val mesh = listOf(SpatialNodeSnapshot(1, seattle, isConnectedRadio = true), SpatialNodeSnapshot(2, tacoma))
    private val gibibyte = 1024L * 1024 * 1024
    private val limits = SpatialStorageLimits(maxRegionBytes = gibibyte, maxTotalBytes = gibibyte)

    private fun region(id: String, bounds: GeoBounds, managed: Boolean, bytes: Long = 0) = SpatialOfflineRegion(
        id = id,
        bounds = bounds,
        hasTerrain = true,
        hasBasemap = false,
        managedBy = SpatialTerrainAutoDecision.MANAGER.takeIf { managed },
        totalByteCount = bytes,
    )

    /** A managed region around Seattle that leaves Tacoma out. */
    private fun smallManaged(bytes: Long = 0) =
        region("managed", GeoBounds(47.55, -122.4, 47.65, -122.3), managed = true, bytes = bytes)

    private fun decide(
        nodes: List<SpatialNodeSnapshot>,
        regions: List<SpatialOfflineRegion>,
        growOnly: Boolean = false,
    ) = SpatialTerrainKeep.decide(nodes, regions, SpatialTerrainBackoff(), nowMillis = 0, growOnly, limits)

    private fun GeoBounds.contains(point: LatLon) = point.latitude in south..north && point.longitude in west..east

    @Test
    fun `kept area covers the mesh and leaves out nodes far from the radio`() {
        val area =
            assertIs<SpatialTerrainAutoDecision.Create>(decide(mesh + SpatialNodeSnapshot(3, berlin), emptyList()))
        assertTrue(area.area.contains(seattle) && area.area.contains(tacoma))
        assertFalse(area.area.contains(berlin))
    }

    @Test
    fun `no positioned node keeps nothing`() {
        assertEquals(SpatialTerrainAutoDecision.None, decide(emptyList(), emptyList()))
    }

    @Test
    fun `terrain the user downloaded counts as covered without a street map`() {
        val users = region("user", GeoBounds(46.0, -124.0, 49.0, -121.0), managed = false)
        assertEquals(SpatialTerrainAutoDecision.None, decide(mesh, listOf(users)))
    }

    @Test
    fun `managed region grows only while there is room under the quota`() {
        // The region being replaced is freed, so a quota it fills alone still has room.
        val grown = assertIs<SpatialTerrainAutoDecision.Expand>(decide(mesh, listOf(smallManaged(bytes = gibibyte))))
        assertEquals("managed", grown.replacing)
        val users = region("user", GeoBounds(10.0, 10.0, 11.0, 11.0), managed = false, bytes = gibibyte)
        assertEquals(
            SpatialTerrainAutoDecision.Blocked(SpatialTerrainBlock.STORAGE),
            decide(mesh, listOf(smallManaged(), users)),
        )
    }

    @Test
    fun `max zoom is the deepest that fits the tile limit`() {
        // Inside one z18 tile, so one tile per zoom: zoom z costs z + 1 tiles.
        val oneTile = GeoBounds(south = 47.6001, west = -122.33, north = 47.6002, east = -122.3299)
        assertEquals(18, SpatialTerrainKeep.maxZoom(oneTile, maxTiles = 19))
        assertEquals(12, SpatialTerrainKeep.maxZoom(oneTile, maxTiles = 13))
        assertNull(SpatialTerrainKeep.maxZoom(oneTile, maxTiles = 6))
        // 22.5 km wide, past the 20 km a regional extract is for: 16 tiles to z11 and 20 to z12.
        val wide = GeoBounds(south = 47.6001, west = -122.5, north = 47.6002, east = -122.2)
        assertEquals(12, SpatialTerrainKeep.maxZoom(wide, maxTiles = Int.MAX_VALUE))
        assertEquals(11, SpatialTerrainKeep.maxZoom(wide, maxTiles = 19))
    }

    private class FakeRegions(
        var regions: List<SpatialOfflineRegion>,
        private val download: suspend () -> Boolean = { true },
    ) : SpatialTerrainRegions {
        val targets = mutableListOf<GeoBounds>()

        override suspend fun list() = regions

        override suspend fun downloadManaged(bounds: GeoBounds): Boolean {
            targets += bounds
            val done = download()
            if (done) {
                regions = listOf(SpatialOfflineRegion("new", bounds, true, false, SpatialTerrainAutoDecision.MANAGER))
            }
            return done
        }
    }

    private class Host(var enabled: Boolean = true, var failReads: Int = 0) {
        var reads = 0
    }

    private fun TestScope.keeper(regions: FakeRegions, host: Host = Host()): SpatialTerrainKeeper {
        val keeper =
            SpatialTerrainKeeper(
                regions = regions,
                nodes = {
                    host.reads++
                    check(host.reads > host.failReads) { "database is resetting" }
                    mesh
                },
                enabled = { host.enabled },
                radio = { 1 },
                limits = limits,
                nowMillis = { currentTime },
            )
        backgroundScope.launch { keeper.run() }
        return keeper
    }

    private fun TestScope.advanceTo(millis: Long) {
        advanceTimeBy(millis - currentTime)
        runCurrent()
    }

    @Test
    fun `checks soon after launch then every five minutes`() = runTest(timeout = 10.seconds) {
        val regions = FakeRegions(listOf(smallManaged()))
        val host = Host()
        keeper(regions, host)
        advanceTo(29_999)
        assertEquals(0, host.reads)
        advanceTo(329_999)
        assertEquals(1, host.reads)
        advanceTo(330_000)
        assertEquals(2, host.reads)
        assertEquals(1, regions.targets.size)
    }

    @Test
    fun `setting off downloads nothing`() = runTest(timeout = 10.seconds) {
        val regions = FakeRegions(listOf(smallManaged()))
        val host = Host(enabled = false)
        val keeper = keeper(regions, host)
        advanceTo(600_000)
        keeper.tableOpened()
        assertEquals(0, host.reads)
        assertTrue(regions.targets.isEmpty())
    }

    @Test
    fun `only the open table makes the region and the app check then follows`() = runTest(timeout = 10.seconds) {
        val regions = FakeRegions(emptyList())
        val host = Host()
        val keeper = keeper(regions, host)
        advanceTo(600_000)
        assertEquals(0, host.reads)
        keeper.tableOpened()
        assertEquals(1, regions.targets.size)
        advanceTo(630_000)
        assertEquals(2, host.reads)
    }

    @Test
    fun `failed download waits ten minutes before the next try`() = runTest(timeout = 10.seconds) {
        val regions = FakeRegions(listOf(smallManaged()), download = { false })
        keeper(regions)
        advanceTo(629_999)
        assertEquals(1, regions.targets.size)
        advanceTo(630_000)
        assertEquals(2, regions.targets.size)
    }

    @Test
    fun `failed node read is tried again on the next tick`() = runTest(timeout = 10.seconds) {
        val regions = FakeRegions(listOf(smallManaged()))
        val host = Host(failReads = 1)
        keeper(regions, host)
        advanceTo(60_000)
        assertEquals(2, host.reads)
        assertEquals(1, regions.targets.size)
    }

    @Test
    fun `stuck download is cancelled at the timeout`() = runTest(timeout = 10.seconds) {
        var cancelled = false
        val regions =
            FakeRegions(
                listOf(smallManaged()),
                download = {
                    try {
                        awaitCancellation()
                    } finally {
                        cancelled = true
                    }
                },
            )
        keeper(regions)
        advanceTo(929_999)
        assertFalse(cancelled)
        advanceTo(930_000)
        assertTrue(cancelled)
    }
}
