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
import dev.zacsweers.metro.Binds
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Named
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import org.meshtastic.core.common.di.PROCESS_LIFECYCLE
import org.meshtastic.core.common.util.LocaleChangeNotifier
import org.meshtastic.core.database.DatabaseBackupOperations
import org.meshtastic.core.database.DatabaseProvider
import org.meshtastic.core.database.WebDatabaseBackupService
import org.meshtastic.core.network.repository.SerialDevicePresence
import org.meshtastic.core.network.repository.ServiceDiscovery
import org.meshtastic.core.network.repository.WebSerialDevicePresence
import org.meshtastic.core.network.serial.WebSerialPortRegistry
import org.meshtastic.core.repository.AppWidgetUpdater
import org.meshtastic.core.repository.FileService
import org.meshtastic.core.repository.LocationRepository
import org.meshtastic.core.repository.LocationService
import org.meshtastic.core.repository.LockdownPassphraseStore
import org.meshtastic.core.repository.MagneticFieldProvider
import org.meshtastic.core.repository.MeshLocationManager
import org.meshtastic.core.repository.NoopAppWidgetUpdater
import org.meshtastic.core.repository.NoopMagneticFieldProvider
import org.meshtastic.core.repository.NoopPlatformAnalytics
import org.meshtastic.core.repository.NoopReverseGeocoder
import org.meshtastic.core.repository.PhoneLocationProvider
import org.meshtastic.core.repository.PlatformAnalytics
import org.meshtastic.core.repository.ReverseGeocoder
import org.meshtastic.core.repository.SecurityKeyBackupStore
import org.meshtastic.core.service.DeviceAddressChangeHook
import org.meshtastic.core.service.LastBleNodeRecorder
import org.meshtastic.core.service.LocalNetworkAccess
import org.meshtastic.core.service.NoopDeviceAddressChangeHook
import org.meshtastic.core.service.NoopLocalNetworkAccess
import org.meshtastic.feature.discovery.ai.AlgorithmicSummaryProvider
import org.meshtastic.feature.discovery.ai.DiscoverySummaryAiProvider
import org.meshtastic.feature.docs.ai.AIDocAssistant
import org.meshtastic.feature.docs.ai.KeywordFallbackAssistant
import org.meshtastic.feature.docs.translation.DocTranslationService
import org.meshtastic.feature.docs.translation.NoOpDocTranslator
import org.meshtastic.feature.map.hud.CameraPoseProvider
import org.meshtastic.feature.map.hud.PhonePressureProvider
import org.meshtastic.feature.messaging.translation.MessageTranslationService
import org.meshtastic.feature.messaging.translation.NoOpMessageTranslator
import org.meshtastic.feature.node.compass.CompassHeadingProvider
import org.meshtastic.web.platform.WebCompassHeadingProvider
import org.meshtastic.web.platform.WebFileService
import org.meshtastic.web.platform.WebLocationRepository
import org.meshtastic.web.platform.WebLocationService
import org.meshtastic.web.platform.WebMeshLocationManager
import org.meshtastic.web.platform.WebPhoneLocationProvider
import org.meshtastic.web.stub.NoopCameraPoseProvider
import org.meshtastic.web.stub.NoopLocaleChangeNotifier
import org.meshtastic.web.stub.NoopLockdownPassphraseStore
import org.meshtastic.web.stub.NoopPhonePressureProvider
import org.meshtastic.web.stub.NoopSecurityKeyBackupStore
import org.meshtastic.web.stub.NoopServiceDiscovery

/**
 * Platform bindings: browser-backed ones (Geolocation, compass, file pickers, Web Serial hot-plug, database backup) and
 * stubs for what a browser lacks: WorkManager, widgets, declination, mDNS and keystores.
 */
@Suppress("TooManyFunctions")
@ContributesTo(AppScope::class)
@BindingContainer
object WebStubsBindings {

    @Provides
    @SingleIn(AppScope::class)
    fun providePlatformAnalytics(): PlatformAnalytics = NoopPlatformAnalytics()

    @Provides
    @SingleIn(AppScope::class)
    fun provideAppWidgetUpdater(): AppWidgetUpdater = NoopAppWidgetUpdater()

