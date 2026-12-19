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
package org.meshtastic.core.prefs.map

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import okio.FileSystem
import okio.Path
import org.meshtastic.core.common.di.ApplicationCoroutineScope
import org.meshtastic.core.prefs.di.MapDataStore
import org.meshtastic.core.prefs.di.asMapDataStore
import org.meshtastic.core.prefs.store.asPrefsStore
import org.meshtastic.core.repository.SpatialAnchorRecord
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.seconds
import kotlin.uuid.Uuid

class SpatialAnchorPrefsImplTest {
    private val dispatcher = UnconfinedTestDispatcher()
    private val testScope = TestScope(dispatcher)
    private lateinit var tmpDir: Path
    private lateinit var store: MapDataStore

    @BeforeTest
    fun setup() {
        tmpDir = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "spatialAnchorPrefsTest-${Uuid.random()}"
        FileSystem.SYSTEM.createDirectories(tmpDir)
        store =
            PreferenceDataStoreFactory.createWithPath(
                scope = testScope,
                produceFile = { tmpDir / "map.preferences_pb" },
            )
                .asPrefsStore()
                .asMapDataStore()
    }

    @AfterTest
    fun tearDown() {
        testScope.cancel()
        FileSystem.SYSTEM.deleteRecursively(tmpDir)
    }

    private val appScope =
        object : ApplicationCoroutineScope, CoroutineScope by CoroutineScope(SupervisorJob() + dispatcher) {}

    private fun prefs() = SpatialAnchorPrefsImpl(store, appScope)

    // Every field the restore policy and item 20's calibration read must survive a restart.
    @Test
    fun `a table anchor is read back whole by a later instance`() = testScope.runTest(timeout = 10.seconds) {
        val saved = SpatialAnchorRecord("3f2c9a4e-0b1d-4c6e-9f7a-2d5b8e1c0a93", 1_766_000_000_000L, 2, -37.5f)

        prefs().setTableAnchor(saved)

        assertEquals(saved, prefs().awaitTableAnchor())
    }

    // A yaw left behind would turn a newly placed table toward the old desk's north.
    @Test
    fun `a new anchor saved without a calibration does not keep the old one's`() =
        testScope.runTest(timeout = 10.seconds) {
            val prefs = prefs()
            prefs.setTableAnchor(SpatialAnchorRecord("old", 1L, northYawDegrees = 90f))

            prefs.setTableAnchor(SpatialAnchorRecord("new", 2L))

            assertNull(prefs().awaitTableAnchor()?.northYawDegrees)
        }

    @Test
    fun `a forgotten table anchor reads back as none`() = testScope.runTest(timeout = 10.seconds) {
        val prefs = prefs()
        prefs.setTableAnchor(SpatialAnchorRecord("gone", 1L, 1, 12f))

        prefs.setTableAnchor(null)

        assertNull(prefs().awaitTableAnchor())
    }
}
