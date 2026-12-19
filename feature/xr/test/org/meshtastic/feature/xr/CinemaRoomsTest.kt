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

import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals

/** A room loads only with its IBL beside it, so the cinema button must not offer one that has none. */
class CinemaRoomsTest {

    @Test
    fun `offers each glb that has its lighting zip, by name`() {
        val dir = Files.createTempDirectory("cinema").toFile()
        listOf(
            "lighthouse.glb",
            "lighthouse_ibl.zip",
            "ham_shack.glb",
            "ham_shack_ibl.zip",
            "sky_deck.glb",
            "notes.txt",
        )
            .forEach { File(dir, it).writeText("") }

        val rooms = cinemaRooms(dir)

        assertEquals(listOf("ham_shack", "lighthouse"), rooms.map { it.name })
        assertEquals(File(dir, "ham_shack_ibl.zip"), rooms.first().lighting)
        dir.deleteRecursively()
    }
}
