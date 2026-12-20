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
package org.meshtastic.app.xr

import android.app.Application
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.withContext
import org.meshtastic.app.map.offline.pmtiles.OfflineBuildings
import org.meshtastic.app.map.offline.pmtiles.OfflineRegionStore
import org.meshtastic.app.map.offline.pmtiles.readTiles
import org.meshtastic.core.common.util.safeCatching
import org.meshtastic.core.di.CoroutineDispatchers
import org.meshtastic.feature.map.terrain.GeoBounds
import org.meshtastic.feature.map.terrain.cinema.CityFootprint
import org.meshtastic.feature.map.terrain.cinema.RooftopCity
import org.meshtastic.feature.map.terrain.cinema.RooftopSearch
import org.meshtastic.feature.map.terrain.cinema.RooftopSite
import org.meshtastic.feature.map.terrain.cinema.RooftopSites
import org.meshtastic.feature.map.terrain.spatial.LatLon
import org.meshtastic.feature.xr.RooftopFeed
import org.meshtastic.feature.xr.RooftopSource
import java.io.File

/** Reads the city rooms' rooftops and the buildings round them from the downloaded basemap regions. */
@SingleIn(AppScope::class)
@Inject
class RooftopHost(private val application: Application, private val dispatchers: CoroutineDispatchers) : RooftopSource {

    private val store by lazy { OfflineRegionStore(File(application.filesDir, OfflineRegionStore.DIRECTORY)) }

    /** Hands the scenes this source. */
    fun start() {
        RooftopFeed.source.value = this
    }

    override suspend fun rooftops(center: LatLon?): RooftopSearch? = withContext(dispatchers.io) {
        safeCatching {
            basemapBox()?.let { box ->
                RooftopSites.search(RooftopSites.searchBox(box, center)) { bounds, maxTiles ->
                    read(bounds, maxTiles)
                }
            }
        }
            .getOrNull()
            ?.takeIf { it.tallest.isNotEmpty() }
    }

    override suspend fun city(site: RooftopSite): List<CityFootprint> = withContext(dispatchers.io) {
        safeCatching { read(RooftopCity.bounds(site), RooftopCity.MAX_TILES) }.getOrDefault(emptyList())
    }

    private fun basemapBox(): GeoBounds? = store
        .list()
        .filter { it.includesBasemap && it.maxZoom >= OfflineBuildings.MIN_ZOOM }
        .map { GeoBounds(it.southLat, it.westLon, it.northLat, it.eastLon) }
        .reduceOrNull { a, b ->
            GeoBounds(
                minOf(a.south, b.south),
                minOf(a.west, b.west),
                maxOf(a.north, b.north),
                maxOf(a.east, b.east),
            )
        }

    private fun read(bounds: GeoBounds, maxTiles: Int): List<CityFootprint> {
        val footprints = mutableListOf<CityFootprint>()
        store.readTiles(bounds, zoom = { OfflineBuildings.zoom(bounds, it.zoomRange, maxTiles) }) { tile, bytes ->
            OfflineBuildings.decode(tile, bytes).mapTo(footprints) {
                CityFootprint(it.outline, it.heightMeters, it.minHeightMeters)
            }
        }
        return footprints
    }
}
