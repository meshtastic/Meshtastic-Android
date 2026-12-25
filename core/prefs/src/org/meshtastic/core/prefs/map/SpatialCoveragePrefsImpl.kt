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
package org.meshtastic.core.prefs.map

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import org.meshtastic.core.common.di.ApplicationCoroutineScope
import org.meshtastic.core.prefs.di.MapDataStore
import org.meshtastic.core.prefs.store.stringPrefsKey
import org.meshtastic.core.repository.SpatialCoveragePrefs

@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class SpatialCoveragePrefsImpl(private val dataStore: MapDataStore, private val scope: ApplicationCoroutineScope) :
    SpatialCoveragePrefs {
    override val mode: StateFlow<String?> =
        dataStore.data.map { it[KEY_MODE] }.stateIn(scope, SharingStarted.Eagerly, null)

    override val opacity: StateFlow<String?> =
        dataStore.data.map { it[KEY_OPACITY] }.stateIn(scope, SharingStarted.Eagerly, null)

    override fun setMode(key: String) {
        scope.launch { dataStore.edit { it[KEY_MODE] = key } }
    }

    override fun setOpacity(key: String) {
        scope.launch { dataStore.edit { it[KEY_OPACITY] = key } }
    }

    private companion object {
        val KEY_MODE = stringPrefsKey("xr_table_coverage_mode")
        val KEY_OPACITY = stringPrefsKey("xr_table_coverage_opacity")
    }
}
