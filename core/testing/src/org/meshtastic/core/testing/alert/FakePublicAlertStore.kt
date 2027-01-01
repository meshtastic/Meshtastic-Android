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
package org.meshtastic.core.testing.alert

import org.meshtastic.core.model.alert.AlertSender
import org.meshtastic.core.model.alert.HeldAlert
import org.meshtastic.core.repository.PublicAlertStore

/** In-memory [PublicAlertStore]. Hand one instance to two managers to model a restart. */
class FakePublicAlertStore : PublicAlertStore {
    var storedSenders: List<AlertSender> = emptyList()
    var storedAlerts: List<HeldAlert> = emptyList()

    /** Counts saves, so a test can check that every change was persisted. */
    var saveCount = 0
        private set

    override suspend fun loadSenders(): List<AlertSender> = storedSenders

    override suspend fun saveSenders(senders: List<AlertSender>) {
        storedSenders = senders
        saveCount++
    }

    override suspend fun loadAlerts(): List<HeldAlert> = storedAlerts

    override suspend fun saveAlerts(alerts: List<HeldAlert>) {
        storedAlerts = alerts
        saveCount++
    }
}
