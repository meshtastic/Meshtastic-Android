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

import org.meshtastic.feature.cinema.catalog.CinemaDownload
import org.meshtastic.feature.cinema.catalog.CinemaFile
import org.meshtastic.feature.cinema.catalog.CinemaRoomEntry
import org.meshtastic.feature.cinema.catalog.CinemaRoomFiles
import org.meshtastic.feature.cinema.catalog.CinemaRoomPlan
import org.meshtastic.feature.cinema.catalog.CinemaRoomState
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CinemaPickerRowsTest {
    private fun onDisk(id: String) = CinemaRoom(id, File("$id.glb"), File("${id}_ibl.zip"))

    private fun entry(id: String): CinemaRoomEntry {
        val file = CinemaFile("https://example.test/$id", size = 4, sha256 = "0".repeat(64))
        return CinemaRoomEntry(id, nameKey = id, files = CinemaRoomFiles(geometry = file, lighting = file))
    }

    private fun needed(id: String) = CinemaRoomState(CinemaRoomPlan.NeedsDownload(entry(id), bytes = 8, fits = true))

    private fun update(id: String, download: CinemaDownload? = null) =
        CinemaRoomState(CinemaRoomPlan.Update(entry(id), bytes = 4, fits = true, inUse = false), download)

    @Test
    fun `a hand pushed room the manifest does not name opens beside one that needs its download`() {
        val rows = cinemaPickerRows(listOf(onDisk("my_room")), listOf(needed("lighthouse")))

        assertEquals(listOf("lighthouse", "my_room"), rows.map { it.id })
        assertEquals(listOf(false, true), rows.map { it.canOpen })
        assertEquals(listOf(CinemaOffer(bytes = 8, fits = true), null), rows.map { it.offer })
    }

    @Test
    fun `with no manifest every room on disk still opens`() {
        val rows = cinemaPickerRows(listOf(onDisk("ham_shack"), onDisk("my_room")), emptyList())

        assertEquals(listOf("ham_shack", "my_room"), rows.filter { it.canOpen }.map { it.id })
    }

    @Test
    fun `an installed room with an update opens and can be deleted until the update runs or it is shown`() {
        val idle = cinemaPickerRows(listOf(onDisk("sky_deck")), listOf(update("sky_deck"))).single()
        val running = update("sky_deck", CinemaDownload.Running(done = 1, total = 4))
        val updating = cinemaPickerRows(listOf(onDisk("sky_deck")), listOf(running)).single()

        assertTrue(idle.canOpen)
        assertTrue(idle.canDelete(shownId = "lighthouse"))
        assertFalse(idle.canDelete(shownId = "sky_deck"))
        assertFalse(updating.canOpen)
        assertFalse(updating.canDelete(shownId = null))
    }
}
