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
package org.meshtastic.app.map

import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import com.google.android.gms.maps.model.Dash
import com.google.android.gms.maps.model.Gap
import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.maps.model.PatternItem
import com.google.maps.android.compose.Polygon
import org.meshtastic.core.model.alert.AlertGroup
import org.meshtastic.feature.map.alerts.alertSeverityColor

private const val MIN_AREA_VERTICES = 3
private const val ALERT_FILL_ALPHA = 0.2f
private const val ALERT_STROKE_WIDTH = 3f
private val APPROXIMATE_PATTERN: List<PatternItem> = listOf(Dash(16f), Gap(10f))

/**
 * Public alert areas: a severity-colored fill and outline, dashed when the area is only approximate. A group without a
 * polygon has nothing to draw. Not tappable while a geofence box is being drawn, since a tapped polygon would swallow
 * the corner tap.
 */
@Composable
internal fun AlertPolygons(alerts: List<AlertGroup>, clickable: Boolean, onAlertClick: (String) -> Unit) {
    alerts.forEach { group ->
        val alert = group.shown.alert
        if (alert.area.polygon.size < MIN_AREA_VERTICES) return@forEach
        key(group.key) {
            val color = alertSeverityColor(alert.severity)
            Polygon(
                points = alert.area.polygon.map { LatLng(it.latitude, it.longitude) },
                fillColor = color.copy(alpha = ALERT_FILL_ALPHA),
                strokeColor = color,
                strokeWidth = ALERT_STROKE_WIDTH,
                strokePattern = if (alert.area.approximate) APPROXIMATE_PATTERN else null,
                clickable = clickable,
                onClick = { onAlertClick(group.key) },
            )
        }
    }
}
