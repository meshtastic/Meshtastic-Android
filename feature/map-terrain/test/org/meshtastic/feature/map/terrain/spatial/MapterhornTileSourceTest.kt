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

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.test.runTest
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem
import org.meshtastic.feature.map.terrain.ElevationTile
import org.meshtastic.feature.map.terrain.MapterhornElevationTiles
import org.meshtastic.feature.map.terrain.RegionTerrain
import org.meshtastic.feature.map.terrain.TerrainSource
import org.meshtastic.feature.map.terrain.TerrainTileStore
import org.meshtastic.feature.map.terrain.TileIndex
import org.meshtastic.feature.map.terrain.bounds
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MapterhornTileSourceTest {
    private val bytes = byteArrayOf(1, 2, 3)
    private val grid = ElevationTile(4, 4, FloatArray(16) { it.toFloat() })
    private val parent = TileIndex(12, 655, 1430)
    private val child = TileIndex(13, 2 * 655 + 1, 2 * 1430)

    private fun source(online: Boolean): MapterhornTileSource {
        val http =
            HttpClient(
                MockEngine {
                    check(online) { "offline" }
                    respond(content = bytes, status = HttpStatusCode.OK)
                },
            )
        val region = TerrainTileStore(FakeFileSystem(), "/region".toPath())
        region.writeTile(TerrainSource.GLOBAL, parent, bytes)
        val offline = listOf(RegionTerrain(region, parent.bounds()))
        return MapterhornTileSource(
            MapterhornElevationTiles(http, store = null, offline = offline, decode = { grid }, concurrency = 1),
        )
    }

    @Test
    fun aTileServedFromARegionStandInIsReported() = runTest {
        val source = source(online = false)

        source.elevationTile(child.zoom, child.x, child.y)

        assertTrue(source.servedStandIn)
    }

    @Test
    fun exactTilesLeaveTheStandInFlagClear() = runTest {
        val source = source(online = true)

        source.elevationTile(child.zoom, child.x, child.y)

        assertFalse(source.servedStandIn)
    }
}
