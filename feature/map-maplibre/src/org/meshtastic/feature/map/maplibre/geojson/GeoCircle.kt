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
import org.maplibre.spatialk.geojson.Polygon
import org.maplibre.spatialk.geojson.Position
import org.meshtastic.core.common.util.Geodesy
import org.meshtastic.core.common.util.toCssHex
import org.meshtastic.core.model.Node
import org.meshtastic.core.model.util.precisionRadiusMetersOrNull

/** Vertices used to approximate a ground circle. 64 keeps the edge smooth at city zoom levels. */
private const val CIRCLE_STEPS = 64

/** Degrees in a full turn, divided across [CIRCLE_STEPS] vertices. */
private const val FULL_TURN_DEG = 360.0

/**
 * A closed polygon ring approximating a circle of [radiusMeters] on the ground.
 *
 * MapLibre circle radii are screen-space, so a ground-truth circle has to be a real polygon — otherwise the "precision"
 * it communicates would change every time the user zooms.
 */
internal fun circlePolygon(
    latitude: Double,
    longitude: Double,
    radiusMeters: Double,
    steps: Int = CIRCLE_STEPS,
): Polygon {
    val ring =
        (0 until steps).map { i ->
            val (lat, lon) = Geodesy.destination(latitude, longitude, i * (FULL_TURN_DEG / steps), radiusMeters)
            Position(longitude = lon, latitude = lat)
        }
    // Close the ring explicitly. `ring + ring.first()` would resolve to the Iterable overload of
    // plus, because a spatial-k Position is itself a collection of coordinates, and silently
    // flatten the appended point into loose doubles.
    val closed = ring.toMutableList().also { it.add(ring.first()) }
    return Polygon(listOf(closed))
}

/**
 * Ground circles for every node broadcasting a degraded position.
 *
 * Nodes at full precision contribute nothing, so an empty collection here means "no one is obscuring their location",
 * not "the layer failed".
 */
fun precisionCirclesToFeatureCollection(nodes: List<Node>): FeatureCollection<Polygon, JsonObject?> = FeatureCollection(
    nodes.mapNotNull { node ->
        node.validPosition ?: return@mapNotNull null
        val radius = precisionRadiusMetersOrNull(node.position.precision_bits) ?: return@mapNotNull null
        val (_, background) = node.colors
        Feature(
            geometry = circlePolygon(node.latitude, node.longitude, radius),
            properties =
            buildJsonObject {
                put(NodeFeatureKeys.NODE_NUM, node.num)
                put(NodeFeatureKeys.BACKGROUND, background.toCssHex())
                put(NodeFeatureKeys.PRECISION_METERS, radius)
            },
        )
    },
)
