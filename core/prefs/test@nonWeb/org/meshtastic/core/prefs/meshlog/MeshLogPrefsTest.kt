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
import org.meshtastic.core.common.util.nowMillis
import org.meshtastic.core.di.CoroutineDispatchers
import org.meshtastic.core.prefs.di.asMeshLogDataStore
import org.meshtastic.core.prefs.store.PrefsStore
import org.meshtastic.core.prefs.store.asPrefsStore
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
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

    private fun withPrefs(block: suspend (PrefsStore, MeshLogPrefsImpl) -> Unit) = testScope.runTest {
        FileSystem.SYSTEM.createDirectories(tmpDir)
        val store =
            PreferenceDataStoreFactory.createWithPath(scope = testScope.backgroundScope) {
                tmpDir / "test.preferences_pb"
            }
                .asPrefsStore()
        block(store, MeshLogPrefsImpl(store.asMeshLogDataStore(), dispatchers))
    }

    private suspend fun MeshLogPrefsImpl.unfinishedClear() = awaitCleanupPolicy().unfinishedClearUpTo

    @Test
    fun `finishing a clear leaves the one requested after it unfinished even with the clock set back`() =
        withPrefs { store, prefs ->
            val fromFastClock = nowMillis + 1.hours.inWholeMilliseconds
            store.edit { it[MeshLogPrefsImpl.KEY_CLEAR_UP_TO_PREF] = fromFastClock }

            prefs.setLoggingEnabled(false)
            prefs.setClearFinished(fromFastClock)
            val newer = assertNotNull(prefs.unfinishedClear())
            assertTrue(newer > fromFastClock, "the later request reaches everything the earlier one did")
            prefs.setClearFinished(newer)

            assertNull(prefs.unfinishedClear())
        }

    @Test
    fun `a clear a pre-release left unfinished stays unfinished when logging is turned on`() =
        withPrefs { store, prefs ->
            store.edit {
                it[MeshLogPrefsImpl.KEY_LOGGING_ENABLED_PREF] = false
                it[MeshLogPrefsImpl.KEY_CLEAR_UNFINISHED_PREF] = true
            }
            assertNotNull(prefs.unfinishedClear())

            prefs.setLoggingEnabled(true)
            val upTo = assertNotNull(prefs.unfinishedClear())
            while (nowMillis <= upTo) Unit
            assertEquals(upTo, prefs.unfinishedClear(), "packets logged from now on are not part of that clear")
            prefs.setClearFinished(upTo)

            assertNull(prefs.unfinishedClear())
        }
}
