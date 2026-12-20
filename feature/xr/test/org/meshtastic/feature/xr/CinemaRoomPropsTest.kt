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
import kotlin.test.assertNull

/** Props load only from the file named for their own room, so one room's props never show in another. */
class CinemaRoomPropsTest {

    @Test
    fun `finds the props glb named for the room beside its geometry`() {
        val dir = Files.createTempDirectory("cinema").toFile()
        listOf("lighthouse.glb", "lighthouse_props.glb", "ham_shack.glb", "ham_shack_ibl.zip").forEach {
            File(dir, it).writeText("")
        }

        val lighthouse = CinemaRoom("lighthouse", File(dir, "lighthouse.glb"), File(dir, "lighthouse_ibl.zip"))
        val shack = CinemaRoom("ham_shack", File(dir, "ham_shack.glb"), File(dir, "ham_shack_ibl.zip"))

        assertEquals(File(dir, "lighthouse_props.glb"), roomProps(lighthouse))
        assertNull(roomProps(shack))
        dir.deleteRecursively()
    }
}
