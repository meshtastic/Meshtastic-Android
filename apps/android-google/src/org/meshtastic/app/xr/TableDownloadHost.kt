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

import co.touchlab.kermit.Logger
import com.google.android.gms.maps.model.LatLng
import com.google.android.gms.maps.model.LatLngBounds
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.meshtastic.app.map.offline.pmtiles.OfflineDownloadState
import org.meshtastic.app.map.offline.pmtiles.OfflineRegionExtractor
import org.meshtastic.core.common.di.ApplicationCoroutineScope
import org.meshtastic.core.common.util.safeCatching
import org.meshtastic.core.di.CoroutineDispatchers
import org.meshtastic.feature.map.terrain.GeoBounds
import org.meshtastic.feature.xr.TableDownloadFeed
import org.meshtastic.feature.xr.TableDownloadSource
import org.meshtastic.feature.xr.table.TableDownloadProgress
import org.meshtastic.feature.xr.table.TableRegion

/** Downloads the 3D map table's area into the user's offline regions, the same way the map's region download does. */
@SingleIn(AppScope::class)
@Inject
class TableDownloadHost(
    private val extractor: OfflineRegionExtractor,
    private val dispatchers: CoroutineDispatchers,
    private val downloadFeed: TableDownloadFeed,
    private val scope: ApplicationCoroutineScope,
) : TableDownloadSource {

    private val progressState = MutableStateFlow<TableDownloadProgress?>(null)
    private var job: Job? = null

    override val maxTiles: Int = OfflineRegionExtractor.MAX_TILES_PER_REGION
    override val progress: StateFlow<TableDownloadProgress?> = progressState.asStateFlow()

    /** Hands the table this source. */
    fun start() {
        downloadFeed.source.value = this
    }

    override suspend fun regions(): List<TableRegion> = withContext(dispatchers.io) {
        safeCatching { extractor.store.list() }
            .getOrDefault(emptyList())
            .filter { it.includesBasemap }
            .map { TableRegion(GeoBounds(it.southLat, it.westLon, it.northLat, it.eastLon), it.maxZoom) }
    }

    override fun download(bounds: GeoBounds, zooms: IntRange) {
        if (job?.isActive == true) return
        val box = LatLngBounds(LatLng(bounds.south, bounds.west), LatLng(bounds.north, bounds.east))
        progressState.value = TableDownloadProgress.Running(0, 0)
        job = scope.launch {
            safeCatching {
                extractor.download(box, zooms).collect { state ->
                    progressState.value =
                        when (state) {
                            is OfflineDownloadState.InProgress ->
                                TableDownloadProgress.Running(state.completed, state.total)

                            is OfflineDownloadState.Complete -> TableDownloadProgress.Done

                            is OfflineDownloadState.Failed -> TableDownloadProgress.Failed
                        }
                }
            }
                .onFailure { e ->
                    Logger.w(e) { "Table area download failed" }
                    progressState.value = TableDownloadProgress.Failed
                }
        }
    }
}
