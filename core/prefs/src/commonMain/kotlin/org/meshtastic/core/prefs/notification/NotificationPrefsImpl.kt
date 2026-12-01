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
package org.meshtastic.core.prefs.notification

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
import org.meshtastic.core.prefs.di.UiDataStore
import org.meshtastic.core.prefs.store.booleanPrefsKey
import org.meshtastic.core.prefs.store.stringPrefsKey
import org.meshtastic.core.repository.NotificationPrefs

@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class NotificationPrefsImpl(private val dataStore: UiDataStore, dispatchers: CoroutineDispatchers) : NotificationPrefs {
    private val scope = CoroutineScope(SupervisorJob() + dispatchers.default)

    override val messagesEnabled: StateFlow<Boolean> =
        dataStore.data.map { it[KEY_MESSAGES_ENABLED] ?: true }.stateIn(scope, SharingStarted.Eagerly, true)

    override fun setMessagesEnabled(enabled: Boolean) {
        scope.launch { dataStore.edit { it[KEY_MESSAGES_ENABLED] = enabled } }
    }

    override val nodeEventsEnabled: StateFlow<Boolean> =
        dataStore.data.map { it[KEY_NODE_EVENTS_ENABLED] ?: true }.stateIn(scope, SharingStarted.Eagerly, true)

    override fun setNodeEventsEnabled(enabled: Boolean) {
        scope.launch { dataStore.edit { it[KEY_NODE_EVENTS_ENABLED] = enabled } }
    }

    override val nodeEventsAutoDisabledForEvent: StateFlow<Boolean> =
        dataStore.data.map { it[KEY_NODE_EVENTS_AUTO_DISABLED] ?: false }.stateIn(scope, SharingStarted.Eagerly, false)

    override fun setNodeEventsAutoDisabledForEvent(disabled: Boolean) {
        scope.launch { dataStore.edit { it[KEY_NODE_EVENTS_AUTO_DISABLED] = disabled } }
    }

    override fun applyEventFirmwareNodeEventDefault(isEventFirmware: Boolean) {
        // One edit block: DataStore serializes edits, so the values read here are the same snapshot written below.
        // Reading the StateFlows and calling the setters instead would race — they lag these writes.
        scope.launch {
            dataStore.edit { prefs ->
                val enabled = prefs[KEY_NODE_EVENTS_ENABLED] ?: true
                val autoDisabled = prefs[KEY_NODE_EVENTS_AUTO_DISABLED] ?: false
                when {
                    // Only claim the restore if node events were actually on — otherwise the vanilla branch would
                    // later enable a preference the user turned off themselves.
                    isEventFirmware && !autoDisabled && enabled -> {
                        prefs[KEY_NODE_EVENTS_ENABLED] = false
                        prefs[KEY_NODE_EVENTS_AUTO_DISABLED] = true
                    }

                    !isEventFirmware && autoDisabled -> {
                        prefs[KEY_NODE_EVENTS_ENABLED] = true
                        prefs[KEY_NODE_EVENTS_AUTO_DISABLED] = false
                    }
                }
            }
        }
    }

    override val lowBatteryEnabled: StateFlow<Boolean> =
        dataStore.data.map { it[KEY_LOW_BATTERY_ENABLED] ?: true }.stateIn(scope, SharingStarted.Eagerly, true)

    override fun setLowBatteryEnabled(enabled: Boolean) {
        scope.launch { dataStore.edit { it[KEY_LOW_BATTERY_ENABLED] = enabled } }
    }

    override val reactionsEnabled: StateFlow<Boolean> =
        dataStore.data.map { it[KEY_REACTIONS_ENABLED] ?: true }.stateIn(scope, SharingStarted.Eagerly, true)

    override fun setReactionsEnabled(enabled: Boolean) {
        scope.launch { dataStore.edit { it[KEY_REACTIONS_ENABLED] = enabled } }
    }

    override suspend fun loadReactionsEnabled(): Boolean = dataStore.data.first()[KEY_REACTIONS_ENABLED] ?: true

    override val newWaypointsEnabled: StateFlow<Boolean> =
        dataStore.data.map { it[KEY_NEW_WAYPOINTS_ENABLED] ?: true }.stateIn(scope, SharingStarted.Eagerly, true)

    override fun setNewWaypointsEnabled(enabled: Boolean) {
        scope.launch { dataStore.edit { it[KEY_NEW_WAYPOINTS_ENABLED] = enabled } }
    }

    override suspend fun loadNewWaypointsEnabled(): Boolean = dataStore.data.first()[KEY_NEW_WAYPOINTS_ENABLED] ?: true

    // Stored as an insertion-ordered CSV of ints (DataStore has no int-set key, and a plain set can't express age).
    // Ordering lets us evict the oldest opt-in once capped; non-numeric leftovers are ignored on read.
    override val geofenceAlertOptIns: StateFlow<Set<Int>> =
        dataStore.data
            .map { prefs -> parseOptInIds(prefs[KEY_GEOFENCE_ALERT_OPT_INS]).toSet() }
            .stateIn(scope, SharingStarted.Eagerly, emptySet())

    override fun setGeofenceAlertOptIn(waypointId: Int, enabled: Boolean) {
        scope.launch {
            dataStore.edit { prefs ->
                val ids = parseOptInIds(prefs[KEY_GEOFENCE_ALERT_OPT_INS]).toMutableList()
                ids.remove(waypointId) // re-toggling moves it to the most-recent slot
                if (enabled) {
                    ids.add(waypointId)
                    // Bound growth: opt-ins accumulate as waypoints churn, so keep only the most-recent MAX.
                    while (ids.size > MAX_GEOFENCE_OPT_INS) ids.removeAt(0)
                }
                prefs[KEY_GEOFENCE_ALERT_OPT_INS] = ids.joinToString(",")
            }
        }
    }

    companion object {
        /** Cap on remembered foreign-geofence opt-ins; far above realistic manual use, oldest evicted past it. */
        const val MAX_GEOFENCE_OPT_INS = 100

        private fun parseOptInIds(csv: String?): List<Int> =
            csv?.split(',')?.mapNotNull { it.toIntOrNull() }?.distinct() ?: emptyList()

        private val KEY_MESSAGES_ENABLED = booleanPrefsKey("notif_messages_enabled")
        private val KEY_NODE_EVENTS_ENABLED = booleanPrefsKey("notif_node_events_enabled")
        private val KEY_NODE_EVENTS_AUTO_DISABLED = booleanPrefsKey("notif_node_events_auto_disabled_event")
        private val KEY_LOW_BATTERY_ENABLED = booleanPrefsKey("notif_low_battery_enabled")
        private val KEY_REACTIONS_ENABLED = booleanPrefsKey("notif_reactions_enabled")
        private val KEY_NEW_WAYPOINTS_ENABLED = booleanPrefsKey("notif_new_waypoints_enabled")
        private val KEY_GEOFENCE_ALERT_OPT_INS = stringPrefsKey("notif_geofence_alert_opt_ins")
    }
}
