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
import io.ktor.client.plugins.HttpTimeout
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.meshtastic.feature.map.terrain.MapterhornElevationTiles
import org.meshtastic.feature.map.terrain.terrainDefaults
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class TerrainHttpTest {
    @Test
    fun `a transient server error is retried before the tile is read`() = runTest {
        val statuses = ArrayDeque(listOf(HttpStatusCode.ServiceUnavailable, HttpStatusCode.NotFound))
        var requests = 0
        val engine = MockEngine {
            requests++
            respond(content = "", status = statuses.removeFirst())
        }

        val tile =
            HttpClient(engine) { terrainDefaults() }
                .use {
                    MapterhornTileSource(MapterhornElevationTiles(it, store = null))
                        .elevationTile(z = 10, x = 163, y = 357)
                }

        assertNull(tile)
        assertEquals(2, requests)
    }

    @Test
    fun `a timed out request is retried before the tile is read`() = runTest {
        var requests = 0
        // On the test scheduler, so the stalled first request and the 200 ms timeout both run on virtual time.
        val engine = MockEngine.create {
            dispatcher = StandardTestDispatcher(testScheduler)
            addHandler {
                requests++
                if (requests == 1) {
                    delay(5_000)
                }
                respond(content = "", status = HttpStatusCode.NotFound)
            }
        }

        val tile =
            HttpClient(engine) {
                terrainDefaults()
                // Only shortens the timeout; plugin order still comes from terrainDefaults().
                install(HttpTimeout) { requestTimeoutMillis = 200 }
            }
                .use {
                    MapterhornTileSource(MapterhornElevationTiles(it, store = null))
                        .elevationTile(z = 10, x = 163, y = 357)
                }

        assertNull(tile)
        assertEquals(2, requests)
    }
}
