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

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.meshtastic.core.common.util.safeCatching
import org.meshtastic.core.repository.RadioPrefs
import kotlin.concurrent.Volatile
import kotlin.coroutines.CoroutineContext

/** The saved address that stands for no radio. */
private const val NO_RADIO = "n"

/** The key of the draft of [contactKey] on the saved radio; null when none is saved or it cannot be read. */
private suspend fun RadioPrefs.draftKey(contactKey: String): String? = safeCatching {
    awaitDevAddr()
}
    .getOrNull()
    ?.takeUnless { it.isBlank() || it == NO_RADIO }
    ?.let { "$it/$contactKey" }

/** Whether the conversation [contactKey] has a draft on the saved radio. */
internal fun ImageDraftStore.observeDraft(radioPrefs: RadioPrefs, contactKey: String): Flow<Boolean> = flow {
    val key = radioPrefs.draftKey(contactKey) ?: return@flow
    emitAll(observe(key))
}

/** Deletes the drafts of conversations that are being deleted. */
internal suspend fun ImageDraftStore.deleteDrafts(radioPrefs: RadioPrefs, contactKeys: List<String>) {
    contactKeys.forEach { contactKey -> radioPrefs.draftKey(contactKey)?.let { delete(it) } }
}

/**
 * The draft of one conversation. Conversations belong to a radio, as typed drafts do in its database, so the radio is
 * part of the key; without a radio there is no draft. A draft holds no reply target: one started as a reply and opened
 * elsewhere sends as whatever that editor was opened for. Encoding and decoding run on [context].
 */
internal class ImageDraftKeeper(
    private val store: ImageDraftStore,
    private val radioPrefs: RadioPrefs,
    private val contactKey: String,
    private val context: CoroutineContext,
) {
    private val mutex = Mutex()

    @Volatile private var dropped = false

    private suspend fun key(): String? = radioPrefs.draftKey(contactKey)

    /** Whether there is somewhere to keep a draft. */
    suspend fun canKeep(): Boolean = store.keeps && key() != null

    /** The kept sketch, or null. A draft that cannot be read back is deleted, and old ones are swept. */
    suspend fun load(): ImageSnapshot? = mutex.withLock<ImageSnapshot?> {
        val key = key() ?: return@withLock null
        store.sweep(keeping = key)
        val bytes = store.read(key) ?: return@withLock null
        withContext(context) { decodeDraft(bytes) }.also { if (it == null) store.delete(key) }
    }

    /**
     * Keeps [sketch], or nothing when it is empty. False when a sketch that should have been kept was not. Does nothing
     * once the draft has been dropped.
     */
    suspend fun keep(sketch: ImageSnapshot): Boolean = mutex.withLock {
        val key = key()
        when {
            dropped -> true
            sketch.isEmpty -> true.also { key?.let { store.delete(it) } }
            key == null -> false
            else -> store.write(key, withContext(context) { encodeDraft(sketch) })
        }
    }

    /** Deletes the draft for good: the image was sent or discarded. */
    suspend fun drop() {
        dropped = true
        withContext(NonCancellable) { mutex.withLock { key()?.let { store.delete(it) } } }
    }
}
