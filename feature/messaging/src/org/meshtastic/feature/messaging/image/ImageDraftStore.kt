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

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okio.FileSystem
import okio.Path
import org.meshtastic.core.common.util.nowMillis
import org.meshtastic.core.common.util.safeCatching
import kotlin.coroutines.CoroutineContext
import kotlin.time.Duration.Companion.days

/** Unsent images, in storage that is private to the app and left out of backups. */
interface ImageDraftStore {
    /** False where nothing is kept, so that saving is not offered. */
    val keeps: Boolean

    suspend fun read(key: String): ByteArray?

    /** False when [bytes] could not be kept, in which case an older draft is still there. */
    suspend fun write(key: String, bytes: ByteArray): Boolean

    suspend fun delete(key: String)

    /** Whether there is a draft under [key], now and after every change. */
    fun observe(key: String): Flow<Boolean>

    /** Removes what interrupted writes left, and drafts long untouched, but never the one under [keeping]. */
    suspend fun sweep(keeping: String)
}

/** The store of a platform that keeps no drafts. */
class NoImageDrafts : ImageDraftStore {
    override val keeps = false

    override suspend fun read(key: String): ByteArray? = null

    override suspend fun write(key: String, bytes: ByteArray) = false

    override suspend fun delete(key: String) = Unit

    override fun observe(key: String) = flowOf(false)

    override suspend fun sweep(keeping: String) = Unit
}

private const val MAX_DRAFT_BYTES = 16L * 1024 * 1024
private val DRAFT_LIFETIME = 30.days
private const val ASIDE = ".tmp"
private const val DRAFT = ".draft"

/** One file a key under [directory]. A failure to read or write loses the draft and nothing else. */
class FileImageDrafts(
    private val directory: Path,
    private val fileSystem: FileSystem,
    private val context: CoroutineContext,
) : ImageDraftStore {
    override val keeps = true

    // A sweep must not take the file a write is about to move into place.
    private val writing = Mutex()

    private val changes = MutableStateFlow(0)

    override suspend fun read(key: String): ByteArray? = withContext(context) {
        safeCatching {
            val file = file(key)
            val size = fileSystem.metadataOrNull(file)?.size ?: return@safeCatching null
            // Larger than anything written here, so not a draft: the caller deletes what it cannot decode.
            if (size > MAX_DRAFT_BYTES) ByteArray(0) else fileSystem.read(file) { readByteArray() }
        }
            .getOrNull()
    }

    override suspend fun write(key: String, bytes: ByteArray): Boolean = withContext(context) {
        writing.withLock {
            safeCatching {
                fileSystem.createDirectories(directory)
                // Written aside and moved into place, so that a process that dies leaves the old draft or the new
                // one.
                val aside = directory / "${name(key)}$ASIDE"
                fileSystem.write(aside) { write(bytes) }
                fileSystem.atomicMove(aside, file(key))
            }
                .isSuccess
                .also { changes.update { it + 1 } }
        }
    }

    override suspend fun delete(key: String) {
        withContext(context) { safeCatching { fileSystem.delete(file(key)) } }
        changes.update { it + 1 }
    }

    override fun observe(key: String): Flow<Boolean> = changes
        .map { safeCatching { fileSystem.exists(file(key)) }.getOrDefault(false) }
        .distinctUntilChanged()
        .flowOn(context)

    override suspend fun sweep(keeping: String) {
        withContext(context) {
            writing.withLock {
                val oldest = nowMillis - DRAFT_LIFETIME.inWholeMilliseconds
                safeCatching { fileSystem.listOrNull(directory) }
                    .getOrNull()
                    .orEmpty()
                    .forEach { path ->
                        safeCatching {
                            val stale =
                                path.name.endsWith(ASIDE) ||
                                    (fileSystem.metadata(path).lastModifiedAtMillis ?: oldest) < oldest
                            if (stale && path != file(keeping)) fileSystem.delete(path)
                        }
                    }
            }
        }
        changes.update { it + 1 }
    }

    private fun file(key: String) = directory / "${name(key)}$DRAFT"

    // Keys hold characters that file names cannot.
    @OptIn(ExperimentalStdlibApi::class)
    private fun name(key: String) = key.encodeToByteArray().toHexString()
}
