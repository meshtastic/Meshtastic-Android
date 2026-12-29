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
package org.meshtastic.feature.map.maplibre.geojson

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.maplibre.spatialk.geojson.Feature
import org.maplibre.spatialk.geojson.FeatureCollection
import org.maplibre.spatialk.geojson.Geometry
import org.maplibre.spatialk.geojson.Polygon
import org.maplibre.spatialk.geojson.Position
import org.meshtastic.core.model.alert.AlertGroup

/** Feature properties of an alert polygon, which the alert layers read to color, dash and open it. */
object AlertFeatureKeys {
    const val GROUP_KEY = "groupKey"

    /** The `AlertSeverity` name. */
    const val SEVERITY = "severity"

    /** `"true"` or `"false"`, so a layer can filter on it. */
    const val APPROXIMATE = "approximate"
}

private const val MIN_AREA_VERTICES = 3

/**
 * One polygon per alert group whose shown copy has an area; a group without one is left off the map. Pure, so the same
 * groups always give the same collection.
 */
fun alertGroupsToFeatureCollection(groups: List<AlertGroup>): FeatureCollection<Geometry, JsonObject?> =
    FeatureCollection(groups.mapNotNull(::alertAreaFeature))

private fun alertAreaFeature(group: AlertGroup): Feature<Geometry, JsonObject?>? {
    val alert = group.shown.alert
    val vertices = alert.area.polygon
    if (vertices.size < MIN_AREA_VERTICES) return null
    // Close the ring explicitly. `ring + ring.first()` would resolve to the Iterable overload of plus, because a
    // spatial-k Position is itself a collection of coordinates (see circlePolygon).
    val ring = vertices.map { Position(longitude = it.longitude, latitude = it.latitude) }.toMutableList()
    ring.add(ring.first())
    return Feature<Geometry, JsonObject?>(
        geometry = Polygon(listOf(ring)),
        properties =
        buildJsonObject {
            put(AlertFeatureKeys.GROUP_KEY, group.key)
            put(AlertFeatureKeys.SEVERITY, alert.severity.name)
            put(AlertFeatureKeys.APPROXIMATE, alert.area.approximate.toString())
        },
    )
}
