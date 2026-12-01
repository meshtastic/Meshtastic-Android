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

import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import okio.Path.Companion.toPath
import org.meshtastic.core.database.createOwnerOnlyDirectories
import org.meshtastic.core.database.desktopDataDir
import org.meshtastic.core.datastore.di.CorePreferencesDataStore
import org.meshtastic.core.datastore.di.DataStoreScope
import org.meshtastic.core.datastore.di.asCorePreferencesDataStore
import org.meshtastic.core.prefs.di.AnalyticsDataStore
import org.meshtastic.core.prefs.di.AppDataStore
import org.meshtastic.core.prefs.di.CustomEmojiDataStore
import org.meshtastic.core.prefs.di.FilterDataStore
import org.meshtastic.core.prefs.di.HomoglyphEncodingDataStore
import org.meshtastic.core.prefs.di.MapConsentDataStore
import org.meshtastic.core.prefs.di.MapDataStore
import org.meshtastic.core.prefs.di.MapTileProviderDataStore
import org.meshtastic.core.prefs.di.MeshDataStore
import org.meshtastic.core.prefs.di.MeshLogDataStore
import org.meshtastic.core.prefs.di.RadioDataStore
import org.meshtastic.core.prefs.di.UiDataStore
import org.meshtastic.core.prefs.di.asAnalyticsDataStore
import org.meshtastic.core.prefs.di.asAppDataStore
import org.meshtastic.core.prefs.di.asCustomEmojiDataStore
import org.meshtastic.core.prefs.di.asFilterDataStore
import org.meshtastic.core.prefs.di.asHomoglyphEncodingDataStore
import org.meshtastic.core.prefs.di.asMapConsentDataStore
import org.meshtastic.core.prefs.di.asMapDataStore
import org.meshtastic.core.prefs.di.asMapTileProviderDataStore
import org.meshtastic.core.prefs.di.asMeshDataStore
import org.meshtastic.core.prefs.di.asMeshLogDataStore
import org.meshtastic.core.prefs.di.asRadioDataStore
import org.meshtastic.core.prefs.di.asUiDataStore
import org.meshtastic.core.prefs.store.asPrefsStore
import java.io.File

/** Typed preference-datastore singletons for each preference domain, one file each under the data directory. */
@Suppress("TooManyFunctions")
@ContributesTo(AppScope::class)
@BindingContainer
object DesktopPreferencesDataStoreBindings {

    @Provides
    @SingleIn(AppScope::class)
    fun provideAnalyticsDataStore(scope: DataStoreScope): AnalyticsDataStore =
        prefsStore("analytics", scope).asPrefsStore().asAnalyticsDataStore()

    @Provides
    @SingleIn(AppScope::class)
    fun provideHomoglyphEncodingDataStore(scope: DataStoreScope): HomoglyphEncodingDataStore =
        prefsStore("homoglyph_encoding", scope).asPrefsStore().asHomoglyphEncodingDataStore()

    @Provides
    @SingleIn(AppScope::class)
    fun provideAppDataStore(scope: DataStoreScope): AppDataStore =
        prefsStore("app", scope).asPrefsStore().asAppDataStore()

    @Provides
    @SingleIn(AppScope::class)
    fun provideCustomEmojiDataStore(scope: DataStoreScope): CustomEmojiDataStore =
        prefsStore("custom_emoji", scope).asPrefsStore().asCustomEmojiDataStore()

    @Provides
    @SingleIn(AppScope::class)
    fun provideMapDataStore(scope: DataStoreScope): MapDataStore =
        prefsStore("map", scope).asPrefsStore().asMapDataStore()

    @Provides
    @SingleIn(AppScope::class)
    fun provideMapConsentDataStore(scope: DataStoreScope): MapConsentDataStore =
        prefsStore("map_consent", scope).asPrefsStore().asMapConsentDataStore()

    @Provides
    @SingleIn(AppScope::class)
    fun provideMapTileProviderDataStore(scope: DataStoreScope): MapTileProviderDataStore =
        prefsStore("map_tile_provider", scope).asPrefsStore().asMapTileProviderDataStore()

    @Provides
    @SingleIn(AppScope::class)
    fun provideMeshDataStore(scope: DataStoreScope): MeshDataStore =
        prefsStore("mesh", scope).asPrefsStore().asMeshDataStore()

    @Provides
    @SingleIn(AppScope::class)
    fun provideRadioDataStore(scope: DataStoreScope): RadioDataStore =
        prefsStore("radio", scope).asPrefsStore().asRadioDataStore()

    @Provides
    @SingleIn(AppScope::class)
    fun provideUiDataStore(scope: DataStoreScope): UiDataStore = prefsStore("ui", scope).asPrefsStore().asUiDataStore()

    @Provides
    @SingleIn(AppScope::class)
    fun provideMeshLogDataStore(scope: DataStoreScope): MeshLogDataStore =
        prefsStore("meshlog", scope).asPrefsStore().asMeshLogDataStore()

    @Provides
    @SingleIn(AppScope::class)
    fun provideFilterDataStore(scope: DataStoreScope): FilterDataStore =
        prefsStore("filter", scope).asPrefsStore().asFilterDataStore()

    @Provides
    @SingleIn(AppScope::class)
    fun provideCorePreferencesDataStore(scope: DataStoreScope): CorePreferencesDataStore =
        prefsStore("core_preferences", scope).asCorePreferencesDataStore()
}

/** [name] is an on-disk identity — changing it orphans existing user data. */
private fun prefsStore(name: String, scope: DataStoreScope): DataStore<Preferences> {
    val dir = desktopDataDir() + "/datastore"
    createOwnerOnlyDirectories(File(dir))
    return PreferenceDataStoreFactory.createWithPath(
        corruptionHandler = ReplaceFileCorruptionHandler(produceNewData = { emptyPreferences() }),
        scope = scope,
        produceFile = { "$dir/$name.preferences_pb".toPath() },
    )
}
