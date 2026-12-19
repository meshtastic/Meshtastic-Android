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

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import okio.FileSystem
import okio.Path
import org.meshtastic.core.common.util.safeCatching

/** What is in the rooms directory: each file's size by name, and the SHA-256 each installed file was verified as. */
data class CinemaDiskSnapshot(val files: Map<String, Long>, val verified: Map<String, String>)

/**
 * The cinema rooms directory: room files as `<id><suffix>` ([CinemaRoomFileKind]), downloads in progress as
 * `<name>.part`, and two hidden files, the record of verified digests and the last manifest read.
 */
class CinemaRoomDisk(val fileSystem: FileSystem, val dir: Path) {
    private val lock = Mutex()
    private val recordPath = dir / RECORD_NAME
    private val manifestPath = dir / MANIFEST_NAME

    /** Where a room file lives once installed. */
    fun path(name: String): Path = dir / name

    /** Where a room file is written while it downloads. */
    fun partPath(name: String): Path = dir / "$name$PART_SUFFIX"

    /** The directory as it is now. */
    fun snapshot(): CinemaDiskSnapshot {
        val files =
            if (fileSystem.exists(dir)) {
                fileSystem
                    .list(dir)
                    .filterNot { it.name.startsWith(".") }
                    .mapNotNull { path -> fileSystem.metadataOrNull(path)?.size?.let { path.name to it } }
                    .toMap()
            } else {
                emptyMap()
            }
        return CinemaDiskSnapshot(files, readRecord())
    }

    /** The last manifest text that parsed, or null. */
    fun cachedManifest(): String? =
        if (fileSystem.exists(manifestPath)) fileSystem.read(manifestPath) { readUtf8() } else null

    /** Keeps [text] as the manifest to fall back on. */
    fun cacheManifest(text: String) = writeAtomically(manifestPath, text)

    /**
     * Moves [room]'s verified [kinds] from their part files into place. The glb goes first when it is replaced, so the
     * room is unlisted while its other files change, and comes back last.
     */
    suspend fun commit(room: CinemaRoomEntry, kinds: Set<CinemaRoomFileKind>) = lock.withLock {
        val geometry = path(CinemaRoomFileKind.GEOMETRY.fileName(room.id))
        if (CinemaRoomFileKind.GEOMETRY in kinds) fileSystem.delete(geometry)
        val record = readRecord().toMutableMap()
        CinemaRoomFileKind.entries
            .filter { it in kinds }
            .forEach { kind ->
                val name = kind.fileName(room.id)
                fileSystem.atomicMove(partPath(name), path(name))
                record[name] = room.byKind.getValue(kind).sha256
            }
        writeRecord(record)
    }

    /** Deletes [names] and their part files and record entries, a glb before the rest. */
    suspend fun delete(names: Collection<String>) = lock.withLock {
        names
            .sortedByDescending { it.endsWith(CinemaRoomFileKind.GEOMETRY.suffix) }
            .forEach { name ->
                fileSystem.delete(path(name))
                fileSystem.delete(partPath(name))
            }
        writeRecord(readRecord() - names.toSet())
    }

    // An unreadable record only makes every file look stale, so the rooms download again.
    private fun readRecord(): Map<String, String> = if (fileSystem.exists(recordPath)) {
        safeCatching { json.decodeFromString<Map<String, String>>(fileSystem.read(recordPath) { readUtf8() }) }
            .getOrDefault(emptyMap())
    } else {
        emptyMap()
    }

    private fun writeRecord(record: Map<String, String>) = writeAtomically(recordPath, json.encodeToString(record))

    private fun writeAtomically(target: Path, text: String) {
        fileSystem.createDirectories(dir)
        val temp = dir / "${target.name}$PART_SUFFIX"
        fileSystem.write(temp) { writeUtf8(text) }
        fileSystem.atomicMove(temp, target)
    }

    companion object {
        /** The suffix of a file still downloading. */
        const val PART_SUFFIX = ".part"
        private const val RECORD_NAME = ".verified.json"
        private const val MANIFEST_NAME = ".manifest.json"
        private val json = Json { ignoreUnknownKeys = true }
    }
}
