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
package org.meshtastic.core.repository

import kotlinx.coroutines.flow.StateFlow
import org.meshtastic.core.model.DataPacket
import org.meshtastic.core.model.alert.AlertGroup
import org.meshtastic.core.model.alert.AlertLevel
import org.meshtastic.core.model.alert.AlertSender
import org.meshtastic.core.model.alert.HeldAlert
import org.meshtastic.proto.MeshPacket

/** Public alerts received from the mesh, and the senders the user accepts them from. */
interface PublicAlertRepository {
    /** Active alerts from accepted senders, most serious first. Drops each one as it expires. */
    val alerts: StateFlow<List<AlertGroup>>

    /** Nodes waiting for the user's decision, with their newest active alert. Empty once every one is decided. */
    val requests: StateFlow<List<AlertSenderRequest>>

    /** Every accepted or ignored sender, for review. */
    val senders: StateFlow<List<AlertSender>>

    /** Accepts [nodeNum] and notifies about its alerts that are still active. */
    fun accept(nodeNum: Int, allowUnverifiedEmergency: Boolean)

    fun ignore(nodeNum: Int)

    /** Forgets the decision, so the next alert from [nodeNum] asks again. Its alerts are removed. */
    fun forget(nodeNum: Int)

    fun setAllowUnverifiedEmergency(nodeNum: Int, allowed: Boolean)

    /** True when an alert from an accepted sender stands for the text message [packetId] of [senderNum]. */
    suspend fun hasAlertForText(senderNum: Int, packetId: Int): Boolean
}

data class AlertSenderRequest(val sender: AlertSender, val newest: HeldAlert)

/** Takes packets on the alert port. */
interface PublicAlertPacketHandler {
    fun handlePublicAlert(packet: MeshPacket, dataPacket: DataPacket, myNodeNum: Int, session: RadioSessionContext)
}

/** Keeps alerts and decisions across restarts. Alerts can be thrown away; decisions can't. */
interface PublicAlertStore {
    suspend fun loadSenders(): List<AlertSender>

    suspend fun saveSenders(senders: List<AlertSender>)

    /** Empty when the stored alerts can't be read, such as after a format change. */
    suspend fun loadAlerts(): List<HeldAlert>

    suspend fun saveAlerts(alerts: List<HeldAlert>)
}

/** The Android channel for emergencies. It plays as an alarm; only the user can let it override Do Not Disturb. */
const val PUBLIC_ALERT_EMERGENCY_CHANNEL = "public_alert_emergency"

/** A resolved alert notification. [key] is [AlertGroup.key]. */
data class PublicAlertNotice(
    val key: String,
    val title: String,
    val body: String,
    val level: AlertLevel,
    /** Refresh what is showing without a sound. */
    val silent: Boolean,
    /** Seconds until the alert ends, when the notification has to go away by itself. */
    val endsInSeconds: Long,
)
