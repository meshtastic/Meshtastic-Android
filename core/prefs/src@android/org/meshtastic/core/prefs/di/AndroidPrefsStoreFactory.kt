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
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import org.meshtastic.core.di.CoroutineDispatchers
import org.meshtastic.core.prefs.store.PrefsStore
import org.meshtastic.core.prefs.store.asPrefsStore
import java.io.File

/**
 * Android [PrefsStoreFactory]: each domain is a singleton [DataStore] on its own [CoroutineScope] using the injected
 * [CoroutineDispatchers.io] dispatcher, with a [SharedPreferencesMigration] from the domain's legacy SharedPreferences
 * file on first access.
 */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class AndroidPrefsStoreFactory(private val context: Context, private val dispatchers: CoroutineDispatchers) :
    PrefsStoreFactory {
    override fun create(names: PrefsNames): PrefsStore =
        createPreferencesDataStore(context, dispatchers, legacyName = names.androidLegacy, fileName = names.androidFile)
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
