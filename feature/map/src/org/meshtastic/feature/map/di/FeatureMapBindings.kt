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
package org.meshtastic.feature.map.di

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import io.ktor.client.HttpClient
import org.meshtastic.core.di.CoroutineDispatchers
import org.meshtastic.core.repository.MapPrefs
import org.meshtastic.feature.map.layers.MapLayersManager

@ContributesTo(AppScope::class)
@BindingContainer
object FeatureMapBindings {

    /** Provided here because the manager's storage location and file system are constructor parameters for tests. */
    @Provides
    @SingleIn(AppScope::class)
    fun provideMapLayersManager(
        dispatchers: CoroutineDispatchers,
        httpClient: HttpClient,
        mapPrefs: MapPrefs,
    ): MapLayersManager = MapLayersManager(dispatchers, httpClient, mapPrefs)
}
