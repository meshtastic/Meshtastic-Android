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
package org.meshtastic.feature.xr

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import io.ktor.client.HttpClient
import org.meshtastic.feature.map.terrain.GeoBounds
import org.meshtastic.feature.map.terrain.MapterhornElevationTiles
import org.meshtastic.feature.map.terrain.RegionTerrain
import org.meshtastic.feature.map.terrain.cinema.LookoutSampler
import org.meshtastic.feature.map.terrain.mapterhornTileCache
import org.meshtastic.feature.map.terrain.spatial.ElevationTileSource
import org.meshtastic.feature.map.terrain.spatial.LatLon
import org.meshtastic.feature.map.terrain.spatial.MapterhornTileSource

/** The terrain the cinema rooms read, from the same Mapterhorn tiles and downloaded regions as the 3D map. */
internal class RoomTerrain(private val http: HttpClient, private val regions: suspend () -> List<RegionTerrain>) {
    /** A fresh source over the regions downloaded now: the tiles' network-failed latch never resets. */
    suspend fun source(): ElevationTileSource = source(regions())

    /** The regions downloaded now, with their boxes and a source over exactly those. */
    suspend fun snapshot(): Pair<List<GeoBounds>, ElevationTileSource> = regions().let { now ->
        now.map { it.bounds } to source(now)
    }

    private fun source(now: List<RegionTerrain>): ElevationTileSource =
        MapterhornTileSource(MapterhornElevationTiles(http, mapterhornTileCache(), now))

    /** Each downloaded region's box. */
    suspend fun regionBounds(): List<GeoBounds> = regions().map { it.bounds }

    /** The box round every downloaded region; null with none. */
    suspend fun bounds(): GeoBounds? = regions()
        .map { it.bounds }
        .reduceOrNull { a, b ->
            GeoBounds(
                south = minOf(a.south, b.south),
                west = minOf(a.west, b.west),
                north = maxOf(a.north, b.north),
                east = maxOf(a.east, b.east),
            )
        }

    /** The ground under each of [points] at [zoom], null where the terrain does not reach. */
    suspend fun elevations(points: List<LatLon>, zoom: Int = GROUND_ZOOM): List<Double?> {
        val sampler = LookoutSampler(source())
        return points.map { sampler.elevation(it, zoom)?.toDouble() }
    }

    private companion object {
        const val GROUND_ZOOM = 14 // capped by the sampler at the source's finest
    }
}

/** A [RoomTerrain] over [regions], its HTTP client closed when it leaves. */
@Composable
internal fun rememberRoomTerrain(regions: suspend () -> List<RegionTerrain>): RoomTerrain {
    val http = remember { terrainHttpClient() }
    DisposableEffect(http) { onDispose { http.close() } }
    return remember(http, regions) { RoomTerrain(http, regions) }
}
