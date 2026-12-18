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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import kotlinx.coroutines.withContext
import org.maplibre.compose.sources.GeoJsonData
import org.meshtastic.core.common.util.ioDispatcher
import org.meshtastic.core.common.util.safeCatching
import org.meshtastic.feature.map.layers.mapLayerFileSystem
import org.meshtastic.feature.map.layers.toLocalPath

/**
 * MapLibre GL JS fetches a URI itself, and a `file://` layer lives in the tab's in-memory store where no fetch reaches,
 * so a local layer is read here and handed over as text. A network layer keeps its URI.
 */
@Composable
internal actual fun rememberLayerGeoJson(uri: String): GeoJsonData {
    if (!uri.startsWith(FILE_SCHEME)) return GeoJsonData.Uri(uri)
    val data by
        produceState<GeoJsonData>(EMPTY_COLLECTION, uri) {
            withContext(ioDispatcher) {
                safeCatching { mapLayerFileSystem().read(uri.toLocalPath()) { readUtf8() } }.getOrNull()
            }
                ?.let { value = GeoJsonData.JsonString(it) }
        }
    return data
}

private const val FILE_SCHEME = "file:"
private val EMPTY_COLLECTION = GeoJsonData.JsonString("""{"type":"FeatureCollection","features":[]}""")
