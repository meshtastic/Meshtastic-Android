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
import org.meshtastic.core.data.datasource.BundledAssetReader
import org.meshtastic.core.di.CoroutineDispatchers
import org.meshtastic.core.network.installApiDefaults
import org.meshtastic.core.network.service.ApiService
import org.meshtastic.core.network.service.ApiServiceImpl
import org.meshtastic.core.repository.AppIconBadge
import org.meshtastic.core.repository.ConnectionStateProvider
import org.meshtastic.core.repository.MeshNotificationManager
import org.meshtastic.core.repository.MeshWorkerManager
import org.meshtastic.core.repository.MessageQueue
import org.meshtastic.core.repository.NeighborInfoResponseProvider
import org.meshtastic.core.repository.NotificationManager
import org.meshtastic.core.repository.NotificationPrefs
import org.meshtastic.core.repository.PacketRepository
import org.meshtastic.core.repository.RadioController
import org.meshtastic.core.repository.ServiceRepository
import org.meshtastic.core.repository.ServiceStateWriter
import org.meshtastic.core.repository.TracerouteResponseProvider
import org.meshtastic.core.service.DispatchingMeshNotificationManager
import org.meshtastic.core.service.InProcessMessageQueue
import org.meshtastic.core.service.ServiceRepositoryImpl
import org.meshtastic.core.service.UnreadBadgeSync
import org.meshtastic.web.WebBuildConfig
import org.meshtastic.web.platform.WebAppIconBadge
import org.meshtastic.web.platform.WebNotificationManager

/**
 * Web runtime wiring mirroring `DesktopRuntimeBindings`: the service repository, notifications and icon badge, queue
 * and HTTP.
 */
@Suppress("TooManyFunctions")
@ContributesTo(AppScope::class)
@BindingContainer
object WebRuntimeBindings {

    @Provides
    @SingleIn(AppScope::class)
    fun provideServiceRepositoryImpl(): ServiceRepositoryImpl = ServiceRepositoryImpl()

    @Provides fun provideServiceRepository(impl: ServiceRepositoryImpl): ServiceRepository = impl

    @Provides fun provideConnectionStateProvider(impl: ServiceRepositoryImpl): ConnectionStateProvider = impl

    @Provides fun provideTracerouteResponseProvider(impl: ServiceRepositoryImpl): TracerouteResponseProvider = impl

    @Provides fun provideNeighborInfoResponseProvider(impl: ServiceRepositoryImpl): NeighborInfoResponseProvider = impl

    @Provides fun provideServiceStateWriter(impl: ServiceRepositoryImpl): ServiceStateWriter = impl

    @Provides
    @SingleIn(AppScope::class)
    fun provideNotificationManager(
        prefs: NotificationPrefs,
        @Named(PROCESS_LIFECYCLE) processLifecycle: Lifecycle,
    ): NotificationManager = WebNotificationManager(prefs, processLifecycle.coroutineScope)

    @Provides
    @SingleIn(AppScope::class)
    fun provideMeshNotificationManager(notificationManager: NotificationManager): MeshNotificationManager =
        DispatchingMeshNotificationManager(notificationManager)

    @Provides @SingleIn(AppScope::class) fun provideAppIconBadge(): AppIconBadge = WebAppIconBadge()

    @Provides
    @SingleIn(AppScope::class)
    fun provideUnreadBadgeSync(packetRepository: PacketRepository, badge: AppIconBadge): UnreadBadgeSync =
        UnreadBadgeSync(packetRepository, badge)

    @Provides
    @SingleIn(AppScope::class)
    fun provideInProcessMessageQueue(
        packetRepository: PacketRepository,
        radioController: RadioController,
        dispatchers: CoroutineDispatchers,
    ): InProcessMessageQueue = InProcessMessageQueue(
        packetRepository = packetRepository,
        radioController = radioController,
        dispatchers = dispatchers,
    )

    @Provides fun provideMessageQueue(impl: InProcessMessageQueue): MessageQueue = impl

    @Provides fun provideMeshWorkerManager(impl: InProcessMessageQueue): MeshWorkerManager = impl

    @Provides
    @SingleIn(AppScope::class)
    fun provideApiService(httpClient: HttpClient): ApiService = ApiServiceImpl(httpClient)

    /** Ktor [HttpClient] on the browser's fetch. A browser sets its own User-Agent. */
    @Provides
    @SingleIn(AppScope::class)
    fun provideHttpClient(json: Json): HttpClient = HttpClient(Js) {
        installApiDefaults(json, userAgent = null, logRequests = WebBuildConfig.IS_DEBUG)
    }

    /** No bundled assets ship with a browser tab; repositories seed from the network instead. */
    @Provides
    @SingleIn(AppScope::class)
    fun provideBundledAssetReader(): BundledAssetReader = BundledAssetReader { null }
}
