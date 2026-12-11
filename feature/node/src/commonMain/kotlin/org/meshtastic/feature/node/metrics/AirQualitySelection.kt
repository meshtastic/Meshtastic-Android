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
package org.meshtastic.feature.node.metrics

/**
 * The subset of [candidates] with at least one reading in [samples]. The chart only draws series that have data, so the
 * legend must use this rather than the raw selection — otherwise a default-selected series (PM2.5) shows a legend entry
 * on nodes that never report it (issue #5873). Internal so it can be unit-tested.
 */
internal fun metricsWithData(candidates: List<AirQuality>, samples: List<AirQualitySample>): List<AirQuality> =
    candidates.filter { metric ->
        samples.any { metric.getValue(it) != null }
    }

/**
 * The series a log starts with: the indexes and CO₂, plus PM2.5 when there is no AQI to stand for it. Falls back to
 * every series with data, so a node reporting only other readings never opens to a blank chart.
 */
internal fun defaultAirQualitySelection(available: List<AirQuality>): Set<AirQuality> {
    val preferred =
        if (AirQuality.AQI in available) {
            setOf(AirQuality.AQI, AirQuality.VOC, AirQuality.NOX, AirQuality.CO2)
        } else {
            setOf(AirQuality.VOC, AirQuality.NOX, AirQuality.CO2, AirQuality.PM2_5)
        }
    return available.filter { it in preferred }.toSet().ifEmpty { available.toSet() }
}

/**
 * Whether a log card lists [metric]: the user's choice for its chart line, else every reading but the particulates
 * while that card has an AQI worked out from them.
 */
internal fun showInAirQualityLog(metric: AirQuality, choices: Map<String, Boolean>, hasAqi: Boolean): Boolean =
    choices[metric.name] ?: !(hasAqi && metric in PARTICULATES)

private val PARTICULATES = setOf(AirQuality.PM2_5, AirQuality.PM1_0, AirQuality.PM10)
