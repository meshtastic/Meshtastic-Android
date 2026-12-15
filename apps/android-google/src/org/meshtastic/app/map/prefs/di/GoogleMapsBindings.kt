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
package org.meshtastic.app.map.prefs.di

import android.content.Context
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import org.meshtastic.app.map.ContextMapFileStorage
import org.meshtastic.app.map.MapFileStorage
import org.meshtastic.core.di.CoroutineDispatchers
import org.meshtastic.core.prefs.di.createRawPreferencesDataStore

@ContributesTo(AppScope::class)
@BindingContainer
object GoogleMapsBindings {

    @Provides
    @SingleIn(AppScope::class)
    fun provideGoogleMapsDataStore(context: Context, dispatchers: CoroutineDispatchers): GoogleMapsDataStore =
        createRawPreferencesDataStore(
            context,
            dispatchers,
            legacyName = "google_maps_prefs",
            fileName = "google_maps_ds",
        )
            .asGoogleMapsDataStore()

    @Provides fun provideMapFileStorage(context: Context): MapFileStorage = ContextMapFileStorage(context)
}
