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
package org.meshtastic.feature.cinema.catalog

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.seconds

class CinemaCatalogTest {
    private val manifestUrl = "https://example.test/cinema.json"
    private val manifest =
        """{"schemaVersion":1,"rooms":[{"id":"sar_tent","nameKey":"sar_tent","files":{
        |"geometry":{"url":"$GLB_URL","size":3,"sha256":"$GLB_SHA"},
        |"lighting":{"url":"$IBL_URL","size":5,"sha256":"$IBL_SHA"}}}]}"""
            .trimMargin()

    @Test
    fun `a canceled download leaves nothing listed and the room needing download`() = runTest(timeout = 10.seconds) {
        val fileSystem = FakeFileSystem()
        val disk = CinemaRoomDisk(fileSystem, "/files/cinema".toPath())
        val http =
            HttpClient(
                MockEngine { request ->
                    when (request.url.toString()) {
                        manifestUrl -> respond(manifest, HttpStatusCode.OK)
                        GLB_URL -> respond(GLB_BODY, HttpStatusCode.OK)
                        else -> awaitCancellation()
                    }
                },
            )
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val catalog = CinemaCatalog(http, disk, manifestUrl, freeBytes = { Long.MAX_VALUE }, scope = scope)
        catalog.refresh()

        catalog.start("sar_tent")
        withContext(Dispatchers.Default) {
            catalog.rooms.first { it.single().download == CinemaDownload.Running(done = 3, total = 8) }
            catalog.cancel("sar_tent")
            catalog.rooms.first { it.single().download == null }
        }

        assertEquals(
            CinemaRoomPlan.NeedsDownload(tentRoom(), bytes = 8, fits = true),
            catalog.rooms.value.single().plan,
        )
        assertEquals(emptyList(), fileSystem.list(disk.dir).map { it.name }.filterNot { it.startsWith(".") })
        scope.cancel()
    }
}
