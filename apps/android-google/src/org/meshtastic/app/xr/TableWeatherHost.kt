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

import android.graphics.BitmapFactory
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.ktor.client.HttpClient
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.withContext
import org.meshtastic.core.common.di.ApplicationCoroutineScope
import org.meshtastic.core.di.CoroutineDispatchers
import org.meshtastic.core.network.repository.NetworkRepository
import org.meshtastic.core.repository.NodeRepository
import org.meshtastic.feature.coverage.spatialCoverageEstimate
import org.meshtastic.feature.map.layers.LayerType
import org.meshtastic.feature.map.layers.MapLayerItem
import org.meshtastic.feature.map.layers.MapLayersManager
import org.meshtastic.feature.map.terrain.spatial.RadarRaster
import org.meshtastic.feature.map.terrain.spatial.SpatialCoverageEstimate
import org.meshtastic.feature.map.terrain.spatial.SpatialCoverageFile
import org.meshtastic.feature.map.terrain.spatial.SpatialFrame
import org.meshtastic.feature.map.terrain.spatial.SpatialRadarSource
import org.meshtastic.feature.map.terrain.spatial.SpatialWeatherRadar
import org.meshtastic.feature.xr.TableWeatherFeed
import org.meshtastic.feature.xr.TableWeatherSource
import org.meshtastic.feature.xr.table.TableRadarSmoothing
import java.util.Locale

/** Feeds the 3D table the live NOAA radar and the saved Site Planner coverage estimates. */
@SingleIn(AppScope::class)
@Inject
class TableWeatherHost(
    client: HttpClient,
    networkRepository: NetworkRepository,
    nodeRepository: NodeRepository,
    private val layers: MapLayersManager,
    private val dispatchers: CoroutineDispatchers,
    private val weatherFeed: TableWeatherFeed,
    scope: ApplicationCoroutineScope,
) : TableWeatherSource {
    private val radarSource = SpatialRadarSource(client, ::decodePng, TableRadarSmoothing::smooth)

    override val online: StateFlow<Boolean> =
        networkRepository.networkAvailable.stateIn(scope, SharingStarted.WhileSubscribed(), false)

    override val radarOffered: Boolean
        get() = SpatialWeatherRadar.isOffered(null, null, Locale.getDefault().country)

    /** Hands this to the 3D table. */
    fun start() {
        weatherFeed.source.value = this
    }

    override fun radar(frame: SpatialFrame): Flow<RadarRaster?> = radarSource.radarUpdates(frame).flowOn(dispatchers.io)

    override val connectedRadio: Flow<Int?> = nodeRepository.ourNodeInfo.map { it?.num }.distinctUntilChanged()

    override val coverageFiles: Flow<List<SpatialCoverageFile>> =
        layers.mapLayers
            .map { items -> items.filter { it.layerType == LayerType.COVERAGE }.map(::coverageFile) }
            .distinctUntilChanged()

    override suspend fun coverageEstimate(file: SpatialCoverageFile): SpatialCoverageEstimate? =
        withContext(dispatchers.io) {
            layers.mapLayers.value
                .firstOrNull { it.id == file.id }
                ?.let { layers.readLayerBytes(it) }
                ?.let { spatialCoverageEstimate(it.decodeToString(), file) }
        }
}

private fun coverageFile(item: MapLayerItem) =
    SpatialCoverageFile(item.id, item.nodeNum, item.isVisible, item.createdAt ?: 0L)

private fun decodePng(bytes: ByteArray): RadarRaster? {
    val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
    val pixels = IntArray(bitmap.width * bitmap.height)
    bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
    return RadarRaster(bitmap.width, bitmap.height, pixels).also { bitmap.recycle() }
}