    @Provides
    @SingleIn(AppScope::class)
    fun provideMeshLocationManager(locationRepository: LocationRepository): MeshLocationManager =
        WebMeshLocationManager(locationRepository)

    @Provides
    @SingleIn(AppScope::class)
    fun provideLocationRepository(): LocationRepository = WebLocationRepository()

    @Provides
    @SingleIn(AppScope::class)
    fun provideLocationService(): LocationService = WebLocationService()

    @Provides
    @SingleIn(AppScope::class)
    fun provideCompassHeadingProvider(): CompassHeadingProvider = WebCompassHeadingProvider()

    @Provides
    @SingleIn(AppScope::class)
    fun providePhoneLocationProvider(): PhoneLocationProvider = WebPhoneLocationProvider()

    @Provides
    @SingleIn(AppScope::class)
    fun provideMagneticFieldProvider(): MagneticFieldProvider = NoopMagneticFieldProvider()

    @Provides
    @SingleIn(AppScope::class)
    fun provideCameraPoseProvider(): CameraPoseProvider = NoopCameraPoseProvider()

    @Provides
    @SingleIn(AppScope::class)
    fun providePhonePressureProvider(): PhonePressureProvider = NoopPhonePressureProvider()

    @Provides
    @SingleIn(AppScope::class)
    fun provideServiceDiscovery(): ServiceDiscovery = NoopServiceDiscovery()

    @Provides
    @SingleIn(AppScope::class)
    fun provideSerialDevicePresence(
        registry: WebSerialPortRegistry,
        @Named(PROCESS_LIFECYCLE) processLifecycle: Lifecycle,
    ): SerialDevicePresence = WebSerialDevicePresence(registry, processLifecycle.coroutineScope)

    @Provides
    @SingleIn(AppScope::class)
    fun provideSecurityKeyBackupStore(): SecurityKeyBackupStore = NoopSecurityKeyBackupStore()

    @Provides
    @SingleIn(AppScope::class)
    fun provideLockdownPassphraseStore(): LockdownPassphraseStore = NoopLockdownPassphraseStore()

    @Provides
    @SingleIn(AppScope::class)
    fun provideFileService(): FileService = WebFileService()

    @Provides
    @SingleIn(AppScope::class)
    fun provideLocalNetworkAccess(): LocalNetworkAccess = NoopLocalNetworkAccess()

    /** The stranded-bootloader recovery it feeds keeps its state in DataStore, which web lacks. */
    @Provides
    @SingleIn(AppScope::class)
    fun provideLastBleNodeRecorder(): LastBleNodeRecorder = LastBleNodeRecorder {}

    @Provides
    @SingleIn(AppScope::class)
    fun provideLocaleChangeNotifier(): LocaleChangeNotifier = NoopLocaleChangeNotifier()

    @Provides
    @SingleIn(AppScope::class)
    fun provideDeviceAddressChangeHook(): DeviceAddressChangeHook = NoopDeviceAddressChangeHook()

    @Provides
    @SingleIn(AppScope::class)
    fun provideReverseGeocoder(): ReverseGeocoder = NoopReverseGeocoder()

    @Provides
    @SingleIn(AppScope::class)
    fun provideDatabaseBackupOperations(provider: DatabaseProvider): DatabaseBackupOperations =
        WebDatabaseBackupService(provider)

    @Provides
    @SingleIn(AppScope::class)
    fun provideMessageTranslationService(): MessageTranslationService = NoOpMessageTranslator()

    @Provides
    @SingleIn(AppScope::class)
    fun provideDocTranslationService(): DocTranslationService = NoOpDocTranslator()
}

/** No on-device model in a browser: Chirpy answers from keyword search, and docs show untranslated. */
@ContributesTo(AppScope::class)
@BindingContainer
interface WebAiBinds {
    @Binds val KeywordFallbackAssistant.bindAiDocAssistant: AIDocAssistant

    @Binds val AlgorithmicSummaryProvider.bindDiscoverySummaryAiProvider: DiscoverySummaryAiProvider
}
