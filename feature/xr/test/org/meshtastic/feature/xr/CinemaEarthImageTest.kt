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

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertNull

/** An Earth image that is there but cannot be read counts as absent, so the room loads without it. */
class CinemaEarthImageTest {

    @Test
    fun `an image that cannot be read counts as absent`() {
        val dir = Files.createTempDirectory("cinema").toFile()
        val file = CinemaRoomFiles.earth(dir, "ground").apply { writeText("png") }
        assertContentEquals("png".toByteArray(), earthImage(dir, "ground"))

        file.setReadable(false)

        // Root reads past the permission, so there is no failed read to check there.
        if (!file.canRead()) assertNull(earthImage(dir, "ground"))
        dir.deleteRecursively()
    }
}
