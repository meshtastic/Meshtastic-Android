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

import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import java.io.IOException

@RequiresApi(Build.VERSION_CODES.Q)
internal class MediaStoreDownloads(private val resolver: ContentResolver) : SharedDownloads {
    private val collection = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)

    override fun findOwned(marker: String, name: String): String? = resolver
        .query(
            collection,
            arrayOf(MediaStore.Downloads._ID),
            "${MediaStore.Downloads.RELATIVE_PATH} = ? AND " +
                "(${MediaStore.Downloads.DOWNLOAD_URI} = ? OR ${MediaStore.Downloads.DISPLAY_NAME} = ?)",
            arrayOf(DOWNLOADS_RELATIVE_PATH, marker, name),
            null,
        )
        ?.use { cursor ->
            if (cursor.moveToFirst()) ContentUris.withAppendedId(collection, cursor.getLong(0)).toString() else null
        }

    override fun insertPending(name: String, marker: String): String? {
        val pending =
            ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, name)
                put(MediaStore.Downloads.MIME_TYPE, ZIP_MIME_TYPE)
                put(MediaStore.Downloads.RELATIVE_PATH, DOWNLOADS_RELATIVE_PATH)
                put(MediaStore.Downloads.DOWNLOAD_URI, marker)
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
        return resolver.insert(collection, pending)?.toString()
    }

    override fun write(entry: String, mode: String, bytes: ByteArray) {
        val uri = Uri.parse(entry)
        val stream = resolver.openOutputStream(uri, mode) ?: throw IOException("No output stream for $uri")
        stream.use { it.write(bytes) }
    }

    override fun publish(entry: String) {
        resolver.update(Uri.parse(entry), ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
    }

    override fun discard(entry: String) {
        resolver.delete(Uri.parse(entry), null, null)
    }

    private companion object {
        val DOWNLOADS_RELATIVE_PATH = "${Environment.DIRECTORY_DOWNLOADS}/"
        const val ZIP_MIME_TYPE = "application/zip"
    }
}
