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
package org.meshtastic.feature.xr.di

import android.content.Context
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import io.ktor.client.HttpClient
import org.meshtastic.core.common.di.ApplicationCoroutineScope
import org.meshtastic.feature.cinema.catalog.CinemaCatalog
import org.meshtastic.feature.xr.cinemaCatalog
import org.meshtastic.feature.xr.cinemaDir

@ContributesTo(AppScope::class)
@BindingContainer
object FeatureXrBindings {
    /** The app's one room catalog, whose downloads outlive the picker that starts them. */
    @Provides
    @SingleIn(AppScope::class)
    fun provideCinemaCatalog(
        context: Context,
        http: HttpClient,
        applicationScope: ApplicationCoroutineScope,
    ): CinemaCatalog = cinemaCatalog(http, cinemaDir(context), applicationScope)
}
