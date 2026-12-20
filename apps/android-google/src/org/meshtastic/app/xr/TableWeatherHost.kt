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
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import org.meshtastic.core.common.di.ApplicationCoroutineScope
import org.meshtastic.core.di.CoroutineDispatchers
import org.meshtastic.core.network.repository.NetworkRepository
import org.meshtastic.feature.coverage.spatialCoverageEstimate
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

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun coverage(nodeNum: Int): Flow<SpatialCoverageEstimate?> = layers
        .latestCoverageFor(nodeNum)
        .mapLatest { item ->
            item ?: return@mapLatest null
            val bytes = layers.readLayerBytes(item) ?: return@mapLatest null
            val file = SpatialCoverageFile(item.id, item.nodeNum, item.isVisible, item.createdAt ?: 0L)
            spatialCoverageEstimate(bytes.decodeToString(), file)
        }
        .flowOn(dispatchers.io)
}

private fun decodePng(bytes: ByteArray): RadarRaster? {
    val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
    val pixels = IntArray(bitmap.width * bitmap.height)
    bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
    return RadarRaster(bitmap.width, bitmap.height, pixels).also { bitmap.recycle() }
}
