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

import co.touchlab.kermit.Logger
import java.io.File
import java.io.IOException

/** The shared Downloads collection; an entry is the opaque handle of one row in it. */
internal interface SharedDownloads {
    /** A published row this install saved, found by [marker], or a row saved before markers by [name]. */
    fun findOwned(marker: String, name: String): String?

    /** A hidden row for [name] carrying [marker], or null when the collection refuses to create it. */
    fun insertPending(name: String, marker: String): String?

    fun write(entry: String, mode: String, bytes: ByteArray)

    fun publish(entry: String)

    fun discard(entry: String)
}

internal class AtakImportWriter(
    private val sdkInt: Int,
    private val sharedDownloads: Lazy<SharedDownloads>,
    private val appDownloadsDir: () -> File?,
) {

    @Suppress("TooGenericExceptionCaught")
    fun writeToImportDir(fileName: String, zipBytes: ByteArray): Boolean {
        // Sanitize: fileName originates from untrusted mesh CoT uid attributes.
        val safeName = fileName.replace(UNSAFE_FILE_NAME_CHARS, "_")
        return try {
            val location =
                if (sdkInt >= FIRST_SCOPED_STORAGE_SDK) {
                    writeToSharedDownloads(sharedDownloads.value, safeName, zipBytes)
                } else {
                    // Shared storage needs WRITE_EXTERNAL_STORAGE below API 29; the app's own external dir needs none.
                    writeToAppExternalDownloads(safeName, zipBytes)
                }
            Logger.i { "Route data package written: $safeName (${zipBytes.size} bytes) to $location" }
            true
        } catch (e: Exception) {
            // No throwable: platform file errors carry the path, and the name comes from mesh data.
            Logger.e { "Route data package was not saved: ${e::class.simpleName}" }
            false
        }
    }

    /**
     * Route updates overwrite the row this install saved, found by its marker because a reinstall orphans the old row
     * and MediaProvider renames the new one. Rows saved before the marker match by name.
     */
    private fun writeToSharedDownloads(downloads: SharedDownloads, name: String, bytes: ByteArray): String {
        val marker = ROUTE_MARKER_PREFIX + name
        val existing = downloads.findOwned(marker, name)
        if (existing != null) {
            downloads.write(existing, "wt", bytes)
            return existing
        }

        val inserted = downloads.insertPending(name, marker) ?: throw IOException("MediaStore refused to create $name")
        // A pending row left behind hides this name from the lookup above, so a retry would get a renamed copy.
        var published = false
        try {
            downloads.write(inserted, "w", bytes)
            downloads.publish(inserted)
            published = true
        } finally {
            if (!published) downloads.discard(inserted)
        }
        return inserted
    }

    private fun writeToAppExternalDownloads(name: String, bytes: ByteArray): String {
        val dir = appDownloadsDir() ?: throw IOException("External storage is not available")
        val target = File(dir, name)
        target.writeBytes(bytes)
        return target.absolutePath
    }

    internal companion object {
        const val ROUTE_MARKER_PREFIX = "meshtastic://atak-route/"
        private const val FIRST_SCOPED_STORAGE_SDK = 29
        private val UNSAFE_FILE_NAME_CHARS = Regex("[^a-zA-Z0-9._-]")
    }
}
