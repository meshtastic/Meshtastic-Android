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
package org.meshtastic.app.map.offline.pmtiles

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerializationException
import kotlinx.serialization.protobuf.ProtoBuf
import org.meshtastic.feature.map.terrain.GeoBounds
import org.meshtastic.feature.map.terrain.spatial.LatLon
import org.meshtastic.feature.map.terrain.spatial.PlaceKind
import org.meshtastic.feature.map.terrain.spatial.PlaceLabel
import org.meshtastic.feature.map.terrain.spatial.SpatialPlaceLabels
import org.meshtastic.feature.map.terrain.spatial.contains
import org.meshtastic.feature.map.terrain.vector.MvtDecoder
import org.meshtastic.feature.map.terrain.vector.VectorTile
import java.util.Locale

/** Place and water names for the 3D terrain map, from the downloaded Protomaps tiles. */
internal object OfflinePlaces {
    private val LAYERS = setOf("places", "water")

    /** Whether any region is downloaded: every zoom of the basemap carries names. */
    fun available(store: OfflineRegionStore): Boolean = store.list().isNotEmpty()

    /** The names in [bounds] from every downloaded region that touches it, each once, in the app's language. */
    fun labels(bounds: GeoBounds, store: OfflineRegionStore, locale: Locale = Locale.getDefault()): List<PlaceLabel> {
        val features = mutableListOf<OfflineFeature>()
        store.readTiles(bounds, zoom = { SpatialPlaceLabels.tileZoom(bounds, it.zoomRange) }) { tile, bytes ->
            features += decode(tile, bytes)
        }
        return OfflineMapLabels.ranked(features, locale)
            .map {
                PlaceLabel(
                    it.name,
                    LatLon(it.position.latitude, it.position.longitude),
                    kind(it.kind),
                    it.minZoom,
                    it.rank,
                )
            }
            .filter { bounds.contains(it.position) }
    }

    /** The labeled points of one tile's `places` and `water` layers. */
    @OptIn(ExperimentalSerializationApi::class)
    fun decode(tile: TileIndex, bytes: ByteArray): List<OfflineFeature> {
        val layers =
            try {
                ProtoBuf.decodeFromByteArray(VectorTile.serializer(), bytes).layers
            } catch (_: SerializationException) {
                emptyList()
            }
        return layers
            .filter { it.name in LAYERS }
            .flatMap { layer ->
                layer.features
                    .filter { it.type == VectorTile.GEOM_POINT }
                    .map { feature ->
                        val points = MvtDecoder.decodeGeometry(feature.type, feature.geometry).flatten()
                        OfflineFeature(
                            layerName = layer.name,
                            geometryType = feature.type,
                            rings =
                            listOf(points.map { WebMercatorTileMath.tileLocalToLatLng(tile, layer.extent, it) }),
                            properties = feature.properties(layer),
                        )
                    }
            }
    }

    private fun kind(kind: OfflineMapLabel.Kind): PlaceKind = when (kind) {
        OfflineMapLabel.Kind.Region -> PlaceKind.Region
        OfflineMapLabel.Kind.City -> PlaceKind.City
        OfflineMapLabel.Kind.Town -> PlaceKind.Town
        OfflineMapLabel.Kind.Water -> PlaceKind.Water
        OfflineMapLabel.Kind.Village -> PlaceKind.Village
        OfflineMapLabel.Kind.Suburb -> PlaceKind.Suburb
        OfflineMapLabel.Kind.Neighborhood -> PlaceKind.Neighborhood
    }
}
