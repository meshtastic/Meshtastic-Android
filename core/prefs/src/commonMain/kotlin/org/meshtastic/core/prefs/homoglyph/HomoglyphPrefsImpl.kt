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
package org.meshtastic.core.prefs.homoglyph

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
import org.meshtastic.core.prefs.di.HomoglyphEncodingDataStore
import org.meshtastic.core.prefs.store.booleanPrefsKey
import org.meshtastic.core.repository.HomoglyphPrefs

@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class HomoglyphPrefsImpl(private val dataStore: HomoglyphEncodingDataStore, dispatchers: CoroutineDispatchers) :
    HomoglyphPrefs {
    private val scope = CoroutineScope(SupervisorJob() + dispatchers.default)

    override val homoglyphEncodingEnabled: StateFlow<Boolean> =
        dataStore.data
            .map { it[KEY_ENABLED_PREF] ?: ENABLED_BY_DEFAULT }
            .stateIn(scope, SharingStarted.Eagerly, ENABLED_BY_DEFAULT)

    override fun toggleHomoglyphEncodingEnabled() {
        scope.launch {
            dataStore.edit { prefs -> prefs[KEY_ENABLED_PREF] = !(prefs[KEY_ENABLED_PREF] ?: ENABLED_BY_DEFAULT) }
        }
    }

    companion object {
        private const val ENABLED_BY_DEFAULT = false
        const val KEY_ENABLED = "enabled"
        val KEY_ENABLED_PREF = booleanPrefsKey(KEY_ENABLED)
    }
}
