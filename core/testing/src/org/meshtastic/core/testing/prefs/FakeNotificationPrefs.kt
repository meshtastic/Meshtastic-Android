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
import org.meshtastic.core.repository.NotificationPrefs

class FakeNotificationPrefs : NotificationPrefs {
    override val messagesEnabled = MutableStateFlow(true)

    override fun setMessagesEnabled(enabled: Boolean) {
        messagesEnabled.value = enabled
    }

    override val nodeEventsEnabled = MutableStateFlow(true)

    override fun setNodeEventsEnabled(enabled: Boolean) {
        nodeEventsEnabled.value = enabled
    }

    override val nodeEventsAutoDisabledForEvent = MutableStateFlow(false)

    override fun setNodeEventsAutoDisabledForEvent(disabled: Boolean) {
        nodeEventsAutoDisabledForEvent.value = disabled
    }

    /** Every `isEventFirmware` value passed to [applyEventFirmwareNodeEventDefault], in call order. */
    val eventFirmwareDefaults = mutableListOf<Boolean>()

    override fun applyEventFirmwareNodeEventDefault(isEventFirmware: Boolean) {
        eventFirmwareDefaults += isEventFirmware
        when {
            isEventFirmware && !nodeEventsAutoDisabledForEvent.value && nodeEventsEnabled.value -> {
                nodeEventsEnabled.value = false
                nodeEventsAutoDisabledForEvent.value = true
            }

            !isEventFirmware && nodeEventsAutoDisabledForEvent.value -> {
                nodeEventsEnabled.value = true
                nodeEventsAutoDisabledForEvent.value = false
            }
        }
    }

    override val lowBatteryEnabled = MutableStateFlow(true)

    override fun setLowBatteryEnabled(enabled: Boolean) {
        lowBatteryEnabled.value = enabled
    }

    override val reactionsEnabled = MutableStateFlow(true)

    override fun setReactionsEnabled(enabled: Boolean) {
        reactionsEnabled.value = enabled
    }

    override suspend fun loadReactionsEnabled(): Boolean = reactionsEnabled.value

    override val newWaypointsEnabled = MutableStateFlow(true)

    override fun setNewWaypointsEnabled(enabled: Boolean) {
        newWaypointsEnabled.value = enabled
    }

    override suspend fun loadNewWaypointsEnabled(): Boolean = newWaypointsEnabled.value

    override val geofenceAlertOptIns = MutableStateFlow<Set<Int>>(emptySet())

    override fun setGeofenceAlertOptIn(waypointId: Int, enabled: Boolean) {
        geofenceAlertOptIns.value =
            geofenceAlertOptIns.value.toMutableSet().apply { if (enabled) add(waypointId) else remove(waypointId) }
    }
}
