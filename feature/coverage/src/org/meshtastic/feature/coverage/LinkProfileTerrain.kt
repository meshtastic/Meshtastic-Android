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

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import kotlinx.coroutines.withContext
import org.meshtastic.feature.map.terrain.MapterhornElevationTiles
import org.meshtastic.feature.map.terrain.RegionTerrain
import org.meshtastic.feature.map.terrain.mapterhornTileCache
import org.meshtastic.feature.map.terrain.spatial.MapterhornTileSource
import org.meshtastic.feature.map.terrain.spatial.SpatialLinkGround

/**
 * The line of sight sheet's terrain reader: Mapterhorn tiles through the coverage terrain cache, on the coverage
 * compute dispatcher. Terrain the network can't supply is read from [offlineTerrain], the downloaded map regions.
 */
@Composable
fun rememberLinkProfiler(offlineTerrain: List<RegionTerrain> = emptyList()): LinkProfiler = remember(offlineTerrain) {
    val store = mapterhornTileCache()
    val profiler: LinkProfiler = { from, to, frequencyMHz ->
        withContext(coverageComputeDispatcher) {
            // A source for each link: the tiles latch a network failure, and the next link should try again.
            val source = MapterhornTileSource(MapterhornElevationTiles(SharedTerrain.http, store, offlineTerrain))
            SpatialLinkGround.profile(source, from, to, frequencyMHz)
        }
    }
    profiler
}
