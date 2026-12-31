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
package org.meshtastic.core.takserver

/**
 * Platform-specific zip archive creation.
 *
 * Each entry in [entries] is a mapping of zip entry name to its raw byte content.
 */
internal expect object ZipArchiver {
    /** @throws IllegalArgumentException if an entry name climbs or is absolute, see [requireSafeZipEntryName]. */
    fun createZip(entries: Map<String, ByteArray>): ByteArray
}

/** An entry name is written as given, so one that climbs or is absolute would place the file outside the folder. */
internal fun requireSafeZipEntryName(name: String) {
    val safe =
        name.none { it == '\\' || it.code == 0 } &&
            name.split('/').all { segment -> segment.isNotEmpty() && segment != "." && segment != ".." }
    require(safe) { "Zip entry name leaves the folder it is unpacked to" }
}
