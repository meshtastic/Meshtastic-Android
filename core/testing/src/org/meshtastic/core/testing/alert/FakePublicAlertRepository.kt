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

import org.meshtastic.core.model.alert.AlertGroup
import org.meshtastic.core.model.alert.AlertSender
import org.meshtastic.core.repository.AlertSenderRequest
import org.meshtastic.core.repository.PublicAlertRepository
import org.meshtastic.core.testing.support.BaseFake

/** Records the decisions made through [PublicAlertRepository] and publishes whatever a test sets on its flows. */
class FakePublicAlertRepository :
    BaseFake(),
    PublicAlertRepository {
    override val alerts = mutableStateFlow<List<AlertGroup>>(emptyList())
    override val requests = mutableStateFlow<List<AlertSenderRequest>>(emptyList())
    override val senders = mutableStateFlow<List<AlertSender>>(emptyList())

    /** Each accepted node with its unverified-emergency choice, in call order. */
    val acceptedNodes = mutableListOf<Pair<Int, Boolean>>()
    val ignoredNodes = mutableListOf<Int>()
    val forgottenNodes = mutableListOf<Int>()
    val unverifiedEmergencyChanges = mutableListOf<Pair<Int, Boolean>>()

    /** Pairs of (sender node, text packet id) that an accepted alert stands for. */
    val textsCoveredByAlerts = mutableSetOf<Pair<Int, Int>>()

    init {
        registerResetAction {
            acceptedNodes.clear()
            ignoredNodes.clear()
            forgottenNodes.clear()
            unverifiedEmergencyChanges.clear()
            textsCoveredByAlerts.clear()
        }
    }

    override fun accept(nodeNum: Int, allowUnverifiedEmergency: Boolean) {
        acceptedNodes += nodeNum to allowUnverifiedEmergency
    }

    override fun ignore(nodeNum: Int) {
        ignoredNodes += nodeNum
    }

    override fun forget(nodeNum: Int) {
        forgottenNodes += nodeNum
    }

    override fun setAllowUnverifiedEmergency(nodeNum: Int, allowed: Boolean) {
        unverifiedEmergencyChanges += nodeNum to allowed
    }

    override suspend fun hasAlertForText(senderNum: Int, packetId: Int): Boolean =
        (senderNum to packetId) in textsCoveredByAlerts
}
