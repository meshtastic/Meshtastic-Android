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
package org.meshtastic.web.di

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.coroutineScope
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Named
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import io.ktor.client.HttpClient
import io.ktor.client.engine.js.Js
import kotlinx.serialization.json.Json
import org.meshtastic.core.common.di.PROCESS_LIFECYCLE
import org.meshtastic.core.network.installApiDefaults
import org.meshtastic.core.network.service.ApiService
import org.meshtastic.core.network.service.ApiServiceImpl
import org.meshtastic.core.repository.AppIconBadge
import org.meshtastic.core.repository.NotificationManager
import org.meshtastic.core.repository.NotificationPrefs
import org.meshtastic.core.repository.PacketRepository
import org.meshtastic.core.service.UnreadBadgeSync
import org.meshtastic.web.WebBuildConfig
import org.meshtastic.web.platform.WebAppIconBadge
import org.meshtastic.web.platform.WebNotificationManager

/**
 * Web runtime wiring: the browser's notifications, icon badge and HTTP. The service state, message queue and
 * notification dispatch are shared with desktop from `core:service`'s `jvmWasm` source set.
 */
@ContributesTo(AppScope::class)
@BindingContainer
object WebRuntimeBindings {

    @Provides
    @SingleIn(AppScope::class)
    fun provideNotificationManager(
        prefs: NotificationPrefs,
        @Named(PROCESS_LIFECYCLE) processLifecycle: Lifecycle,
    ): NotificationManager = WebNotificationManager(prefs, processLifecycle.coroutineScope)

    @Provides
    @SingleIn(AppScope::class)
    fun provideAppIconBadge(): AppIconBadge = WebAppIconBadge()

    @Provides
    @SingleIn(AppScope::class)
    fun provideUnreadBadgeSync(packetRepository: PacketRepository, badge: AppIconBadge): UnreadBadgeSync =
        UnreadBadgeSync(packetRepository, badge)

    @Provides
    @SingleIn(AppScope::class)
    fun provideApiService(httpClient: HttpClient): ApiService = ApiServiceImpl(httpClient)

    /** Ktor [HttpClient] on the browser's fetch. A browser sets its own User-Agent. */
    @Provides
    @SingleIn(AppScope::class)
    fun provideHttpClient(json: Json): HttpClient = HttpClient(Js) {
        installApiDefaults(json, userAgent = null, logRequests = WebBuildConfig.IS_DEBUG)
    }
}
