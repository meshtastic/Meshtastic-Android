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
package org.meshtastic.core.model.alert

import kotlinx.serialization.Serializable

/** What the user decided about a node that sends alerts. */
@Serializable
enum class AlertSenderDecision {
    /** Not asked yet, or asked again because the node's key changed. Nothing from it is shown or notifies. */
    Undecided,
    Accepted,
    Ignored,
}

/** A node that has sent alerts, with the user's decision. Kept across radios, since a radio forgets what it learned. */
@Serializable
data class AlertSender(
    val nodeNum: Int,
    val decision: AlertSenderDecision = AlertSenderDecision.Undecided,
    /** The node's public key when it was accepted, base64, or empty when it wasn't known yet. */
    val publicKey: String = "",
    /** Set once any radio verified a signature from this node, and never cleared except by a new key. */
    val hasSigned: Boolean = false,
    /** The user lets alerts from this sender be urgent even when the packet isn't verified. */
    val allowUnverifiedEmergency: Boolean = false,
    /** True when [decision] went back to [AlertSenderDecision.Undecided] because the key changed. */
    val keyChanged: Boolean = false,
    /** Seconds since the Unix epoch of the last alert from it. */
    val lastHeard: Long = 0,
)

/** One sender's copy of an alert, kept past its end so that a late older copy can't bring it back. */
@Serializable
data class HeldAlert(
    val senderNum: Int,
    val alert: PublicAlert,
    /** When this revision arrived, in seconds since the Unix epoch by the phone's clock. */
    val receivedAt: Long,
    /** When the first revision arrived. Bounds how long an alert dated in the future can last. */
    val firstReceivedAt: Long = receivedAt,
    /** The radio verified this packet's signature. */
    val verified: Boolean = false,
    val viaMqtt: Boolean = false,
    /** The user has been told about this alert, so a later revision is quiet unless it got worse. */
    val notified: Boolean = false,
)

/** What arrived with the packet that carried an alert. */
data class AlertPacketInfo(
    val senderNum: Int,
    val signed: Boolean,
    /** The packet's encryption rejects forgeries, and firmware never signs such packets. */
    val channelAuthenticates: Boolean,
    val viaMqtt: Boolean,
    /** The sender's current public key, base64, or empty when unknown. */
    val publicKey: String,
    val receivedAt: Long,
    /** The user muted this node, so its copy is shown but nobody was told about it. */
    val senderMuted: Boolean = false,
)

/** Copies of one alert from any number of accepted senders, shown and notified as one. */
data class AlertGroup(
    /** Stable for the alert's life. Used as the list key, the deep link argument and the notification key. */
    val key: String,
    /** The active copy with the highest revision, from the verified ones when there are any. */
    val shown: HeldAlert,
    val copies: List<HeldAlert>,
    val expiresAt: Long,
)

/** How loudly to tell the user. */
enum class AlertLevel {
    /** Tests, exercises, minor alerts, and anything that isn't a real alert. */
    Routine,

    /** A real alert worth interrupting for, but not through Do Not Disturb. */
    Important,

    /** A real, severe alert from a verified packet, or from a sender the user trusts without one. */
    Emergency,
}
