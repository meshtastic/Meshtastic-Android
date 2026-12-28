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

package org.meshtastic.feature.messaging.image

import kotlinx.coroutines.withContext
import okio.FileSystem
import okio.Path
import org.meshtastic.core.common.util.safeCatching
import kotlin.coroutines.CoroutineContext

/** Unsent images, in storage that is private to the app and left out of backups. */
interface ImageDraftStore {
    /** False where nothing is kept, so that saving is not offered. */
    val keeps: Boolean

    suspend fun read(key: String): ByteArray?

    suspend fun write(key: String, bytes: ByteArray)

    suspend fun delete(key: String)
}

/** The store of a platform that keeps no drafts. */
class NoImageDrafts : ImageDraftStore {
    override val keeps = false

    override suspend fun read(key: String): ByteArray? = null

    override suspend fun write(key: String, bytes: ByteArray) = Unit

    override suspend fun delete(key: String) = Unit
}

private const val MAX_DRAFT_BYTES = 16L * 1024 * 1024

/** One file a key under [directory]. A failure to read or write loses the draft and nothing else. */
class FileImageDrafts(
    private val directory: Path,
    private val fileSystem: FileSystem,
    private val context: CoroutineContext,
) : ImageDraftStore {
    override val keeps = true

    override suspend fun read(key: String): ByteArray? = withContext(context) {
        safeCatching {
            val file = file(key)
            val size = fileSystem.metadataOrNull(file)?.size ?: return@safeCatching null
            // Larger than anything written here, so not a draft: the caller deletes what it cannot decode.
            if (size > MAX_DRAFT_BYTES) ByteArray(0) else fileSystem.read(file) { readByteArray() }
        }
            .getOrNull()
    }

    override suspend fun write(key: String, bytes: ByteArray) {
        withContext(context) {
            safeCatching {
                fileSystem.createDirectories(directory)
                // Written aside and moved into place, so that a process that dies leaves the old draft or the new one.
                val aside = directory / "${name(key)}.tmp"
                fileSystem.write(aside) { write(bytes) }
                fileSystem.atomicMove(aside, file(key))
            }
        }
    }

    override suspend fun delete(key: String) {
        withContext(context) { safeCatching { fileSystem.delete(file(key)) } }
    }

    private fun file(key: String) = directory / "${name(key)}.draft"

    // Keys hold characters that file names cannot.
    @OptIn(ExperimentalStdlibApi::class)
    private fun name(key: String) = key.encodeToByteArray().toHexString()
}
