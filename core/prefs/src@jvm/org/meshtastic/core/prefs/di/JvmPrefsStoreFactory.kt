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

import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.emptyPreferences
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import okio.Path.Companion.toPath
import org.meshtastic.core.common.util.createOwnerOnlyDirectories
import org.meshtastic.core.common.util.desktopDataDir
import org.meshtastic.core.common.util.ioDispatcher
import org.meshtastic.core.prefs.store.PrefsStore
import org.meshtastic.core.prefs.store.asPrefsStore
import java.io.File

/** Desktop [PrefsStoreFactory]: one `<desktop>.preferences_pb` file per domain under `<dataDir>/datastore`. */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class JvmPrefsStoreFactory(dataDir: File = File(desktopDataDir())) : PrefsStoreFactory {
    private val dir = File(dataDir, "datastore")

    private val scope = CoroutineScope(ioDispatcher + SupervisorJob())

    override fun create(names: PrefsNames): PrefsStore {
        createOwnerOnlyDirectories(dir)
        return PreferenceDataStoreFactory.createWithPath(
            corruptionHandler = ReplaceFileCorruptionHandler(produceNewData = { emptyPreferences() }),
            scope = scope,
            produceFile = { File(dir, "${names.desktop}.preferences_pb").absolutePath.toPath() },
        )
            .asPrefsStore()
    }
}
