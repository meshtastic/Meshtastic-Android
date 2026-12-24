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
package org.meshtastic.feature.map.maplibre.terrain

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.meshtastic.feature.map.terrain.RegionTerrain

/** The terrain downloaded on this device, for a terrain reader to fall back on with no connection. */
@Composable
fun rememberDownloadedTerrain(): List<RegionTerrain> {
    val terrain = OfflineTerrainRepository.default
    LaunchedEffect(terrain) { terrain.refresh() }
    val region by terrain.region.collectAsStateWithLifecycle()
    return remember(region) { listOfNotNull(region?.let { RegionTerrain(terrain.tileStore, it.bounds) }) }
}
