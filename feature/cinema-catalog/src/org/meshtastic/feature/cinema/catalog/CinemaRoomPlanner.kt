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

/** What a room needs before it can be shown. */
sealed interface CinemaRoomPlan {
    val room: CinemaRoomEntry

    /** Every file is on disk as the manifest describes it. */
    data class Ready(override val room: CinemaRoomEntry) : CinemaRoomPlan

    /** Nothing on disk yet: [bytes] to download, which [fits] in the free space. */
    data class NeedsDownload(override val room: CinemaRoomEntry, val bytes: Long, val fits: Boolean) : CinemaRoomPlan

    /**
     * An older copy is on disk: [bytes] of changed files to download. An [inUse] room is not updated until it is
     * closed.
     */
    data class Update(override val room: CinemaRoomEntry, val bytes: Long, val fits: Boolean, val inUse: Boolean) :
        CinemaRoomPlan

    /** The room needs a newer app; any copy already on disk is kept. */
    data class Unsupported(override val room: CinemaRoomEntry) : CinemaRoomPlan
}

/** Each manifest room's plan, and the leftover files to remove. */
data class CinemaCatalogPlan(val rooms: List<CinemaRoomPlan>, val removals: List<String>)

/** The room files on disk that are missing or differ from the manifest, by kind. */
fun CinemaRoomEntry.staleFiles(disk: CinemaDiskSnapshot): Map<CinemaRoomFileKind, CinemaFile> =
    byKind.filter { (kind, file) ->
        val name = kind.fileName(id)
        disk.files[name] != file.size || !disk.verified[name].equals(file.sha256, ignoreCase = true)
    }

/**
 * Plans every room in [manifest] against [disk] and [freeBytes]. Leftovers (files no manifest room names, and stale
 * part files) are listed for removal only when [removeLeftovers], and never those of a room in [inUse] or
 * [downloading].
 */
fun planCinemaRooms(
    manifest: CinemaManifest,
    disk: CinemaDiskSnapshot,
    freeBytes: Long,
    inUse: Set<String> = emptySet(),
    downloading: Set<String> = emptySet(),
    removeLeftovers: Boolean = false,
): CinemaCatalogPlan {
    val rooms = manifest.rooms.map { room -> planRoom(room, disk, freeBytes, room.id in inUse) }
    val removals =
        if (removeLeftovers) {
            val kept = manifest.rooms.flatMap { room -> room.keptNames() }.toSet()
            val protected = inUse + downloading
            disk.files.keys.filter { it !in kept && ownerOf(it) !in protected }.sorted()
        } else {
            emptyList()
        }
    return CinemaCatalogPlan(rooms, removals)
}

private fun planRoom(room: CinemaRoomEntry, disk: CinemaDiskSnapshot, freeBytes: Long, inUse: Boolean) =
    if (!room.isSupported) {
        CinemaRoomPlan.Unsupported(room)
    } else {
        val stale = room.staleFiles(disk)
        val bytes = stale.values.sumOf { it.size }
        when {
            stale.isEmpty() -> CinemaRoomPlan.Ready(room)

            CinemaRoomFileKind.entries.none { it.fileName(room.id) in disk.files } ->
                CinemaRoomPlan.NeedsDownload(room, bytes, bytes <= freeBytes)

            else -> CinemaRoomPlan.Update(room, bytes, bytes <= freeBytes, inUse)
        }
    }

// An unsupported room keeps every file it may have, since an older copy still shows.
private fun CinemaRoomEntry.keptNames(): List<String> = if (isSupported) {
    byKind.keys.map { it.fileName(id) }
} else {
    CinemaRoomFileKind.entries.map { it.fileName(id) }
}

/** The room id a file in the rooms directory belongs to. */
internal fun ownerOf(name: String): String {
    val base = name.removeSuffix(CinemaRoomDisk.PART_SUFFIX)
    return CinemaRoomFileKind.entries.firstOrNull { base.endsWith(it.suffix) }?.let { base.removeSuffix(it.suffix) }
        ?: base
}
