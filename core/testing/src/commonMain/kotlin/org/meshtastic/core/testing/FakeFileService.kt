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
package org.meshtastic.core.testing

import okio.Buffer
import okio.BufferedSink
import okio.BufferedSource
import org.meshtastic.core.common.util.CommonUri
import org.meshtastic.core.repository.FileService

/** In-memory [FileService]: [write] stores what the block produced, [read] replays it. */
class FakeFileService : FileService {
    private val files = mutableMapOf<String, ByteArray>()

    /** Every [write] target, in order. */
    val writtenUris = mutableListOf<CommonUri>()

    override suspend fun write(uri: CommonUri, block: suspend (BufferedSink) -> Unit): Boolean {
        val buffer = Buffer()
        block(buffer)
        files[uri.toString()] = buffer.readByteArray()
        writtenUris += uri
        return true
    }

    override suspend fun read(uri: CommonUri, block: suspend (BufferedSource) -> Unit): Boolean {
        val bytes = files[uri.toString()] ?: return false
        block(Buffer().write(bytes))
        return true
    }

    fun readBytes(uri: CommonUri): ByteArray = files[uri.toString()] ?: error("Missing file for $uri")

    fun readText(uri: CommonUri): String = readBytes(uri).decodeToString()
}
