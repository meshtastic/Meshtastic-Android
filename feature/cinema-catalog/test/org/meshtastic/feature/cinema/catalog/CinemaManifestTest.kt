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

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class CinemaManifestTest {
    private fun file(url: String, size: Int, sha: String) = """{"url":"$url","size":$size,"sha256":"$sha"}"""

    private val glb = file(GLB_URL, 3, GLB_SHA)
    private val ibl = file(IBL_URL, 5, IBL_SHA)

    @Test
    fun `unknown fields and file roles are ignored and optional fields take their defaults`() {
        val text =
            """{"schemaVersion":1,"publisher":"3d-assets","rooms":[{"id":"sar_tent","nameKey":"sar_tent","tint":3,
            |"files":{"geometry":$glb,"lighting":$ibl,"audio":$glb}}]}"""
                .trimMargin()

        val manifest = assertNotNull(parseCinemaManifest(text))

        assertEquals(1, manifest.minSchemaVersion)
        assertNull(manifest.generated)
        val room = manifest.rooms.single()
        assertEquals(1, room.minSchemaVersion)
        assertNull(room.files.anchors)
        assertEquals(setOf(CinemaRoomFileKind.GEOMETRY, CinemaRoomFileKind.LIGHTING), room.byKind.keys)
    }

    @Test
    fun `a newer writer is read but a manifest needing a newer reader is not`() {
        val room = """{"id":"sar_tent","nameKey":"sar_tent","files":{"geometry":$glb,"lighting":$ibl}}"""

        val newer = parseCinemaManifest("""{"schemaVersion":2,"minSchemaVersion":1,"rooms":[$room]}""")
        val breaking = parseCinemaManifest("""{"schemaVersion":2,"minSchemaVersion":2,"rooms":[$room]}""")

        assertEquals(listOf("sar_tent"), newer?.rooms?.map { it.id })
        assertNull(breaking)
    }

    @Test
    fun `a room with a bad id or file is dropped alone and a repeated id keeps the first`() {
        fun room(id: String, geometry: String = glb, lighting: String? = ibl) =
            """{"id":"$id","nameKey":"k","files":{"geometry":$geometry${lighting?.let {
                ",\"lighting\":$it"
            } ?: ""}}}"""
        val rooms =
            listOf(
                room("sar_tent"),
                room("ham_shack", lighting = null),
                room("../escape"),
                room("lighthouse", geometry = file("http://example.test/a.glb", 3, GLB_SHA)),
                room("castle", geometry = file(GLB_URL, 3, GLB_SHA.drop(1))),
                room("tower", geometry = file(GLB_URL, 0, GLB_SHA)),
                """{"id":"sar_tent","nameKey":"second","files":{"geometry":$glb,"lighting":$ibl}}""",
            )

        val manifest = parseCinemaManifest("""{"schemaVersion":1,"rooms":[${rooms.joinToString(",")}]}""")

        assertEquals(listOf("sar_tent" to "k"), manifest?.rooms?.map { it.id to it.nameKey })
    }

    @Test
    fun `a 3d-assets room keeps its hyphenated id and stores props and globe files under its id`() {
        val files = """"geometry":$glb,"lighting":$ibl,"props":$glb,"earthGround":$ibl,"earthClouds":$ibl"""
        val text = """{"schemaVersion":1,"rooms":[{"id":"castle_tower-gray","nameKey":"k","files":{$files}}]}"""

        val room = assertNotNull(parseCinemaManifest(text)).rooms.single()

        assertEquals(
            setOf(
                "castle_tower-gray.glb",
                "castle_tower-gray_ibl.zip",
                "castle_tower-gray_props.glb",
                "castle_tower-gray_earth_ground.png",
                "castle_tower-gray_earth_clouds.png",
            ),
            room.byKind.map { (kind, _) -> kind.fileName(room.id) }.toSet(),
        )
    }

    @Test
    fun `text that is not a manifest is not read`() {
        assertNull(parseCinemaManifest("<html>404</html>"))
        assertNull(parseCinemaManifest("""{"rooms":[]}"""))
    }
}
