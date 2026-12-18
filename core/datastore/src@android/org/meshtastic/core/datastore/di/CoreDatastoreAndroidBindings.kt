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
package org.meshtastic.core.datastore.di

import android.content.Context
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.dataStoreFile
import androidx.datastore.preferences.SharedPreferencesMigration
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.preferencesDataStoreFile
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import okio.Path
import okio.Path.Companion.toOkioPath

private const val USER_PREFERENCES_NAME = "user_preferences"

@ContributesTo(AppScope::class)
@BindingContainer
object CoreDatastoreAndroidBindings {
    @Provides
    @SingleIn(AppScope::class)
    fun providePreferencesDataStore(context: Context, scope: DataStoreScope): CorePreferencesDataStore =
        PreferenceDataStoreFactory.create(
            corruptionHandler = ReplaceFileCorruptionHandler(produceNewData = { emptyPreferences() }),
            migrations =
            listOf(
                SharedPreferencesMigration(context = context, sharedPreferencesName = USER_PREFERENCES_NAME),
            ),
            scope = scope,
            produceFile = { context.preferencesDataStoreFile(USER_PREFERENCES_NAME) },
        )
            .asCorePreferencesDataStore()
}

/** Android [ProtoStorePaths]: the app's `files/datastore` directory. */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class AndroidProtoStorePaths(private val context: Context) : ProtoStorePaths {
    override fun pathFor(fileName: String): Path = context.dataStoreFile(fileName).toOkioPath()
}
