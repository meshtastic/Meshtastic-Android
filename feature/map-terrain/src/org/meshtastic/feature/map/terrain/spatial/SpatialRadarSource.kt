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
package org.meshtastic.feature.map.terrain.spatial

import io.ktor.client.HttpClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.io.IOException
import org.meshtastic.feature.map.terrain.GeoBounds
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds

/**
 * The live NOAA radar for a terrain table: one fetch per box and five-minute period, the last image kept for one more
 * period after a failed fetch, one retry when nothing is up. [decode] reads the PNG and [smooth] draws a plan's cells
 * smooth, as in [SpatialWeatherRadar.fetch].
 */
class SpatialRadarSource(
    private val client: HttpClient,
    private val decode: (ByteArray) -> RadarRaster?,
    private val smooth: (RadarRaster, RadarCells, Int, Int) -> RadarRaster?,
    private val epochSeconds: () -> Long = { Clock.System.now().epochSeconds },
) {
    private val mutex = Mutex()
    private var cache: SpatialWeatherRadarCache? = null
    private var settled: Settled? = null

    /** The radar over [frame] for the current period, or null when the table is outside the coverage or it failed. */
    suspend fun radar(frame: SpatialFrame): RadarRaster? = mutex.withLock {
        val bounds = frame.bounds
        val center = LatLon((bounds.south + bounds.north) / 2, (bounds.west + bounds.east) / 2)
        if (!SpatialWeatherRadar.covers(center)) return@withLock null
        val period = SpatialWeatherRadar.refreshPeriod(epochSeconds())
        cache?.current(bounds, period)?.let {
            return@withLock it
        }
        val done = settled?.takeIf { it.bounds == bounds && it.period == period }
        if (done != null) done.image else fetchOrRecover(frame, period, retried = false)
    }

    /** [radar] now and again at the start of every period after, for as long as it is collected. */
    fun radarUpdates(frame: SpatialFrame): Flow<RadarRaster?> = flow {
        while (true) {
            emit(radar(frame))
            val interval = SpatialWeatherRadar.REFRESH_INTERVAL.inWholeSeconds
            val next = (SpatialWeatherRadar.refreshPeriod(epochSeconds()) + 1) * interval
            delay(maxOf(1L, next - epochSeconds()).seconds)
        }
    }

    private suspend fun fetchOrRecover(frame: SpatialFrame, period: Long, retried: Boolean): RadarRaster? {
        val bounds = frame.bounds
        val image =
            try {
                SpatialWeatherRadar.fetch(SpatialWeatherRadar.plan(frame, period), client, decode, smooth)
            } catch (e: CancellationException) {
                throw e
            } catch (_: IOException) {
                null
            }
        if (image != null) {
            cache = SpatialWeatherRadarCache(bounds, period, image)
            return image
        }
        return when (val recovery = SpatialWeatherRadar.afterFailedFetch(cache, bounds, period, retried)) {
            is RadarRecovery.Keep -> recovery.image.also { settled = Settled(bounds, period, it) }

            RadarRecovery.Retry -> {
                delay(SpatialWeatherRadar.RETRY_DELAY)
                fetchOrRecover(frame, SpatialWeatherRadar.refreshPeriod(epochSeconds()), retried = true)
            }

            RadarRecovery.Clear -> {
                settled = Settled(bounds, period, null)
                null
            }
        }
    }

    private class Settled(val bounds: GeoBounds, val period: Long, val image: RadarRaster?)
}
