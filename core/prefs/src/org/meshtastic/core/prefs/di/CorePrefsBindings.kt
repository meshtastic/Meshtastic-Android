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
package org.meshtastic.core.prefs.di

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn

/** One singleton [PrefsStore][org.meshtastic.core.prefs.store.PrefsStore] per preference domain, on every platform. */
@Suppress("TooManyFunctions")
@ContributesTo(AppScope::class)
@BindingContainer
object CorePrefsBindings {
    @Provides
    @SingleIn(AppScope::class)
    fun provideAnalyticsDataStore(factory: PrefsStoreFactory): AnalyticsDataStore = factory.open(PrefsDomains.Analytics)

    @Provides
    @SingleIn(AppScope::class)
    fun provideHomoglyphEncodingDataStore(factory: PrefsStoreFactory): HomoglyphEncodingDataStore =
        factory.open(PrefsDomains.HomoglyphEncoding)

    @Provides
    @SingleIn(AppScope::class)
    fun provideAppDataStore(factory: PrefsStoreFactory): AppDataStore = factory.open(PrefsDomains.App)

    @Provides
    @SingleIn(AppScope::class)
    fun provideCustomEmojiDataStore(factory: PrefsStoreFactory): CustomEmojiDataStore =
        factory.open(PrefsDomains.CustomEmoji)

    @Provides
    @SingleIn(AppScope::class)
    fun provideMapDataStore(factory: PrefsStoreFactory): MapDataStore = factory.open(PrefsDomains.Map)

    @Provides
    @SingleIn(AppScope::class)
    fun provideMapConsentDataStore(factory: PrefsStoreFactory): MapConsentDataStore =
        factory.open(PrefsDomains.MapConsent)

    @Provides
    @SingleIn(AppScope::class)
    fun provideMapTileProviderDataStore(factory: PrefsStoreFactory): MapTileProviderDataStore =
        factory.open(PrefsDomains.MapTileProvider)

    @Provides
    @SingleIn(AppScope::class)
    fun provideMeshDataStore(factory: PrefsStoreFactory): MeshDataStore = factory.open(PrefsDomains.Mesh)

    @Provides
    @SingleIn(AppScope::class)
    fun provideRadioDataStore(factory: PrefsStoreFactory): RadioDataStore = factory.open(PrefsDomains.Radio)

    @Provides
    @SingleIn(AppScope::class)
    fun provideUiDataStore(factory: PrefsStoreFactory): UiDataStore = factory.open(PrefsDomains.Ui)

    @Provides
    @SingleIn(AppScope::class)
    fun provideMeshLogDataStore(factory: PrefsStoreFactory): MeshLogDataStore = factory.open(PrefsDomains.MeshLog)

    @Provides
    @SingleIn(AppScope::class)
    fun provideFilterDataStore(factory: PrefsStoreFactory): FilterDataStore = factory.open(PrefsDomains.Filter)
}
