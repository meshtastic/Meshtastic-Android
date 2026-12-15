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
package org.meshtastic.app.map

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.meshtastic.core.di.CoroutineDispatchers
import org.meshtastic.core.testing.prefs.FakeMapTileProviderPrefs
import org.meshtastic.feature.map.tiles.CustomTileProviderConfig
import org.meshtastic.feature.map.tiles.CustomTileProviderRepositoryImpl
import org.meshtastic.feature.map.tiles.CustomTileProviderSaveResult
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GoogleCustomTileResolutionTest {
    private val duplicateUrl = "https://tiles.example.org/{z}/{x}/{y}.png"
    private val first = CustomTileProviderConfig(id = "first", name = "First", urlTemplate = duplicateUrl)
    private val second = CustomTileProviderConfig(id = "second", name = "Second", urlTemplate = duplicateUrl)

    @Test
    fun `provider id disambiguates duplicate URLs across repository update delete and reload`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val prefs = FakeMapTileProviderPrefs()
        val json = Json { ignoreUnknownKeys = true }
        prefs.customTileProviders.value = json.encodeToString(listOf(first, second))
        var repository = repository(json, dispatcher, prefs)

        assertEquals(second, repository.awaitCustomTileProviders().providers.findSelectedCustomTileProvider(second.id))

        val updatedSecond = second.copy(name = "Updated")
        assertEquals(CustomTileProviderSaveResult.SAVED, repository.updateCustomTileProvider(updatedSecond))

        repository = repository(json, dispatcher, prefs)
        val afterUpdate = repository.awaitCustomTileProviders().providers
        assertEquals(updatedSecond, afterUpdate.findSelectedCustomTileProvider(second.id))

        repository.deleteCustomTileProvider(first.id)
        repository = repository(json, dispatcher, prefs)
        val afterDeletingTwin = repository.awaitCustomTileProviders().providers
        assertEquals(updatedSecond, afterDeletingTwin.findSelectedCustomTileProvider(second.id))

        repository.deleteCustomTileProvider(second.id)
        repository = repository(json, dispatcher, prefs)
        assertNull(repository.awaitCustomTileProviders().providers.findSelectedCustomTileProvider(second.id))
    }

    @Test
    fun `legacy URL migration deterministically selects first matching provider`() {
        assertEquals(first, listOf(first, second).findLegacyCustomTileProvider(duplicateUrl))
    }

    @Test
    fun `local provider accepts blank URL while remote provider does not`() {
        val local = CustomTileProviderConfig(id = "local", name = "Local", urlTemplate = "", localUri = "file.mbtiles")
        val remote = CustomTileProviderConfig(id = "remote", name = "Remote", urlTemplate = "")

        assertTrue(local.hasValidGoogleTileSource())
        assertFalse(remote.hasValidGoogleTileSource())
    }

    @Test
    fun `provider id takes precedence over a different legacy URL match`() {
        val selectedById =
            CustomTileProviderConfig(
                id = "selected",
                name = "Selected",
                urlTemplate = "https://selected.example.org/{z}/{x}/{y}.png",
            )

        val resolved =
            listOf(first, selectedById)
                .resolvePersistedCustomTileSelection(
                    selectedProviderId = selectedById.id,
                    legacySource = duplicateUrl,
                    providerLoadSuccessful = true,
                )

        assertEquals(selectedById, resolved.provider)
    }

    @Test
    fun `provider without a valid URL template is not selected`() {
        val invalid =
            CustomTileProviderConfig(
                id = "invalid",
                name = "Invalid",
                urlTemplate = "https://tiles.example.org/static.png",
            )

        val resolved =
            listOf(invalid)
                .resolvePersistedCustomTileSelection(
                    selectedProviderId = invalid.id,
                    legacySource = null,
                    providerLoadSuccessful = true,
                )

        assertNull(resolved.provider)
        assertTrue(resolved.canDiscardMissingSelection)
        assertFalse(resolved.refusedCleartextSource)
    }

    @Test
    fun `a saved http source is dropped and reported only where the platform refuses plain http`() {
        val http =
            CustomTileProviderConfig(
                id = "http",
                name = "Http",
                urlTemplate = "http://tiles.example.org/{z}/{x}/{y}.png",
            )

        val refused =
            listOf(http)
                .resolvePersistedCustomTileSelection(
                    selectedProviderId = http.id,
                    legacySource = null,
                    providerLoadSuccessful = true,
                    cleartextPermitted = { false },
                )
        val permitted =
            listOf(http)
                .resolvePersistedCustomTileSelection(
                    selectedProviderId = http.id,
                    legacySource = null,
                    providerLoadSuccessful = true,
                    cleartextPermitted = { true },
                )

        assertNull(refused.provider)
        assertTrue(refused.canDiscardMissingSelection)
        assertTrue(refused.refusedCleartextSource)
        assertEquals(http, permitted.provider)
        assertFalse(permitted.refusedCleartextSource)
    }

    @Test
    fun `missing persisted selection is cleared only after providers load successfully`() {
        val failedLoad =
            emptyList<CustomTileProviderConfig>()
                .resolvePersistedCustomTileSelection(
                    selectedProviderId = "selected",
                    legacySource = duplicateUrl,
                    providerLoadSuccessful = false,
                )
        val successfulLoad =
            emptyList<CustomTileProviderConfig>()
                .resolvePersistedCustomTileSelection(
                    selectedProviderId = "selected",
                    legacySource = duplicateUrl,
                    providerLoadSuccessful = true,
                )

        assertNull(failedLoad.provider)
        assertFalse(failedLoad.canDiscardMissingSelection)
        assertNull(successfulLoad.provider)
        assertTrue(successfulLoad.canDiscardMissingSelection)
    }

    private fun repository(json: Json, dispatcher: CoroutineDispatcher, prefs: FakeMapTileProviderPrefs) =
        CustomTileProviderRepositoryImpl(
            json = json,
            dispatchers = CoroutineDispatchers(dispatcher, dispatcher, dispatcher),
            mapTileProviderPrefs = prefs,
        )
}
