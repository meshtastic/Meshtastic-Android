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

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.meshtastic.core.common.util.safeCatching
import org.meshtastic.core.repository.RadioPrefs
import kotlin.coroutines.CoroutineContext

/**
 * The draft of one conversation. Conversations belong to a radio, as typed drafts do in its database, so the radio is
 * part of the key; while it cannot be read, there is no draft. Encoding and decoding run on [context].
 */
internal class ImageDraftKeeper(
    private val store: ImageDraftStore,
    private val radioPrefs: RadioPrefs,
    private val contactKey: String,
    private val context: CoroutineContext,
) {
    private val mutex = Mutex()
    private var dropped = false

    private suspend fun key(): String? = safeCatching {
        "${radioPrefs.awaitDevAddr().orEmpty()}/$contactKey"
    }
        .getOrNull()

    /** The kept sketch, or null. A draft that cannot be read back is deleted. */
    suspend fun load(): ImageSnapshot? = mutex.withLock<ImageSnapshot?> {
        val key = key() ?: return@withLock null
        val bytes = store.read(key) ?: return@withLock null
        withContext(context) { decodeDraft(bytes) }.also { if (it == null) store.delete(key) }
    }

    /** Keeps [sketch], or nothing when it is empty. Does nothing once the draft has been dropped. */
    suspend fun keep(sketch: ImageSnapshot) = mutex.withLock {
        val key = key()
        if (key == null || dropped || !store.keeps) return@withLock
        if (sketch.isEmpty) store.delete(key) else store.write(key, withContext(context) { encodeDraft(sketch) })
    }

    /** Deletes the draft for good: the image was sent or discarded. */
    suspend fun drop() = mutex.withLock {
        dropped = true
        key()?.let { store.delete(it) }
        Unit
    }
}
