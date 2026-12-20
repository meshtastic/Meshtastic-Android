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
package org.meshtastic.core.service

import co.touchlab.kermit.Logger
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import okio.BufferedSink
import okio.BufferedSource
import okio.buffer
import okio.sink
import okio.source
import org.meshtastic.core.common.util.CommonUri
import org.meshtastic.core.di.CoroutineDispatchers
import org.meshtastic.core.repository.FileService
import java.io.File
import java.net.URI
import java.nio.file.Files
import java.nio.file.StandardCopyOption

@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class JvmFileService(private val dispatchers: CoroutineDispatchers) : FileService {
    override suspend fun write(uri: CommonUri, block: suspend (BufferedSink) -> Unit): Boolean =
        withContext(dispatchers.io) {
            try {
                // A failed export must never leave the selected profile truncated. Stage alongside
                // the destination so the final rename stays on the same filesystem.
                val target = uri.toFile().absoluteFile.toPath()
                val directory = Files.createDirectories(target.parent)
                val staged = Files.createTempFile(directory, ".export-", ".tmp")
                try {
                    staged.toFile().sink().buffer().use { sink -> block(sink) }
                    Files.move(staged, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
                } finally {
                    Files.deleteIfExists(staged)
                }
                true
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                Logger.e { "Failed to write file" }
                false
            }
        }

    override suspend fun read(uri: CommonUri, block: suspend (BufferedSource) -> Unit): Boolean =
        withContext(dispatchers.io) {
            try {
                val file = uri.toFile()
                file.source().buffer().use { source -> block(source) }
                true
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                Logger.e { "Failed to read file" }
                false
            }
        }

    /** The desktop file pickers hand back `file:` URIs; anything else is taken as a plain path. */
    private fun CommonUri.toFile(): File {
        val text = toString()
        val parsed = runCatching { URI(text) }.getOrNull()
        return if (parsed?.scheme == "file") File(parsed) else File(text)
    }
}
