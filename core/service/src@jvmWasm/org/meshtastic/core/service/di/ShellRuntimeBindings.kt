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
package org.meshtastic.core.service.di

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.Binds
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import org.meshtastic.core.di.CoroutineDispatchers
import org.meshtastic.core.repository.AppWidgetUpdater
import org.meshtastic.core.repository.ConnectionStateProvider
import org.meshtastic.core.repository.MagneticFieldProvider
import org.meshtastic.core.repository.MeshNotificationManager
import org.meshtastic.core.repository.MeshWorkerManager
import org.meshtastic.core.repository.MessageQueue
import org.meshtastic.core.repository.NeighborInfoResponseProvider
import org.meshtastic.core.repository.NoopAppWidgetUpdater
import org.meshtastic.core.repository.NoopMagneticFieldProvider
import org.meshtastic.core.repository.NoopPlatformAnalytics
import org.meshtastic.core.repository.NoopReverseGeocoder
import org.meshtastic.core.repository.NotificationManager
import org.meshtastic.core.repository.PacketRepository
import org.meshtastic.core.repository.PlatformAnalytics
import org.meshtastic.core.repository.RadioController
import org.meshtastic.core.repository.ReverseGeocoder
import org.meshtastic.core.repository.ServiceRepository
import org.meshtastic.core.repository.ServiceStateWriter
import org.meshtastic.core.repository.TracerouteResponseProvider
import org.meshtastic.core.service.DeviceAddressChangeHook
import org.meshtastic.core.service.DispatchingMeshNotificationManager
import org.meshtastic.core.service.InProcessMessageQueue
import org.meshtastic.core.service.LocalNetworkAccess
import org.meshtastic.core.service.NoopDeviceAddressChangeHook
import org.meshtastic.core.service.NoopLocalNetworkAccess
import org.meshtastic.core.service.ServiceRepositoryImpl

/**
 * The in-process service stack the desktop and web hosts share: service state, the message queue and notification
 * dispatch. Android binds WorkManager and foreground-service implementations of these instead, so this source set
 * (`jvmWasm`) never compiles into it.
 */
@ContributesTo(AppScope::class)
@BindingContainer
object ShellRuntimeBindings {

    @Provides
    @SingleIn(AppScope::class)
    fun provideServiceRepositoryImpl(): ServiceRepositoryImpl = ServiceRepositoryImpl()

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
}

@ContributesTo(AppScope::class)
@BindingContainer
interface ShellRuntimeBinds {
    @Binds val ServiceRepositoryImpl.bindServiceRepository: ServiceRepository

    @Binds val ServiceRepositoryImpl.bindConnectionStateProvider: ConnectionStateProvider

    @Binds val ServiceRepositoryImpl.bindTracerouteResponseProvider: TracerouteResponseProvider

    @Binds val ServiceRepositoryImpl.bindNeighborInfoResponseProvider: NeighborInfoResponseProvider

    @Binds val ServiceRepositoryImpl.bindServiceStateWriter: ServiceStateWriter

    @Binds val InProcessMessageQueue.bindMessageQueue: MessageQueue

    @Binds val InProcessMessageQueue.bindMeshWorkerManager: MeshWorkerManager
}

/** No-op stand-ins for Android-only capabilities (widgets, analytics, magnetic declination, geocoding, hooks). */
@Suppress("TooManyFunctions")
@ContributesTo(AppScope::class)
@BindingContainer
object ShellStubBindings {

    @Provides
    @SingleIn(AppScope::class)
    fun providePlatformAnalytics(): PlatformAnalytics = NoopPlatformAnalytics()

    @Provides
    @SingleIn(AppScope::class)
    fun provideAppWidgetUpdater(): AppWidgetUpdater = NoopAppWidgetUpdater()

    @Provides
    @SingleIn(AppScope::class)
    fun provideMagneticFieldProvider(): MagneticFieldProvider = NoopMagneticFieldProvider()

    @Provides
    @SingleIn(AppScope::class)
    fun provideDeviceAddressChangeHook(): DeviceAddressChangeHook = NoopDeviceAddressChangeHook()

    @Provides
    @SingleIn(AppScope::class)
    fun provideLocalNetworkAccess(): LocalNetworkAccess = NoopLocalNetworkAccess()

    @Provides
    @SingleIn(AppScope::class)
    fun provideReverseGeocoder(): ReverseGeocoder = NoopReverseGeocoder()
}
