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

/**
 * A public alert as the app uses it: a warning, watch, advisory or statement, for any hazard and country. Only
 * [decodePublicAlert] knows the wire format, so a change to the draft message stays there.
 */
@Serializable
data class PublicAlert(
    val alertId: Int,
    /** Unsigned on the wire. A higher one replaces a lower one. */
    val revision: Long,
    val status: AlertStatus = AlertStatus.Unspecified,
    val cancelled: Boolean = false,
    val eventCode: String = "",
    val eventScheme: String = "",
    val severity: AlertSeverity = AlertSeverity.Unknown,
    val urgency: AlertUrgency = AlertUrgency.Unknown,
    val certainty: AlertCertainty = AlertCertainty.Unknown,
    /** Seconds since the Unix epoch. */
    val issued: Long = 0,
    /** Seconds after [issued]; 0 when the sender gave none. */
    val expiresAfter: Long = 0,
    val area: AlertArea = AlertArea(),
    val eventText: String = "",
    /** The issuer's own words, in [language]. */
    val text: String = "",
    /** BCP 47, or empty. */
    val language: String = "",
    val source: String = "",
    /** True when every relay of this alert computes the same [alertId], so copies can be grouped by it. */
    val hasIssuerId: Boolean = false,
    /** The packet id of the plain-text copy the same sender sent, or 0. */
    val textId: Int = 0,
    val maxWindGustKmh: Int = 0,
    val maxHailSizeMm: Int = 0,
    val tornado: TornadoDetection = TornadoDetection.Unspecified,
    val damageThreat: DamageThreat = DamageThreat.Unspecified,
)

/** Where an alert applies. [polygon] is empty when the area is only [regionCodes] or [description]. */
@Serializable
data class AlertArea(
    val polygon: List<AlertPoint> = emptyList(),
    /** The polygon stands in for the real area, such as a county outline, and must not look official. */
    val approximate: Boolean = false,
    val regionScheme: String = "",
    val regionCodes: List<String> = emptyList(),
    val description: String = "",
)

@Serializable data class AlertPoint(val latitude: Double, val longitude: Double)

/** Only [Actual] is real. Everything else, [Unspecified] included, never raises an emergency. */
@Serializable
enum class AlertStatus {
    Unspecified,
    Actual,
    Exercise,
    Test,
    System,
}

/** In rising order, so entries compare by how serious they are. The wire order is the reverse. */
@Serializable
enum class AlertSeverity {
    Unknown,
    Minor,
    Moderate,
    Severe,
    Extreme,
}

@Serializable
enum class AlertUrgency {
    Unknown,
    Immediate,
    Expected,
    Future,
    Past,
}

@Serializable
enum class AlertCertainty {
    Unknown,
    Observed,
    Likely,
    Possible,
    Unlikely,
}

@Serializable
enum class TornadoDetection {
    Unspecified,
    Possible,
    RadarIndicated,
    Observed,
}

@Serializable
enum class DamageThreat {
    Unspecified,
    Considerable,
    Destructive,
    Catastrophic,
}
