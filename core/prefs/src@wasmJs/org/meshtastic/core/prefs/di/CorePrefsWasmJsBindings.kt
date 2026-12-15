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
import org.meshtastic.core.prefs.store.LocalStoragePrefsStore

/**
 * Metro binding container providing wasmJs [org.meshtastic.core.prefs.store.PrefsStore] instances for each preference
 * domain, backed by the browser's `localStorage`. Mirrors `CorePrefsAndroidBindings`/desktopApp's platform bindings -
 * one singleton store per domain, same `_ds`-suffixed names - minus the `SharedPreferencesMigration` (nothing to
 * migrate from on web) and the `CoroutineScope`/dispatcher plumbing (localStorage reads and writes are synchronous).
 */
@Suppress("TooManyFunctions")
@ContributesTo(AppScope::class)
@BindingContainer
object CorePrefsWasmJsBindings {
    @Provides
    @SingleIn(AppScope::class)
    fun provideAnalyticsDataStore(): AnalyticsDataStore = LocalStoragePrefsStore("analytics_ds").asAnalyticsDataStore()

    @Provides
    @SingleIn(AppScope::class)
    fun provideHomoglyphEncodingDataStore(): HomoglyphEncodingDataStore =
        LocalStoragePrefsStore("homoglyph_encoding_ds").asHomoglyphEncodingDataStore()

    @Provides
    @SingleIn(AppScope::class)
    fun provideAppDataStore(): AppDataStore = LocalStoragePrefsStore("app_ds").asAppDataStore()

    @Provides
    @SingleIn(AppScope::class)
    fun provideCustomEmojiDataStore(): CustomEmojiDataStore =
        LocalStoragePrefsStore("custom_emoji_ds").asCustomEmojiDataStore()

    @Provides
    @SingleIn(AppScope::class)
    fun provideMapDataStore(): MapDataStore = LocalStoragePrefsStore("map_ds").asMapDataStore()

    @Provides
    @SingleIn(AppScope::class)
    fun provideMapConsentDataStore(): MapConsentDataStore =
        LocalStoragePrefsStore("map_consent_ds").asMapConsentDataStore()

    @Provides
    @SingleIn(AppScope::class)
    fun provideMapTileProviderDataStore(): MapTileProviderDataStore =
        LocalStoragePrefsStore("map_tile_provider_ds").asMapTileProviderDataStore()

    @Provides
    @SingleIn(AppScope::class)
    fun provideMeshDataStore(): MeshDataStore = LocalStoragePrefsStore("mesh_ds").asMeshDataStore()

    @Provides
    @SingleIn(AppScope::class)
    fun provideRadioDataStore(): RadioDataStore = LocalStoragePrefsStore("radio_ds").asRadioDataStore()

    @Provides
    @SingleIn(AppScope::class)
    fun provideUiDataStore(): UiDataStore = LocalStoragePrefsStore("ui_ds").asUiDataStore()

    @Provides
    @SingleIn(AppScope::class)
    fun provideMeshLogDataStore(): MeshLogDataStore = LocalStoragePrefsStore("meshlog_ds").asMeshLogDataStore()

    @Provides
    @SingleIn(AppScope::class)
    fun provideFilterDataStore(): FilterDataStore = LocalStoragePrefsStore("filter_ds").asFilterDataStore()
}
