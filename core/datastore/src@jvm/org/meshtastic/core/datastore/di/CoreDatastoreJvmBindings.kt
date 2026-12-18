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

import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.emptyPreferences
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import okio.Path
import okio.Path.Companion.toPath
import org.meshtastic.core.common.util.createOwnerOnlyDirectories
import org.meshtastic.core.common.util.desktopDataDir
import java.io.File

private const val DATASTORE_DIR = "datastore"

/** Desktop [ProtoStorePaths]: files under `<dataDir>/datastore`, created owner-only. */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class JvmProtoStorePaths(dataDir: File = File(desktopDataDir())) : ProtoStorePaths {
    private val dir = File(dataDir, DATASTORE_DIR)

    override fun pathFor(fileName: String): Path {
        createOwnerOnlyDirectories(dir)
        return File(dir, fileName).absolutePath.toPath()
    }
}

/** The desktop preferences store, `core_preferences.preferences_pb` under the data directory: an on-disk identity. */
@ContributesTo(AppScope::class)
@BindingContainer
object CoreDatastoreJvmBindings {
    @Provides
    @SingleIn(AppScope::class)
    fun provideCorePreferencesDataStore(scope: DataStoreScope): CorePreferencesDataStore {
        val dir = File(desktopDataDir(), DATASTORE_DIR)
        createOwnerOnlyDirectories(dir)
        return PreferenceDataStoreFactory.createWithPath(
            corruptionHandler = ReplaceFileCorruptionHandler(produceNewData = { emptyPreferences() }),
            scope = scope,
            produceFile = { File(dir, "core_preferences.preferences_pb").absolutePath.toPath() },
        )
            .asCorePreferencesDataStore()
    }
}
