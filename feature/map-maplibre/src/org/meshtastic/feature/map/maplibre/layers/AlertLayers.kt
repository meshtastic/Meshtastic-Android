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
package org.meshtastic.feature.map.maplibre.layers

import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import kotlinx.serialization.json.jsonPrimitive
import org.maplibre.compose.expression.dsl.asString
import org.maplibre.compose.expression.dsl.branch
import org.maplibre.compose.expression.dsl.const
import org.maplibre.compose.expression.dsl.eq
import org.maplibre.compose.expression.dsl.feature
import org.maplibre.compose.expression.dsl.match
import org.maplibre.compose.interaction.ClickResult
import org.maplibre.compose.layer.FillLayer
import org.maplibre.compose.layer.LineLayer
import org.meshtastic.core.model.alert.AlertGroup
import org.meshtastic.core.model.alert.AlertSeverity
import org.meshtastic.feature.map.alerts.alertSeverityColor
import org.meshtastic.feature.map.maplibre.geojson.AlertFeatureKeys
import org.meshtastic.feature.map.maplibre.geojson.alertGroupsToFeatureCollection
import org.meshtastic.feature.map.maplibre.geojson.rememberFeatureSource

private const val ALERT_FILL_OPACITY = 0.2f
private const val ALERT_OUTLINE_WIDTH_DP = 2
private val APPROXIMATE_DASH = listOf(2f, 1.5f)

/**
 * Public alert areas: a tinted fill and an outline per severity, dashed when the area is only approximate. The fill is
 * clickable, and a tap reports the group key. Draw this before the waypoints and nodes so they stay on top.
 */
@Composable
internal fun AlertLayers(alerts: List<AlertGroup>, onAlertClick: ((String) -> Unit)?) {
    val source = rememberFeatureSource(alerts) { alertGroupsToFeatureCollection(alerts) }
    FillLayer(id = "alert-fill", source = source) {
        color = severityColor()
        opacity = const(ALERT_FILL_OPACITY)
        interactions {
            onClick { event ->
                val key = event.hits.first().feature.properties?.get(AlertFeatureKeys.GROUP_KEY)
                if (key == null || onAlertClick == null) {
                    ClickResult.Pass
                } else {
                    onAlertClick(key.jsonPrimitive.content)
                    ClickResult.Consume
                }
            }
        }
    }
    LineLayer(id = "alert-outline", source = source) {
        filter = feature[AlertFeatureKeys.APPROXIMATE].asString() eq const("false")
        color = severityColor()
        width = const(ALERT_OUTLINE_WIDTH_DP.dp)
    }
    LineLayer(id = "alert-outline-approximate", source = source) {
        filter = feature[AlertFeatureKeys.APPROXIMATE].asString() eq const("true")
        color = severityColor()
        width = const(ALERT_OUTLINE_WIDTH_DP.dp)
        dasharray = const(APPROXIMATE_DASH)
    }
}

private fun severityColor() = match(
    input = feature[AlertFeatureKeys.SEVERITY].asString(),
    branches = AlertSeverity.entries.map { severity -> branch(severity.name, const(alertSeverityColor(severity))) },
    fallback = const(alertSeverityColor(AlertSeverity.Unknown)),
)
