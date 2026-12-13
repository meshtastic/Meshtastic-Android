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
package org.meshtastic.desktop.data

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import okio.FileSystem
import org.meshtastic.core.datastore.di.asCorePreferencesDataStore
import org.meshtastic.core.di.CoroutineDispatchers
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.uuid.Uuid

class DesktopPreferencesDataSourceTest {
    private val tmpDir = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "desktopPrefsTest-${Uuid.random()}"

    @AfterTest
    fun tearDown() {
        FileSystem.SYSTEM.deleteRecursively(tmpDir)
    }

    @Test
    fun `saved window bounds come back instead of the defaults`() = runTest {
        FileSystem.SYSTEM.createDirectories(tmpDir)
        val dataStore =
            PreferenceDataStoreFactory.createWithPath(
                scope = backgroundScope,
                produceFile = { tmpDir / "core_preferences.preferences_pb" },
            )
        dataStore.edit { prefs ->
            prefs[DesktopPreferencesDataSource.WINDOW_WIDTH] = 900f
            prefs[DesktopPreferencesDataSource.WINDOW_HEIGHT] = 650f
            prefs[DesktopPreferencesDataSource.WINDOW_X] = 50f
            prefs[DesktopPreferencesDataSource.WINDOW_Y] = 40f
        }
        // Dispatchers.IO in the app: the source's own coroutines run later, not inline.
        val io = StandardTestDispatcher(testScheduler)
        val source =
            DesktopPreferencesDataSource(
                dataStore.asCorePreferencesDataStore(),
                CoroutineDispatchers(io = io, main = io, default = io),
            )

        assertEquals(DesktopPreferencesDataSource.WindowBounds(900f, 650f, 50f, 40f), source.savedWindowBounds())
    }
}
