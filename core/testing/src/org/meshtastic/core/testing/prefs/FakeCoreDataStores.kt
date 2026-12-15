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
package org.meshtastic.core.testing.prefs

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.meshtastic.core.datastore.di.CoreLocalConfigDataStore
import org.meshtastic.core.datastore.di.CoreModuleConfigDataStore
import org.meshtastic.core.datastore.store.Store
import org.meshtastic.proto.LocalConfig
import org.meshtastic.proto.LocalModuleConfig

/** In-memory [Store]: the transform runs under a lock, so concurrent updates cannot interleave a read and its write. */
open class FakeStore<T>(initial: T) : Store<T> {
    private val mutex = Mutex()
    private val state = MutableStateFlow(initial)
    override val data = state

    override suspend fun updateData(transform: (T) -> T): T = mutex.withLock {
        transform(state.value).also { state.value = it }
    }
}

class FakeCoreLocalConfigDataStore(initial: LocalConfig = LocalConfig.Builder().build()) :
    FakeStore<LocalConfig>(initial),
    CoreLocalConfigDataStore

class FakeCoreModuleConfigDataStore(initial: LocalModuleConfig = LocalModuleConfig.Builder().build()) :
    FakeStore<LocalModuleConfig>(initial),
    CoreModuleConfigDataStore
