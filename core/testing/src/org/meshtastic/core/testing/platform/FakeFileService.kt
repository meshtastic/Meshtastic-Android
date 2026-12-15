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
package org.meshtastic.core.testing.platform

import okio.Buffer
import okio.BufferedSink
import okio.BufferedSource
import org.meshtastic.core.common.util.CommonUri
import org.meshtastic.core.repository.FileService

/**
 * In-memory [FileService]: [write] stores what the block produced, [read] replays it. [writeSucceeds] false makes every
 * [write] fail without running its block; [readMissingAsEmpty] makes a [read] of an unwritten uri succeed with no
 * bytes.
 */
class FakeFileService(private val writeSucceeds: Boolean = true, private val readMissingAsEmpty: Boolean = false) :
    FileService {
    private val files = mutableMapOf<String, ByteArray>()

    /** Everything successful writes produced, concatenated. */
    val written = Buffer()

    /** Number of [write] calls, failed ones included. */
    var writes = 0
        private set

    /** Every [write] target, in order. */
    val writtenUris = mutableListOf<CommonUri>()

    override suspend fun write(uri: CommonUri, block: suspend (BufferedSink) -> Unit): Boolean {
        writes++
        if (!writeSucceeds) return false
        val buffer = Buffer()
        block(buffer)
        val bytes = buffer.readByteArray()
        written.write(bytes)
        files[uri.toString()] = bytes
        writtenUris += uri
        return true
    }

    override suspend fun read(uri: CommonUri, block: suspend (BufferedSource) -> Unit): Boolean {
        val bytes = files[uri.toString()] ?: (if (readMissingAsEmpty) ByteArray(0) else return false)
        block(Buffer().write(bytes))
        return true
    }

    fun readBytes(uri: CommonUri): ByteArray = files[uri.toString()] ?: error("Missing file for $uri")

    fun readText(uri: CommonUri): String = readBytes(uri).decodeToString()
}
