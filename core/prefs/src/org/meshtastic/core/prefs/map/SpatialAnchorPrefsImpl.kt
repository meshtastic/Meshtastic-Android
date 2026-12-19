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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.meshtastic.core.di.CoroutineDispatchers
import org.meshtastic.core.prefs.di.MapDataStore
import org.meshtastic.core.prefs.store.doublePrefsKey
import org.meshtastic.core.prefs.store.intPrefsKey
import org.meshtastic.core.prefs.store.longPrefsKey
import org.meshtastic.core.prefs.store.stringPrefsKey
import org.meshtastic.core.repository.SpatialAnchorPrefs
import org.meshtastic.core.repository.SpatialAnchorRecord

@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class SpatialAnchorPrefsImpl(private val dataStore: MapDataStore, dispatchers: CoroutineDispatchers) :
    SpatialAnchorPrefs {
    private val scope = CoroutineScope(SupervisorJob() + dispatchers.default)

    override suspend fun awaitTableAnchor(): SpatialAnchorRecord? = dataStore.data
        .map { preferences ->
            preferences[KEY_TABLE_UUID]?.let { uuid ->
                SpatialAnchorRecord(
                    uuid = uuid,
                    savedAtMillis = preferences[KEY_TABLE_SAVED_AT] ?: 0L,
                    failedLoads = preferences[KEY_TABLE_FAILED_LOADS] ?: 0,
                    northYawDegrees = preferences[KEY_TABLE_NORTH_YAW]?.toFloat(),
                )
            }
        }
        .first()

    override fun setTableAnchor(record: SpatialAnchorRecord?) {
        scope.launch {
            dataStore.edit {
                if (record == null) {
                    it.remove(KEY_TABLE_UUID)
                    it.remove(KEY_TABLE_SAVED_AT)
                    it.remove(KEY_TABLE_FAILED_LOADS)
                    it.remove(KEY_TABLE_NORTH_YAW)
                } else {
                    it[KEY_TABLE_UUID] = record.uuid
                    it[KEY_TABLE_SAVED_AT] = record.savedAtMillis
                    it[KEY_TABLE_FAILED_LOADS] = record.failedLoads
                    val yaw = record.northYawDegrees
                    if (yaw == null) it.remove(KEY_TABLE_NORTH_YAW) else it[KEY_TABLE_NORTH_YAW] = yaw.toDouble()
                }
            }
        }
    }

    private companion object {
        val KEY_TABLE_UUID = stringPrefsKey("xr_table_anchor_uuid")
        val KEY_TABLE_SAVED_AT = longPrefsKey("xr_table_anchor_saved_at")
        val KEY_TABLE_FAILED_LOADS = intPrefsKey("xr_table_anchor_failed_loads")
        val KEY_TABLE_NORTH_YAW = doublePrefsKey("xr_table_anchor_north_yaw")
    }
}
