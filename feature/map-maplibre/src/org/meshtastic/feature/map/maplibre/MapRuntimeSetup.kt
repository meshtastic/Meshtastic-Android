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
package org.meshtastic.feature.map.maplibre

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import co.touchlab.kermit.Logger
import io.ktor.client.HttpClient
import org.maplibre.compose.location.LocationPuckPlugin
import org.maplibre.compose.map.DefaultMapRuntime
import org.meshtastic.core.common.di.graphAccessor
import org.meshtastic.core.di.CoroutineDispatchers
import org.meshtastic.feature.map.maplibre.di.FeatureMapMaplibreCommonAccessors
import org.meshtastic.feature.map.maplibre.tiles.radarResourceProvider
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.coroutines.CoroutineContext

private val logger = Logger.withTag("MapRuntime")

@OptIn(ExperimentalAtomicApi::class)
private val configured = AtomicBoolean(false)

/**
 * Configures MapLibre's process-wide runtime: the location puck's layer type and the smoothed weather radar.
 *
 * MapLibre fixes these when the first map is created, so both map entry points call this ahead of `rememberMapState`.
 * Safe to call on every composition.
 */
@Composable
internal fun InstallMapRuntime() {
    val client: HttpClient = remember { graphAccessor<FeatureMapMaplibreCommonAccessors>().httpClient }
    val dispatchers: CoroutineDispatchers = remember {
        graphAccessor<FeatureMapMaplibreCommonAccessors>().coroutineDispatchers
    }
    remember(client) { configureMapRuntime(client, dispatchers.default) }
}

@OptIn(ExperimentalAtomicApi::class)
private fun configureMapRuntime(client: HttpClient, renderContext: CoroutineContext) {
    if (!configured.compareAndSet(expectedValue = false, newValue = true)) return
    runCatching {
        DefaultMapRuntime.configure {
            plugins += LocationPuckPlugin
            radarResourceProvider(client, renderContext)?.let { resourceProvider = it }
        }
    }
        .onFailure { logger.w(it) { "Could not configure the map runtime" } }
}
