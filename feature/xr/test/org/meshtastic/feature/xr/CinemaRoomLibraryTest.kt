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

import androidx.compose.runtime.mutableStateOf
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import okio.ByteString.Companion.encodeUtf8
import org.meshtastic.feature.cinema.catalog.CINEMA_MANIFEST_URL
import org.meshtastic.feature.cinema.catalog.CinemaRoomPlan
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.seconds

class CinemaRoomLibraryTest {
    private val filesDir = Files.createTempDirectory("files").toFile()
    private val dir = File(filesDir, "cinema")
    private val release = CINEMA_MANIFEST_URL.substringBeforeLast('/')
    private val storage = "https://storage.example.test"

    // Roles and file names as 3d-assets' manifest.py writes them.
    private val roles =
        mapOf(
            "geometry" to "space_cupola.glb",
            "lighting" to "space_cupola_ibl.zip",
            "anchors" to "space_cupola_anchors.json",
            "props" to "space_cupola_props.glb",
            "earthGround" to "space_cupola_earth_ground.png",
            "earthLights" to "space_cupola_earth_lights.png",
            "earthClouds" to "space_cupola_earth_clouds.png",
        )

    private val manifest: String
        get() {
            val files =
                roles.entries.joinToString { (role, name) ->
                    val sha = name.encodeUtf8().sha256().hex()
                    """"$role":{"url":"$release/$name","size":${name.length},"sha256":"$sha"}"""
                }
            return """{"schemaVersion":1,"rooms":[{"id":"space_cupola","nameKey":"space_cupola","files":{$files}}]}"""
        }

    /** A GitHub release: every asset URL redirects to storage, where a file's body is its own name. */
    private val http =
        HttpClient(
            MockEngine { request ->
                val url = request.url.toString()
                val name = url.substringAfterLast('/')
                when {
                    url.startsWith(release) ->
                        respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, "$storage/$name"))

                    name == "cinema-rooms.json" -> respond(manifest, HttpStatusCode.OK)

                    else -> respond(name, HttpStatusCode.OK)
                }
            },
        )

    @AfterTest
    fun deleteFiles() {
        filesDir.deleteRecursively()
    }

    @Test
    fun `a published room downloads into the files the room scenes read`() = runTest(timeout = 10.seconds) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val catalog = cinemaCatalog(http, dir, scope)
        val installed = InstalledRooms(dir)

        catalog.refresh()
        catalog.start("space_cupola")
        withContext(Dispatchers.Default) { catalog.rooms.first { it.single().plan is CinemaRoomPlan.Ready } }
        installed.reload()

        val room = installed.rooms.single()
        assertEquals("space_cupola", room.name)
        val read =
            listOf(room.geometry, room.lighting, CinemaRoomFiles.anchors(room), CinemaRoomFiles.props(room)) +
                listOf("ground", "lights", "clouds").map { CinemaRoomFiles.earth(dir, it) }
        assertEquals(roles.values.toList(), read.map { it.readText() })
        scope.cancel()
    }

    @Test
    fun `a room that lands ahead of the shown one leaves it shown`() = runTest(timeout = 10.seconds) {
        fun push(id: String) = listOf("$id.glb", "${id}_ibl.zip").forEach { File(dir, it).writeText(id) }
        dir.mkdirs()
        push("lighthouse")
        val installed = InstalledRooms(dir)
        val focus = NodeFocus(mutableStateOf(null), mutableStateOf(null), show = null)
        val state = FullSpaceState(false, focus, installed, mutableStateOf(false), mutableStateOf(null))
        state.roomIndex = 0

        push("ham_shack")
        installed.reload()

        assertEquals(listOf("ham_shack", "lighthouse"), state.rooms.map { it.name })
        assertEquals("lighthouse", state.room?.name)
    }
}
