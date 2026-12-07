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
package org.meshtastic.feature.map.terrain

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.respondError
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.test.runTest
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MapterhornElevationTilesTest {

    private var requests = 0
    private val fetched = byteArrayOf(1, 2, 3)
    private val corrupt = byteArrayOf(9, 9)
    private val grid = ElevationTile(4, 4, FloatArray(16) { it.toFloat() })
    private val decode: (ByteArray) -> ElevationTile = { bytes ->
        check(!bytes.contentEquals(corrupt)) { "corrupt tile" }
        grid
    }

    // The tile (655, 1430) at z12, and one z13 child of it: odd x is its right half, even y its top half.
    private val parent = TileIndex(12, 655, 1430)
    private val child = TileIndex(13, 2 * 655 + 1, 2 * 1430)

    private fun client(handler: (Int) -> Unit = {}) = HttpClient(
        MockEngine {
            requests++
            handler(requests)
            respond(content = fetched, status = HttpStatusCode.OK)
        },
    )

    private fun regionHoldingParent(): RegionTerrain {
        val store = TerrainTileStore(FakeFileSystem(), "/region".toPath())
        store.writeTile(TerrainSource.GLOBAL, parent, fetched)
        return RegionTerrain(store, parent.bounds())
    }

    @Test
    fun aFetchedTileIsReadFromDiskByTheNextInstance() = runTest {
        val store = TerrainTileStore(FakeFileSystem(), "/cache".toPath())
        val http = client()

        MapterhornElevationTiles(http, store, decode = decode).tile(12, 655, 1430)
        val second = MapterhornElevationTiles(http, store, decode = decode).tile(12, 655, 1430)

        assertNotNull(second)
        assertEquals(1, requests)
    }

    @Test
    fun aNotFoundTileIsNullAndNothingIsStored() = runTest {
        val store = TerrainTileStore(FakeFileSystem(), "/cache".toPath())
        val http = HttpClient(MockEngine { respondError(HttpStatusCode.NotFound) })

        val tile = MapterhornElevationTiles(http, store, decode = decode).tile(12, 655, 1430)

        assertNull(tile)
        assertFalse(store.hasTile(TerrainSource.GLOBAL, parent))
    }

    @Test
    fun aServerErrorThrowsInsteadOfBecomingSeaLevel() = runTest {
        val http = HttpClient(MockEngine { respondError(HttpStatusCode.InternalServerError) })

        assertFailsWith<IllegalStateException> {
            MapterhornElevationTiles(http, store = null, decode = decode).tile(12, 655, 1430)
        }
    }

    @Test
    fun aFailedRequestIsAttemptedOnceWithoutAnExtraClientRetry() = runTest {
        val http = client { error("connection reset") }

        assertFailsWith<IllegalStateException> {
            MapterhornElevationTiles(http, store = null, decode = decode).tile(12, 655, 1430)
        }
        assertEquals(1, requests)
    }

    @Test
    fun aStoredTileThatDoesNotDecodeIsReplacedByOneFreshDownload() = runTest {
        val store = TerrainTileStore(FakeFileSystem(), "/cache".toPath())
        store.writeTile(TerrainSource.GLOBAL, parent, corrupt)

        val tile = MapterhornElevationTiles(client(), store, decode = decode).tile(12, 655, 1430)

        assertNotNull(tile)
        assertEquals(1, requests)
        assertContentEquals(fetched, store.readTile(TerrainSource.GLOBAL, parent))
    }

    @Test
    fun aRegionsCoarserTileStandsInWhenTheNetworkIsDown() = runTest {
        val http = client { error("offline") }

        val loaded =
            MapterhornElevationTiles(http, store = null, offline = listOf(regionHoldingParent()), decode = decode)
                .tile(child.zoom, child.x, child.y)

        assertNotNull(loaded)
        assertTrue(loaded.standIn)
        assertEquals(2, loaded.tile.width)
        assertContentEquals(floatArrayOf(2f, 3f, 6f, 7f), loaded.tile.elevations)
    }

    @Test
    fun afterANetworkFailureLaterTilesComeFromTheRegionWithoutAskingTheNetwork() = runTest {
        val http = client { count -> if (count == 1) error("offline") }
        val tiles =
            MapterhornElevationTiles(http, store = null, offline = listOf(regionHoldingParent()), decode = decode)

        // Far from the region, so nothing can stand in and the first failure surfaces.
        assertFailsWith<IllegalStateException> { tiles.tile(12, 100, 100) }
        val afterFailure = requests
        val loaded = tiles.tile(child.zoom, child.x, child.y)

        assertNotNull(loaded)
        assertTrue(loaded.standIn)
        assertEquals(afterFailure, requests)
    }
}
