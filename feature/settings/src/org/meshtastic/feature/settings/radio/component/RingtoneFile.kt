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
package org.meshtastic.feature.settings.radio.component

import okio.Buffer
import org.meshtastic.core.common.util.CommonUri
import org.meshtastic.core.repository.FileService

/**
 * The first [maxBytes] bytes of the ringtone file at [uri] as text, or null when it cannot be read. Bounded while
 * reading, so picking a large file by mistake never loads it whole.
 */
internal suspend fun readRingtoneFile(fileService: FileService, uri: CommonUri, maxBytes: Int): String? {
    var text: String? = null
    val read =
        fileService.readAtMost(uri, maxBytes.toLong()) { source ->
            val buffer = Buffer()
            while (buffer.size < maxBytes) {
                if (source.read(buffer, maxBytes - buffer.size) == -1L) break
            }
            text = buffer.readUtf8()
        }
    return text.takeIf { read }
}
