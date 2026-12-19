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
package org.meshtastic.feature.coverage

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import org.meshtastic.feature.map.terrain.GeoBounds
import org.meshtastic.feature.map.terrain.spatial.LatLon
import org.meshtastic.feature.map.terrain.spatial.SpatialCoverageBand
import org.meshtastic.feature.map.terrain.spatial.SpatialCoverageEstimate
import org.meshtastic.feature.map.terrain.spatial.SpatialCoverageFile
import org.meshtastic.feature.map.terrain.spatial.SpatialCoveragePolygon
import kotlin.math.max
import kotlin.math.min

/**
 * The estimate in a stored Site Planner layer, as the spatial map drapes it. Null when [geoJson] is not JSON or holds
 * no colored polygons.
 *
 * The transmitter and range come from the root properties [toGeoJson] writes. A file without them gets the center of
 * its polygons and no range.
 */
fun spatialCoverageEstimate(geoJson: String, file: SpatialCoverageFile): SpatialCoverageEstimate? {
    val root =
        try {
            Json.parseToJsonElement(geoJson) as? JsonObject
        } catch (_: SerializationException) {
            null
        }
    val bands =
        (root?.get("features") as? JsonArray)
            .orEmpty()
            .mapNotNull { (it as? JsonObject)?.let(::band) }
            .sortedBy { it.dbm ?: Double.NEGATIVE_INFINITY }
    if (bands.isEmpty()) return null

    val bounds = extent(bands)
    val site = root?.get("properties") as? JsonObject
    val latitude = site.number(SITE_LATITUDE_KEY)
    val longitude = site.number(SITE_LONGITUDE_KEY)
    val transmitter =
        if (latitude != null && longitude != null) {
            LatLon(latitude, longitude)
        } else {
            LatLon((bounds.south + bounds.north) / 2, (bounds.west + bounds.east) / 2)
        }
    return SpatialCoverageEstimate(
        id = file.id,
        nodeNum = file.nodeNum,
        transmitter = transmitter,
        rangeMeters = site.number(SITE_RADIUS_KM_KEY)?.let { it * METERS_PER_KM },
        bounds = bounds,
        createdMillis = file.createdMillis,
        bands = bands,
    )
}

private fun band(feature: JsonObject): SpatialCoverageBand? {
    val polygons = (feature["geometry"] as? JsonObject)?.let(::polygons).orEmpty()
    val properties = feature["properties"] as? JsonObject
    val rgb = hexColor(properties.string("fill")) ?: hexColor(properties.string("stroke"))
    return if (polygons.isEmpty() || rgb == null) {
        null
    } else {
        SpatialCoverageBand(properties.number("dbm"), properties.string("title"), rgb, polygons)
    }
}

/** Polygon and MultiPolygon geometry; anything else has no area to draw. */
private fun polygons(geometry: JsonObject): List<SpatialCoveragePolygon> {
    val coordinates = geometry["coordinates"] as? JsonArray
    return when (geometry.string("type")?.lowercase()) {
        "polygon" -> listOfNotNull(coordinates?.let(::polygon))
        "multipolygon" -> coordinates.orEmpty().mapNotNull { (it as? JsonArray)?.let(::polygon) }
        else -> emptyList()
    }
}

private fun polygon(rings: JsonArray): SpatialCoveragePolygon? {
    val coordinates = rings.map { ring -> (ring as? JsonArray).orEmpty().mapNotNull(::position) }
    val outer = coordinates.firstOrNull()?.takeIf { it.size >= MIN_RING } ?: return null
    return SpatialCoveragePolygon(outer, coordinates.drop(1).filter { it.size >= MIN_RING })
}

/** A GeoJSON position is longitude first. */
private fun position(element: JsonElement): LatLon? {
    val values = (element as? JsonArray).orEmpty().map { (it as? JsonPrimitive)?.doubleOrNull }
    val longitude = values.getOrNull(0)
    val latitude = values.getOrNull(1)
    return if (longitude != null && latitude != null) LatLon(latitude, longitude) else null
}

private fun extent(bands: List<SpatialCoverageBand>): GeoBounds {
    var south = Double.POSITIVE_INFINITY
    var north = Double.NEGATIVE_INFINITY
    var west = Double.POSITIVE_INFINITY
    var east = Double.NEGATIVE_INFINITY
    for (point in bands.flatMap { band -> band.polygons.flatMap { it.outer } }) {
        south = min(south, point.latitude)
        north = max(north, point.latitude)
        west = min(west, point.longitude)
        east = max(east, point.longitude)
    }
    return GeoBounds(south = south, west = west, north = north, east = east)
}

/** `#rrggbb` as `0xRRGGBB`, the form [CoveragePalette] writes. */
private fun hexColor(text: String?): Int? =
    text?.takeIf { it.length == HEX_COLOR_LENGTH && it.startsWith('#') }?.drop(1)?.toIntOrNull(HEX_RADIX)

private fun JsonObject?.string(key: String): String? =
    (this?.get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonObject?.number(key: String): Double? =
    (this?.get(key) as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull

private const val MIN_RING = 3
private const val METERS_PER_KM = 1000.0
private const val HEX_COLOR_LENGTH = 7
private const val HEX_RADIX = 16
