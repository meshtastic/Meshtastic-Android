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
package org.meshtastic.core.prefs.meshlog

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import okio.FileSystem
import org.meshtastic.core.di.CoroutineDispatchers
import org.meshtastic.core.prefs.di.asMeshLogDataStore
import org.meshtastic.core.prefs.store.asPrefsStore
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.uuid.Uuid

class MeshLogPrefsTest {
    private val tmpDir = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "meshLogPrefsTest-${Uuid.random()}"
    private val testDispatcher = UnconfinedTestDispatcher()
    private val testScope = TestScope(testDispatcher)
    private val dispatchers = CoroutineDispatchers(testDispatcher, testDispatcher, testDispatcher)

    @AfterTest
    fun tearDown() {
        FileSystem.SYSTEM.deleteRecursively(tmpDir)
    }

    @Test
    fun `turning logging off stores an unfinished clear until it finishes or logging is on again`() =
        testScope.runTest {
            FileSystem.SYSTEM.createDirectories(tmpDir)
            val store =
                PreferenceDataStoreFactory.createWithPath(scope = testScope.backgroundScope) {
                    tmpDir / "test.preferences_pb"
                }
            val prefs = MeshLogPrefsImpl(store.asPrefsStore().asMeshLogDataStore(), dispatchers)
            suspend fun isUnfinished() = prefs.awaitCleanupPolicy().isClearUnfinished
            val seen = mutableListOf(isUnfinished())

            prefs.setLoggingEnabled(false)
            seen += isUnfinished()
            prefs.setClearFinished()
            seen += isUnfinished()
            prefs.setLoggingEnabled(false)
            prefs.setLoggingEnabled(true)
            seen += isUnfinished()

            assertEquals(listOf(false, true, false, false), seen)
        }
}
