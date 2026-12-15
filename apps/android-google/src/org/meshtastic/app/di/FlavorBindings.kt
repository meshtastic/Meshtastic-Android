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
@file:Suppress("ktlint:standard:max-line-length")

package org.meshtastic.app.di

import android.content.Context
import com.datadog.android.okhttp.DatadogEventListener
import com.datadog.android.okhttp.DatadogInterceptor
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import org.meshtastic.app.location.GoogleFusedLocationClient
import org.meshtastic.app.map.hud.GoogleFusedOrientationSource
import org.meshtastic.app.theme.GoogleFontsEventFontResolver
import org.meshtastic.core.data.repository.FusedLocationClient
import org.meshtastic.core.ui.theme.EventFontResolver
import org.meshtastic.feature.map.hud.FusedOrientationSource

@ContributesTo(AppScope::class)
@BindingContainer
object FlavorBindings {
    /** Downloadable Google Fonts for event branding — Google flavor only. */
    @Provides
    @SingleIn(AppScope::class)
    fun eventFontResolver(): EventFontResolver = GoogleFontsEventFontResolver()

    /**
     * Play services' fused orientation for the camera mesh view, which falls back to the rotation vector without it.
     */
    @Provides
    @SingleIn(AppScope::class)
    fun fusedOrientationSource(context: Context): FusedOrientationSource = GoogleFusedOrientationSource(context)

    /** Play services' fused location for every location consumer, where the phone runs Play services. */
    @Provides
    @SingleIn(AppScope::class)
    fun fusedLocationClient(context: Context): FusedLocationClient = GoogleFusedLocationClient(context)

    /**
     * Datadog network instrumentation for the shared Ktor `HttpClient`. The interceptor emits RUM Resource spans with
     * full DNS/connect/SSL/download timing for first-party (`meshtastic.org`) requests, and the event listener supplies
     * the fine-grained timing breakdown. Requires `Trace.enable(...)` (see `GooglePlatformAnalytics.initDatadog`).
     */
    @Provides
    @SingleIn(AppScope::class)
    fun okHttpNetworkInstrumentation(): OkHttpNetworkInstrumentation = OkHttpNetworkInstrumentation(
        interceptors = listOf(DatadogInterceptor.Builder(tracedHosts = listOf("meshtastic.org")).build()),
        eventListenerFactory = DatadogEventListener.Factory(),
    )
}
