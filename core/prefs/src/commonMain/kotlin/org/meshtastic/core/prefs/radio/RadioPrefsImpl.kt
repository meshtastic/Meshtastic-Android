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
package org.meshtastic.core.prefs.radio

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import org.meshtastic.core.di.CoroutineDispatchers
import org.meshtastic.core.prefs.di.RadioDataStore
import org.meshtastic.core.prefs.store.stringPrefsKey
import org.meshtastic.core.repository.RadioPrefs

@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class RadioPrefsImpl(private val dataStore: RadioDataStore, dispatchers: CoroutineDispatchers) : RadioPrefs {
    private val scope = CoroutineScope(SupervisorJob() + dispatchers.default)

    override val devAddr: StateFlow<String?> =
        dataStore.data.map { it[KEY_DEV_ADDR_PREF] }.stateIn(scope, SharingStarted.Eagerly, null)

    override suspend fun awaitDevAddr(): String? = dataStore.data.first()[KEY_DEV_ADDR_PREF]

    override val devName: StateFlow<String?> =
        dataStore.data.map { it[KEY_DEV_NAME_PREF] }.stateIn(scope, SharingStarted.Eagerly, null)

    override fun setDevAddr(address: String?) {
        scope.launch {
            dataStore.edit { prefs ->
                if (address == null) {
                    prefs.remove(KEY_DEV_ADDR_PREF)
                } else {
                    prefs[KEY_DEV_ADDR_PREF] = address
                }
            }
        }
    }

    override fun setDevName(name: String?) {
        scope.launch {
            dataStore.edit { prefs ->
                if (name == null) {
                    prefs.remove(KEY_DEV_NAME_PREF)
                } else {
                    prefs[KEY_DEV_NAME_PREF] = name
                }
            }
        }
    }

    companion object {
        val KEY_DEV_ADDR_PREF = stringPrefsKey("devAddr2")
        val KEY_DEV_NAME_PREF = stringPrefsKey("devName")
    }
}
