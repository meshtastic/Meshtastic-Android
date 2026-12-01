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
package org.meshtastic.feature.map.maplibre.di

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesTo
import io.ktor.client.HttpClient
import org.meshtastic.core.di.CoroutineDispatchers
import org.meshtastic.core.repository.MapPrefs
import org.meshtastic.core.repository.MapTileProviderPrefs
import org.meshtastic.feature.map.layers.LayerOpacityStore
import org.meshtastic.feature.map.layers.MapLayersManager
import org.meshtastic.feature.map.tiles.CustomTileProviderRepository

@ContributesTo(AppScope::class)
interface FeatureMapMaplibreCommonAccessors {
    val mapPrefs: MapPrefs
    val mapTileProviderPrefs: MapTileProviderPrefs
    val layerOpacityStore: LayerOpacityStore
    val mapLayersManager: MapLayersManager
    val customTileProviderRepository: CustomTileProviderRepository
    val httpClient: HttpClient
    val coroutineDispatchers: CoroutineDispatchers
}
