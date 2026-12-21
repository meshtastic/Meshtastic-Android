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

class CinemaRoomPlannerTest {
    private val room = tentRoom()
    private val installed =
        CinemaDiskSnapshot(
            files = mapOf("sar_tent.glb" to 3L, "sar_tent_ibl.zip" to 5L),
            verified = mapOf("sar_tent.glb" to GLB_SHA.uppercase(), "sar_tent_ibl.zip" to IBL_SHA),
        )

    private fun planOf(disk: CinemaDiskSnapshot, freeBytes: Long = Long.MAX_VALUE, inUse: Set<String> = emptySet()) =
        planCinemaRooms(manifestOf(room), disk, freeBytes, inUse).rooms.single()

    @Test
    fun `an empty directory needs both files and fits only when free space covers their sum`() {
        val empty = CinemaDiskSnapshot(emptyMap(), emptyMap())

        assertEquals(CinemaRoomPlan.NeedsDownload(room, bytes = 8, fits = true), planOf(empty, freeBytes = 8))
        assertEquals(CinemaRoomPlan.NeedsDownload(room, bytes = 8, fits = false), planOf(empty, freeBytes = 7))
    }

    @Test
    fun `files matching the manifest size and verified digest are ready`() {
        assertEquals(CinemaRoomPlan.Ready(room), planOf(installed))
    }

    @Test
    fun `a file whose digest or size changed is an update of only that file`() {
        val oldGlb = installed.copy(verified = installed.verified + ("sar_tent.glb" to IBL_SHA))
        val shortIbl = installed.copy(files = installed.files + ("sar_tent_ibl.zip" to 4L))

        assertEquals(
            CinemaRoomPlan.Update(room, bytes = 3, fits = true, inUse = true),
            planOf(oldGlb, inUse = setOf("sar_tent")),
        )
        assertEquals(CinemaRoomPlan.Update(room, bytes = 5, fits = true, inUse = false), planOf(shortIbl))
    }

    @Test
    fun `a hand pushed room with no verified digest is an update`() {
        val pushed = installed.copy(verified = emptyMap())

        assertEquals(CinemaRoomPlan.Update(room, bytes = 8, fits = true, inUse = false), planOf(pushed))
    }

    @Test
    fun `a room needing a newer schema is unsupported`() {
        val newer = tentRoom(minSchemaVersion = CINEMA_SCHEMA_VERSION + 1)

        val plan = planCinemaRooms(manifestOf(newer), installed, Long.MAX_VALUE).rooms.single()

        assertEquals(CinemaRoomPlan.Unsupported(newer), plan)
    }

    @Test
    fun `leftovers are removed only when asked and never those of a room in use or downloading`() {
        val disk =
            CinemaDiskSnapshot(
                files =
                mapOf(
                    "sar_tent.glb" to 3L,
                    "sar_tent_ibl.zip" to 5L,
                    "sar_tent_anchors.json" to 9L,
                    "sar_tent_ibl.zip.part" to 2L,
                    "old_room.glb" to 3L,
                    "old_room_ibl.zip" to 5L,
                    "shown.glb" to 3L,
                    "busy.glb.part" to 1L,
                    "future.glb" to 3L,
                ),
                verified = emptyMap(),
            )
        val manifest = manifestOf(room, tentRoom(id = "future", minSchemaVersion = CINEMA_SCHEMA_VERSION + 1))

        val kept = planCinemaRooms(manifest, disk, Long.MAX_VALUE, setOf("shown"), setOf("busy"))
        val cleaned = planCinemaRooms(manifest, disk, Long.MAX_VALUE, setOf("shown"), setOf("busy"), true)

        assertEquals(emptyList(), kept.removals)
        assertEquals(
            listOf("old_room.glb", "old_room_ibl.zip", "sar_tent_anchors.json", "sar_tent_ibl.zip.part"),
            cleaned.removals,
        )
    }

    @Test
    fun `props and globe files and their part files belong to their room`() {
        assertEquals("sar_tent", ownerOf("sar_tent_props.glb"))
        assertEquals("space_cupola", ownerOf("space_cupola_earth_lights.png.part"))
    }
}
