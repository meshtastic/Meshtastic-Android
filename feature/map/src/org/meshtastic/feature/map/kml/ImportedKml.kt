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
package org.meshtastic.feature.map.kml

import org.meshtastic.feature.map.geojson.geoJsonIconUrls
import org.meshtastic.feature.map.layers.MAX_KMZ_INFLATED_BYTES

/**
 * A converted KML or KMZ: the GeoJSON both flavors' renderers draw, the ground overlays the document drapes, and the
 * packed images either of them names.
 *
 * [images] is keyed by each file's path inside the archive, which is what a placemark's or overlay's `<href>` names.
 * Empty for a bare `.kml`, whose icons are ordinary URLs. [geoJson] is null when the document has no vector features.
 */
class ImportedKml(
    val geoJson: String?,
    val groundOverlays: List<KmlGroundOverlay>,
    val images: Map<String, ByteArray>,
) {
    /**
     * [geoJson], or an empty `FeatureCollection` for an overlay-only document, which every parser downstream accepts.
     */
    val featureCollection: String
        get() = geoJson ?: EMPTY_FEATURE_COLLECTION
}

private const val EMPTY_FEATURE_COLLECTION = """{"type":"FeatureCollection","features":[]}"""

/**
 * Reads a KML or KMZ and converts it; null when [bytes] is an unreadable archive or holds nothing drawable at all.
 *
 * Only the images the converted document names are extracted. The document and the images share one
 * [MAX_KMZ_INFLATED_BYTES] budget.
 */
fun importKml(bytes: ByteArray): ImportedKml? {
    val document = readKmlDocument(bytes)
    val conversion = document?.let(KmlToGeoJson::convertDocument)
    if (conversion == null || (conversion.geoJson == null && conversion.groundOverlays.isEmpty())) return null
    val hrefs = conversion.geoJson?.let(::geoJsonIconUrls).orEmpty() + conversion.groundOverlays.map { it.href }
    return ImportedKml(
        conversion.geoJson,
        conversion.groundOverlays,
        readKmlArchiveImages(bytes, hrefs, MAX_KMZ_INFLATED_BYTES - document.encodeToByteArray().size),
    )
}
