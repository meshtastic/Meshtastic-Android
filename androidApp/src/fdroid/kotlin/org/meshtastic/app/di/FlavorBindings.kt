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
package org.meshtastic.app.di

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Named
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import org.meshtastic.core.common.di.GOOGLE_SERVICES_AVAILABLE
import org.meshtastic.core.data.repository.FusedLocationClient
import org.meshtastic.core.ui.theme.EventFontResolver
import org.meshtastic.feature.map.hud.FusedOrientationSource

@ContributesTo(AppScope::class)
@BindingContainer
object FlavorBindings {
    @Suppress("FunctionOnlyReturningConstant") // Flavor-dispatched: the google flavor returns a different value.
    @Provides
    @SingleIn(AppScope::class)
    @Named(GOOGLE_SERVICES_AVAILABLE)
    fun googleServicesAvailable(): Boolean = false

    /** No Play Services font provider on F-Droid — event fonts stay off; UI falls back to the app typeface. */
    @Provides
    @SingleIn(AppScope::class)
    fun eventFontResolver(): EventFontResolver = EventFontResolver { null }

    /** F-Droid has no Play services orientation fusion, so the camera mesh view uses the platform rotation vector. */
    @Provides
    @SingleIn(AppScope::class)
    fun fusedOrientationSource(): FusedOrientationSource = FusedOrientationSource.NONE

    /** No Play services: location comes from the platform's providers. */
    @Provides
    @SingleIn(AppScope::class)
    fun fusedLocationClient(): FusedLocationClient = FusedLocationClient.NONE

    /** No analytics on F-Droid — the shared Ktor `HttpClient` gets no Datadog interceptor or event listener. */
    @Provides
    @SingleIn(AppScope::class)
    fun okHttpNetworkInstrumentation(): OkHttpNetworkInstrumentation = OkHttpNetworkInstrumentation.NONE
}
