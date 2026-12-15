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
package org.meshtastic.feature.map.tiles

import app.cash.turbine.test
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json
import org.meshtastic.core.di.CoroutineDispatchers
import org.meshtastic.core.repository.MapPrefs
import org.meshtastic.core.repository.MapTileProviderPrefs
import org.meshtastic.core.testing.prefs.FakeMapPrefs
import org.meshtastic.core.testing.prefs.FakeMapTileProviderPrefs
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Map prefs whose eager style flow starts at a default while the disk read is held until the test releases it. */
private class GatedMapPrefs(val persistedStyle: CompletableDeferred<Int>) : MapPrefs by FakeMapPrefs() {
    override val mapStyle = MutableStateFlow(0)

    override suspend fun awaitMapStyle(): Int = persistedStyle.await()
}

private class GatedTileProviderPrefs(val persistedCustomId: CompletableDeferred<String?>) :
    MapTileProviderPrefs by FakeMapTileProviderPrefs() {
    override val selectedCustomTileProviderId = MutableStateFlow<String?>(null)

    override suspend fun awaitSelectedCustomTileProviderId(): String? = persistedCustomId.await()
}

@OptIn(ExperimentalCoroutinesApi::class)
class BasemapViewModelTest {

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun viewModel(mapPrefs: MapPrefs, tilePrefs: MapTileProviderPrefs): BasemapViewModel {
        val dispatcher = StandardTestDispatcher()
        val repository =
            CustomTileProviderRepositoryImpl(
                Json,
                CoroutineDispatchers(dispatcher, dispatcher, dispatcher),
                FakeMapTileProviderPrefs(),
            )
        return BasemapViewModel(mapPrefs, tilePrefs, repository)
    }

    @Test
    fun `selection stays null until both persisted reads complete`() = runTest {
        val style = CompletableDeferred<Int>()
        val custom = CompletableDeferred<String?>()
        val viewModel = viewModel(GatedMapPrefs(style), GatedTileProviderPrefs(custom))

        viewModel.selection.test {
            assertNull(awaitItem())

            style.complete(3)
            expectNoEvents()

            custom.complete("mine")
            assertEquals(BasemapPrefsState(styleIndex = 3, customTileProviderId = "mine"), awaitItem())
        }
    }

    @Test
    fun `selection never reports the replayed eager default`() = runTest {
        val style = CompletableDeferred<Int>()
        val custom = CompletableDeferred<String?>()
        val viewModel = viewModel(GatedMapPrefs(style), GatedTileProviderPrefs(custom))

        viewModel.selection.test {
            assertNull(awaitItem())
            style.complete(3)
            custom.complete(null)

            assertEquals(BasemapPrefsState(styleIndex = 3, customTileProviderId = null), awaitItem())
            expectNoEvents()
        }
    }
}
