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

import org.meshtastic.core.resources.Res
import org.meshtastic.core.resources.UiText
import org.meshtastic.core.resources.public_alerts_area_on_map
import org.meshtastic.core.resources.public_alerts_area_unknown
import org.meshtastic.core.resources.public_alerts_event_flash_flood_warning
import org.meshtastic.core.resources.public_alerts_event_flash_flood_watch
import org.meshtastic.core.resources.public_alerts_event_flood_warning
import org.meshtastic.core.resources.public_alerts_event_other
import org.meshtastic.core.resources.public_alerts_event_severe_thunderstorm_warning
import org.meshtastic.core.resources.public_alerts_event_severe_thunderstorm_watch
import org.meshtastic.core.resources.public_alerts_event_tornado_warning
import org.meshtastic.core.resources.public_alerts_event_tornado_watch
import org.meshtastic.core.resources.public_alerts_exercise
import org.meshtastic.core.resources.public_alerts_not_specified
import org.meshtastic.core.resources.public_alerts_severity_extreme
import org.meshtastic.core.resources.public_alerts_severity_minor
import org.meshtastic.core.resources.public_alerts_severity_moderate
import org.meshtastic.core.resources.public_alerts_severity_severe
import org.meshtastic.core.resources.public_alerts_severity_unknown
import org.meshtastic.core.resources.public_alerts_system
import org.meshtastic.core.resources.public_alerts_test

private const val AREA_SEPARATOR = ", "

/** The issuer's own event name when it gave one, else the SAME code's name, else a generic one. */
fun PublicAlert.eventName(): UiText {
    if (eventText.isNotBlank()) return UiText.DynamicString(eventText)
    val res =
        when (eventCode) {
            "TOR" -> Res.string.public_alerts_event_tornado_warning
            "TOA" -> Res.string.public_alerts_event_tornado_watch
            "SVR" -> Res.string.public_alerts_event_severe_thunderstorm_warning
            "SVA" -> Res.string.public_alerts_event_severe_thunderstorm_watch
            "FFW" -> Res.string.public_alerts_event_flash_flood_warning
            "FFA" -> Res.string.public_alerts_event_flash_flood_watch
            "FLW" -> Res.string.public_alerts_event_flood_warning
            else -> Res.string.public_alerts_event_other
        }
    return UiText.Resource(res)
}

/** Null only for a real alert. Every other status says what it is instead. */
fun PublicAlert.statusNote(): UiText? = when (status) {
    AlertStatus.Actual -> null
    AlertStatus.Exercise -> UiText.Resource(Res.string.public_alerts_exercise)
    AlertStatus.Test -> UiText.Resource(Res.string.public_alerts_test)
    AlertStatus.System -> UiText.Resource(Res.string.public_alerts_system)
    AlertStatus.Unspecified -> UiText.Resource(Res.string.public_alerts_not_specified)
}

/** The issuer's area description, else its region codes, else whether the map has the outline. */
fun PublicAlert.areaName(): UiText = when {
    area.description.isNotBlank() -> UiText.DynamicString(area.description)
    area.regionCodes.isNotEmpty() -> UiText.DynamicString(area.regionCodes.joinToString(AREA_SEPARATOR))
    area.polygon.isNotEmpty() -> UiText.Resource(Res.string.public_alerts_area_on_map)
    else -> UiText.Resource(Res.string.public_alerts_area_unknown)
}

fun AlertSeverity.label(): UiText = UiText.Resource(
    when (this) {
        AlertSeverity.Extreme -> Res.string.public_alerts_severity_extreme
        AlertSeverity.Severe -> Res.string.public_alerts_severity_severe
        AlertSeverity.Moderate -> Res.string.public_alerts_severity_moderate
        AlertSeverity.Minor -> Res.string.public_alerts_severity_minor
        AlertSeverity.Unknown -> Res.string.public_alerts_severity_unknown
    },
)
