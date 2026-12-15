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
package org.meshtastic.core.testing.radio

import org.meshtastic.core.repository.MeshConnectionManager
import org.meshtastic.proto.Telemetry

class FakeMeshConnectionManager : MeshConnectionManager {
    var radioConfigLoadedCount = 0
        private set

    var nodeDbReadyCount = 0
        private set

    var clearRadioConfigCount = 0
        private set

    val telemetryUpdates = mutableListOf<Telemetry>()
    val statusNotificationUpdates = mutableListOf<Telemetry?>()

    /** Runs inside every [onNodeDbReady], so a test can log it against other collaborators' calls. */
    var onNodeDbReadyHook: suspend () -> Unit = {}

    /** Runs inside every [onRadioConfigLoaded] after it is counted. */
    var onRadioConfigLoadedHook: () -> Unit = {}

    override fun onRadioConfigLoaded() {
        radioConfigLoadedCount++
        onRadioConfigLoadedHook()
    }

    override suspend fun onNodeDbReady() {
        nodeDbReadyCount++
        onNodeDbReadyHook()
    }

    override fun updateTelemetry(t: Telemetry) {
        telemetryUpdates += t
    }

    override fun updateStatusNotification(telemetry: Telemetry?) {
        statusNotificationUpdates += telemetry
    }

    override fun clearRadioConfig() {
        clearRadioConfigCount++
    }
}
