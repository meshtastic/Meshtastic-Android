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
import io.ktor.client.engine.mock.respondError
import io.ktor.client.plugins.HttpTimeout
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.time.Duration.Companion.seconds

class CinemaRoomDownloaderTest {
    private val fileSystem = FakeFileSystem()
    private val disk = CinemaRoomDisk(fileSystem, "/files/cinema".toPath())
    private val room = tentRoom()

    private fun downloader(glb: String? = GLB_BODY, ibl: String? = IBL_BODY) = CinemaRoomDownloader(
        HttpClient(
            MockEngine { request ->
                val body = if (request.url.toString() == GLB_URL) glb else ibl
                if (body == null) respondError(HttpStatusCode.NotFound) else respond(body, HttpStatusCode.OK)
            },
        ),
        disk,
    )

    private fun names() = fileSystem.list(disk.dir).map { it.name }.filterNot { it.startsWith(".") }.toSet()

    @Test
    fun `a verified room lands as both files with no part files and plans ready`() = runTest(timeout = 10.seconds) {
        downloader().download(room)

        assertEquals(setOf("sar_tent.glb", "sar_tent_ibl.zip"), names())
        assertEquals(IBL_BODY, fileSystem.read(disk.path("sar_tent_ibl.zip")) { readUtf8() })
        assertEquals(
            CinemaRoomPlan.Ready(room),
            planCinemaRooms(manifestOf(room), disk.snapshot(), 0).rooms.single(),
        )
    }

    @Test
    fun `a digest mismatch leaves no file`() = runTest(timeout = 10.seconds) {
        val failure = assertFailsWith<CinemaDownloadException> { downloader(glb = "abd").download(room) }

        assertEquals(CinemaDownloadFailure.HASH, failure.reason)
        assertEquals(emptySet(), names())
    }

    @Test
    fun `a body longer than the manifest size fails as a size mismatch and leaves no file`() =
        runTest(timeout = 10.seconds) {
            val failure = assertFailsWith<CinemaDownloadException> { downloader(glb = "abcd").download(room) }

            assertEquals(CinemaDownloadFailure.SIZE, failure.reason)
            assertEquals(emptySet(), names())
        }

    @Test
    fun `a verified glb is not moved into place when the lighting fails`() = runTest(timeout = 10.seconds) {
        val failure = assertFailsWith<CinemaDownloadException> { downloader(ibl = null).download(room) }

        assertEquals(CinemaDownloadFailure.HTTP, failure.reason)
        assertEquals(emptySet(), names())
    }

    @Test
    fun `a failed update keeps the old room whole`() = runTest(timeout = 10.seconds) {
        fileSystem.createDirectories(disk.dir)
        fileSystem.write(disk.path("sar_tent.glb")) { writeUtf8("old glb") }
        fileSystem.write(disk.path("sar_tent_ibl.zip")) { writeUtf8("old lighting") }

        assertFailsWith<CinemaDownloadException> { downloader(ibl = null).download(room) }

        assertEquals(setOf("sar_tent.glb", "sar_tent_ibl.zip"), names())
        assertEquals("old glb", fileSystem.read(disk.path("sar_tent.glb")) { readUtf8() })
    }

    @Test
    fun `a file slower than the client's whole request deadline still downloads`() = runTest(timeout = 10.seconds) {
        // On the test scheduler, so the slow answer and the deadline both run on virtual time.
        val engine = MockEngine.create {
            dispatcher = StandardTestDispatcher(testScheduler)
            addHandler { request ->
                delay(5_000)
                respond(if (request.url.toString() == GLB_URL) GLB_BODY else IBL_BODY, HttpStatusCode.OK)
            }
        }
        val http = HttpClient(engine) { install(HttpTimeout) { requestTimeoutMillis = 200 } }

        CinemaRoomDownloader(http, disk).download(room)

        assertEquals(setOf("sar_tent.glb", "sar_tent_ibl.zip"), names())
    }
}
