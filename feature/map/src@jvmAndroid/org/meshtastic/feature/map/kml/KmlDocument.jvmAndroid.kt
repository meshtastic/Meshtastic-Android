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
package org.meshtastic.feature.map.kml

import co.touchlab.kermit.Logger
import org.meshtastic.feature.map.layers.MAX_KMZ_INFLATED_BYTES
import org.meshtastic.feature.map.layers.isKmzArchive
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipInputStream

actual val kmzSupported: Boolean = true

actual fun readKmlDocument(bytes: ByteArray): String? = if (bytes.isKmzArchive()) {
    ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
        val budget = InflateBudget(MAX_KMZ_INFLATED_BYTES)
        var document: String? = null
        var entry = zip.nextEntry
        while (entry != null && document == null) {
            val isKml = !entry.isDirectory && entry.name.endsWith(".kml", ignoreCase = true)
            val data = budget.read(zip, keep = isKml) ?: break
            if (isKml) document = data.decodeToString() else entry = zip.nextEntry
        }
        document
    }
} else {
    bytes.decodeToString()
}

actual fun readKmlArchiveImages(bytes: ByteArray, hrefs: Set<String>, budgetBytes: Long): Map<String, ByteArray> {
    if (hrefs.isEmpty() || !bytes.isKmzArchive()) return emptyMap()
    val images = mutableMapOf<String, ByteArray>()
    val budget = InflateBudget(budgetBytes)
    ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
        var entry = zip.nextEntry
        while (entry != null) {
            val wanted = !entry.isDirectory && entry.name in hrefs
            val data = budget.read(zip, keep = wanted) ?: break
            if (wanted) images[entry.name] = data
            entry = zip.nextEntry
        }
    }
    return images
}

/**
 * Every byte a pass over an archive inflates, wanted entries and skipped ones alike, counted against one cap.
 *
 * `ZipInputStream.nextEntry` inflates whatever is left of the current entry, so each entry is read to its end here
 * instead, and a refused entry ends the pass: moving on would inflate the rest of it outside the cap. The header's size
 * is never trusted; a hostile zip lies there. `InputStream.readNBytes` is API 33+ on Android; minSdk is 26.
 */
private class InflateBudget(private var left: Long) {
    private val buffer = ByteArray(DEFAULT_BUFFER_SIZE)

    /** The current entry inflated ([keep]) or drained, or null once it would pass the cap. */
    fun read(zip: ZipInputStream, keep: Boolean): ByteArray? {
        val out = ByteArrayOutputStream()
        var read = zip.read(buffer)
        while (read != -1) {
            left -= read
            if (left < 0) {
                Logger.withTag("KmlDocument").w { "Refusing a KMZ past its inflate cap" }
                return null
            }
            if (keep) out.write(buffer, 0, read)
            read = zip.read(buffer)
        }
        return out.toByteArray()
    }
}
