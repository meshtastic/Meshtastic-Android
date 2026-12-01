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
package org.meshtastic.core.prefs.tak

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import org.meshtastic.core.di.CoroutineDispatchers
import org.meshtastic.core.prefs.di.UiDataStore
import org.meshtastic.core.prefs.store.booleanPrefsKey
import org.meshtastic.core.prefs.store.intPrefsKey
import org.meshtastic.core.repository.TakPrefs

@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class TakPrefsImpl(private val dataStore: UiDataStore, dispatchers: CoroutineDispatchers) : TakPrefs {
    private val scope = CoroutineScope(SupervisorJob() + dispatchers.default)

    override val isTakServerEnabled: StateFlow<Boolean> =
        dataStore.data.map { it[KEY_TAK_SERVER_ENABLED] ?: false }.stateIn(scope, SharingStarted.Eagerly, false)

    override fun setTakServerEnabled(enabled: Boolean) {
        scope.launch { dataStore.edit { prefs -> prefs[KEY_TAK_SERVER_ENABLED] = enabled } }
    }

    override val isMeshToCotEnabled: StateFlow<Boolean> =
        dataStore.data.map { it[KEY_TAK_MESH_TO_COT] ?: false }.stateIn(scope, SharingStarted.Eagerly, false)

    override fun setMeshToCotEnabled(enabled: Boolean) {
        scope.launch { dataStore.edit { prefs -> prefs[KEY_TAK_MESH_TO_COT] = enabled } }
    }

    override val takServerChannel: StateFlow<Int> =
        dataStore.data.map { it[KEY_TAK_SERVER_CHANNEL] ?: 0 }.stateIn(scope, SharingStarted.Eagerly, 0)

    override fun setTakServerChannel(index: Int) {
        scope.launch { dataStore.edit { prefs -> prefs[KEY_TAK_SERVER_CHANNEL] = index } }
    }

    companion object {
        val KEY_TAK_SERVER_ENABLED = booleanPrefsKey("tak_server_enabled")
        val KEY_TAK_MESH_TO_COT = booleanPrefsKey("tak_mesh_to_cot")
        val KEY_TAK_SERVER_CHANNEL = intPrefsKey("tak_server_channel")
    }
}
