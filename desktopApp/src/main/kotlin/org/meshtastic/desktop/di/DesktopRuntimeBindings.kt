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
package org.meshtastic.desktop.di

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import io.ktor.client.HttpClient
import io.ktor.client.engine.java.Java
import kotlinx.serialization.json.Json
import org.meshtastic.core.data.datasource.BundledAssetReader
import org.meshtastic.core.di.CoroutineDispatchers
import org.meshtastic.core.network.installApiDefaults
import org.meshtastic.core.network.service.ApiService
import org.meshtastic.core.network.service.ApiServiceImpl
import org.meshtastic.core.repository.ConnectionStateProvider
import org.meshtastic.core.repository.MeshNotificationManager
import org.meshtastic.core.repository.MeshWorkerManager
import org.meshtastic.core.repository.MessageQueue
import org.meshtastic.core.repository.NeighborInfoResponseProvider
import org.meshtastic.core.repository.NotificationManager
import org.meshtastic.core.repository.PacketRepository
import org.meshtastic.core.repository.RadioController
import org.meshtastic.core.repository.ServiceRepository
import org.meshtastic.core.repository.ServiceStateWriter
import org.meshtastic.core.repository.TracerouteResponseProvider
import org.meshtastic.core.service.DispatchingMeshNotificationManager
import org.meshtastic.core.service.InProcessMessageQueue
import org.meshtastic.core.service.ServiceRepositoryImpl
import org.meshtastic.desktop.DesktopBuildConfig
import org.meshtastic.desktop.notification.DesktopOS
import org.meshtastic.desktop.notification.LinuxNotificationSender
import org.meshtastic.desktop.notification.MacOSNotificationSender
import org.meshtastic.desktop.notification.NativeNotificationSender
import org.meshtastic.desktop.notification.WindowsNotificationSender

/**
 * Desktop runtime wiring: the radio stack, notifications and networking the JVM host owns.
 *
 * These replace bindings that exist only in Android source sets, so nothing here duplicates a contributed default.
 * `DesktopNotificationManager` binds `NotificationManager` through its own annotations.
 */
@Suppress("TooManyFunctions")
@ContributesTo(AppScope::class)
@BindingContainer
object DesktopRuntimeBindings {

    @Provides
    @SingleIn(AppScope::class)
    fun provideServiceRepositoryImpl(): ServiceRepositoryImpl = ServiceRepositoryImpl()

    @Provides fun provideServiceRepository(impl: ServiceRepositoryImpl): ServiceRepository = impl

    @Provides fun provideConnectionStateProvider(impl: ServiceRepositoryImpl): ConnectionStateProvider = impl

    @Provides fun provideTracerouteResponseProvider(impl: ServiceRepositoryImpl): TracerouteResponseProvider = impl

    @Provides fun provideNeighborInfoResponseProvider(impl: ServiceRepositoryImpl): NeighborInfoResponseProvider = impl

    @Provides fun provideServiceStateWriter(impl: ServiceRepositoryImpl): ServiceStateWriter = impl

    /**
     * Only the Linux sender holds a native handle; the others are stateless. `Main.kt` closes it explicitly during
     * shutdown, because annotations have no `onClose` equivalent.
     */
    @Provides
    @SingleIn(AppScope::class)
    fun provideNativeNotificationSender(): NativeNotificationSender = when (DesktopOS.current()) {
        DesktopOS.Linux -> LinuxNotificationSender()
        DesktopOS.MacOS -> MacOSNotificationSender()
        DesktopOS.Windows -> WindowsNotificationSender()
    }

    @Provides
    @SingleIn(AppScope::class)
    fun provideMeshNotificationManager(notificationManager: NotificationManager): MeshNotificationManager =
        DispatchingMeshNotificationManager(notificationManager = notificationManager)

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

    /** The real `ApiService` over its own disk-cached copy of the shared client below; see [withApiCache]. */
    @Provides
    @SingleIn(AppScope::class)
    fun provideApiService(httpClient: HttpClient): ApiService =
        ApiServiceImpl(httpClient.withApiCache(preparedHttpCacheDir()))

    /** Ktor [HttpClient] for JVM/Desktop, the equivalent of the Android app's OkHttp-backed client. */
    @Provides
    @SingleIn(AppScope::class)
    fun provideHttpClient(json: Json): HttpClient = HttpClient(Java) {
        engine {
            protocolVersion = java.net.http.HttpClient.Version.HTTP_2
            config { followRedirects(java.net.http.HttpClient.Redirect.NORMAL) }
        }
        installApiDefaults(
            json,
            userAgent = "Meshtastic-Desktop/${DesktopBuildConfig.VERSION_NAME}",
            logRequests = DesktopBuildConfig.IS_DEBUG,
        )
    }

    /** Desktop has no bundled Android assets; repositories seed from the network instead. */
    @Provides
    @SingleIn(AppScope::class)
    fun provideBundledAssetReader(): BundledAssetReader = BundledAssetReader { null }
}
