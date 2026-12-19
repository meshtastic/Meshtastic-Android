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
package org.meshtastic.core.repository

import okio.BufferedSink
import okio.BufferedSource
import org.meshtastic.core.common.util.CommonUri

/**
 * Abstracts file system operations (like reading from or writing to URIs) so that ViewModels can remain
 * platform-independent.
 */
interface FileService {
    /**
     * Opens a file or URI for writing and provides a [BufferedSink]. The sink is automatically closed after [block]
     * execution. Returns true if successful, false otherwise.
     */
    suspend fun write(uri: CommonUri, block: suspend (BufferedSink) -> Unit): Boolean

    /**
     * Opens a file or URI for reading and provides a [BufferedSource]. The source is automatically closed after [block]
     * execution. Returns true if successful, false otherwise.
     */
    suspend fun read(uri: CommonUri, block: suspend (BufferedSource) -> Unit): Boolean

    /**
     * Like [read], for a caller that consumes at most [maxBytes]. A platform that must load a file whole before handing
     * it over, such as a browser, loads only that much; streaming platforms read as usual.
     */
    suspend fun readAtMost(uri: CommonUri, maxBytes: Long, block: suspend (BufferedSource) -> Unit): Boolean =
        read(uri, block)
}
