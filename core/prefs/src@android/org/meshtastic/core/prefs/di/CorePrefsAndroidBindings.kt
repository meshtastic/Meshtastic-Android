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

import android.content.Context
import androidx.datastore.core.DataMigration
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.SharedPreferencesMigration
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.preferencesDataStoreFile
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import org.meshtastic.core.di.CoroutineDispatchers
import org.meshtastic.core.prefs.store.PrefsStore
import org.meshtastic.core.prefs.store.asPrefsStore
import java.io.File

/**
 * Metro binding container providing Android [PrefsStore] instances (each backed by a real [DataStore]) for each
 * preference domain.
 *
 * Each DataStore is a singleton backed by its own [CoroutineScope] using the injected [CoroutineDispatchers.io]
 * dispatcher, and includes a [SharedPreferencesMigration] to migrate legacy SharedPreferences data on first access.
 */
@Suppress("TooManyFunctions")
@ContributesTo(AppScope::class)
@BindingContainer
object CorePrefsAndroidBindings {

    @Provides
    @SingleIn(AppScope::class)
    fun provideAnalyticsDataStore(context: Context, dispatchers: CoroutineDispatchers): AnalyticsDataStore =
        createPreferencesDataStore(context, dispatchers, legacyName = "analytics-prefs", fileName = "analytics_ds")
            .asAnalyticsDataStore()

    @Provides
    @SingleIn(AppScope::class)
    fun provideHomoglyphEncodingDataStore(
        context: Context,
        dispatchers: CoroutineDispatchers,
    ): HomoglyphEncodingDataStore = createPreferencesDataStore(
        context,
        dispatchers,
        legacyName = "homoglyph-encoding-prefs",
        fileName = "homoglyph_encoding_ds",
    )
        .asHomoglyphEncodingDataStore()

    @Provides
    @SingleIn(AppScope::class)
    fun provideAppDataStore(context: Context, dispatchers: CoroutineDispatchers): AppDataStore =
        createPreferencesDataStore(context, dispatchers, legacyName = "prefs", fileName = "app_ds").asAppDataStore()

    @Provides
    @SingleIn(AppScope::class)
    fun provideCustomEmojiDataStore(context: Context, dispatchers: CoroutineDispatchers): CustomEmojiDataStore =
        createPreferencesDataStore(
            context,
            dispatchers,
            legacyName = "org.geeksville.emoji.prefs",
            fileName = "custom_emoji_ds",
        )
            .asCustomEmojiDataStore()

    @Provides
    @SingleIn(AppScope::class)
    fun provideMapDataStore(context: Context, dispatchers: CoroutineDispatchers): MapDataStore =
        createPreferencesDataStore(context, dispatchers, legacyName = "map_prefs", fileName = "map_ds").asMapDataStore()

    @Provides
    @SingleIn(AppScope::class)
    fun provideMapConsentDataStore(context: Context, dispatchers: CoroutineDispatchers): MapConsentDataStore =
        createPreferencesDataStore(
            context,
            dispatchers,
            legacyName = "map_consent_preferences",
            fileName = "map_consent_ds",
        )
            .asMapConsentDataStore()

    @Provides
    @SingleIn(AppScope::class)
    fun provideMapTileProviderDataStore(context: Context, dispatchers: CoroutineDispatchers): MapTileProviderDataStore =
        createPreferencesDataStore(
            context,
            dispatchers,
            legacyName = "map_tile_provider_prefs",
            fileName = "map_tile_provider_ds",
        )
            .asMapTileProviderDataStore()

    @Provides
    @SingleIn(AppScope::class)
    fun provideMeshDataStore(context: Context, dispatchers: CoroutineDispatchers): MeshDataStore =
        createPreferencesDataStore(context, dispatchers, legacyName = "mesh-prefs", fileName = "mesh_ds")
            .asMeshDataStore()

    @Provides
    @SingleIn(AppScope::class)
    fun provideRadioDataStore(context: Context, dispatchers: CoroutineDispatchers): RadioDataStore =
        createPreferencesDataStore(context, dispatchers, legacyName = "radio-prefs", fileName = "radio_ds")
            .asRadioDataStore()

    @Provides
    @SingleIn(AppScope::class)
    fun provideUiDataStore(context: Context, dispatchers: CoroutineDispatchers): UiDataStore =
        createPreferencesDataStore(context, dispatchers, legacyName = "ui-prefs", fileName = "ui_ds").asUiDataStore()

    @Provides
    @SingleIn(AppScope::class)
    fun provideMeshLogDataStore(context: Context, dispatchers: CoroutineDispatchers): MeshLogDataStore =
        createPreferencesDataStore(context, dispatchers, legacyName = "meshlog-prefs", fileName = "meshlog_ds")
            .asMeshLogDataStore()

    @Provides
    @SingleIn(AppScope::class)
    fun provideFilterDataStore(context: Context, dispatchers: CoroutineDispatchers): FilterDataStore =
        createPreferencesDataStore(context, dispatchers, legacyName = "filter-prefs", fileName = "filter_ds")
            .asFilterDataStore()
}

/**
 * [legacyName] is the SharedPreferences file this domain migrates from, [fileName] the DataStore file it lives in now.
 * Both are on-disk identities — changing either orphans existing user data.
 *
 * Returns [PrefsStore] (not the underlying `DataStore<Preferences>` directly) so every `provideXDataStore()` call site
 * above can keep calling `.asXDataStore()` unchanged — `asPrefsStore()` is the one line doing the adaptation.
 */
fun createPreferencesDataStore(
    context: Context,
    dispatchers: CoroutineDispatchers,
    legacyName: String,
    fileName: String,
): PrefsStore = createRawPreferencesDataStore(context, dispatchers, legacyName, fileName).asPrefsStore()

/**
 * The `DataStore<Preferences>` [createPreferencesDataStore] adapts, for an Android-only store that reads it directly.
 */
fun createRawPreferencesDataStore(
    context: Context,
    dispatchers: CoroutineDispatchers,
    legacyName: String,
    fileName: String,
): DataStore<Preferences> = createCorruptionSafeDataStore(
    dispatchers = dispatchers,
    migrations = listOf(SharedPreferencesMigration(context, legacyName)),
    produceFile = { context.preferencesDataStoreFile(fileName) },
)

internal fun createCorruptionSafeDataStore(
    dispatchers: CoroutineDispatchers,
    migrations: List<DataMigration<Preferences>>,
    produceFile: () -> File,
): DataStore<Preferences> = PreferenceDataStoreFactory.create(
    corruptionHandler = ReplaceFileCorruptionHandler(produceNewData = { emptyPreferences() }),
    migrations = migrations,
    scope = CoroutineScope(dispatchers.io + SupervisorJob()),
    produceFile = produceFile,
)
