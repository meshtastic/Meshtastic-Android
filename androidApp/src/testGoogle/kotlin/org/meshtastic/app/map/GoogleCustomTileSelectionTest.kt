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

import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import com.google.maps.android.compose.MapType
import dev.mokkery.MockMode
import dev.mokkery.answering.returns
import dev.mokkery.every
import dev.mokkery.mock
import io.ktor.client.HttpClient
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json
import okio.Path.Companion.toOkioPath
import org.meshtastic.app.map.prefs.map.GoogleCameraPosition
import org.meshtastic.app.map.prefs.map.GoogleMapSelectionPrefs
import org.meshtastic.app.map.prefs.map.GoogleMapsPrefs
import org.meshtastic.app.map.tiles.MapTileHttpClient
import org.meshtastic.core.di.CoroutineDispatchers
import org.meshtastic.core.network.repository.DiscoveredService
import org.meshtastic.core.network.repository.NetworkRepository
import org.meshtastic.core.repository.PacketRepository
import org.meshtastic.core.testing.FakeBuildConfigProvider
import org.meshtastic.core.testing.FakeLocaleUnitsProvider
import org.meshtastic.core.testing.FakeMapPrefs
import org.meshtastic.core.testing.FakeMapTileProviderPrefs
import org.meshtastic.core.testing.FakeNodeRepository
import org.meshtastic.core.testing.FakeNotificationPrefs
import org.meshtastic.core.testing.FakeRadioConfigRepository
import org.meshtastic.core.testing.FakeRadioController
import org.meshtastic.core.testing.FakeUiPrefs
import org.meshtastic.feature.map.layers.LayerOpacityStore
import org.meshtastic.feature.map.layers.MapLayersManager
import org.meshtastic.feature.map.tiles.CustomTileProviderConfig
import org.meshtastic.feature.map.tiles.CustomTileProviderRepository
import org.meshtastic.feature.map.tiles.CustomTileProviderRepositoryImpl
import org.meshtastic.feature.map.tiles.MapTileCatalogue
import java.io.File
import java.io.InputStream
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import java.nio.file.Path as NioPath

class GoogleCustomTileSelectionTest {
    private val duplicateUrl = "https://tiles.example.org/{z}/{x}/{y}.png"

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `a catalogue basemap survives a cold reload even though it is in nobody's provider list`() = runTest {
        // A catalogue source is stored in the same preference as a user's own, but is not in the list that preference
        // is resolved against — so restoring it has to be recognised before the "this provider is gone" path runs and
        // silently drops the user back to the Google basemap.
        val dispatcher = StandardTestDispatcher(testScheduler)
        val prefs = FakeMapTileProviderPrefs()
        val googleMapsPrefs = FakeGoogleMapsPrefs(customTileUrl = null)
        val json = Json { ignoreUnknownKeys = true }
        val catalogueBasemap = MapTileCatalogue.OpenTopo

        Dispatchers.setMain(dispatcher)
        var httpClient: HttpClient? = null
        var layersDir: NioPath? = null
        try {
            val dir = createTempDirectory("map-layers").also { layersDir = it }
            val storage = FakeMapFileStorage(dir.toFile())
            val mapPrefs = FakeMapPrefs()
            val client = HttpClient().also { httpClient = it }
            val mapLayersManager =
                MapLayersManager(
                    dispatchers = CoroutineDispatchers(dispatcher, dispatcher, dispatcher),
                    httpClient = client,
                    mapPrefs = mapPrefs,
                    // The real location reads a global application context this test never installs.
                    layersDir = dir.toOkioPath(),
                )

            val viewModel =
                mapViewModel(
                    dispatcher = dispatcher,
                    fileStorage = storage,
                    mapLayersManager = mapLayersManager,
                    mapPrefs = mapPrefs,
                    repository = repository(json, dispatcher, prefs),
                    mapTileProviderPrefs = prefs,
                    googleMapsPrefs = googleMapsPrefs,
                )
            advanceUntilIdle()

            viewModel.selectCatalogueBasemap(catalogueBasemap.id)
            advanceUntilIdle()

            assertEquals(catalogueBasemap.id, prefs.selectedCustomTileProviderId.value)
            // Google's own basemap has to go: the raster tiles are opaque, so drawing one under the other is quota
            // spent on pixels nobody sees.
            assertEquals(MapType.NONE, viewModel.selectedGoogleMapType.value)

            val coldViewModel =
                mapViewModel(
                    dispatcher = dispatcher,
                    fileStorage = storage,
                    mapLayersManager = mapLayersManager,
                    mapPrefs = mapPrefs,
                    repository = repository(json, dispatcher, prefs),
                    mapTileProviderPrefs = prefs,
                    googleMapsPrefs = googleMapsPrefs,
                )
            advanceUntilIdle()

            assertEquals(catalogueBasemap.id, coldViewModel.selectedRasterBasemapId.value)
            assertEquals(catalogueBasemap.id, prefs.selectedCustomTileProviderId.value)
        } finally {
            try {
                httpClient?.close()
                layersDir?.toFile()?.deleteRecursively()
            } finally {
                Dispatchers.resetMain()
            }
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `legacy generated provider id survives a cold reload after URL migration`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val prefs = FakeMapTileProviderPrefs()
        val googleMapsPrefs = FakeGoogleMapsPrefs(customTileUrl = duplicateUrl)
        val json = Json { ignoreUnknownKeys = true }
        val legacyJson = """[{"name":"Legacy","urlTemplate":"$duplicateUrl"}]"""
        prefs.customTileProviders.value = legacyJson

        Dispatchers.setMain(dispatcher)
        var httpClient: HttpClient? = null
        var layersDir: NioPath? = null
        try {
            val dir = createTempDirectory("map-layers").also { layersDir = it }
            val storage = FakeMapFileStorage(dir.toFile())
            val mapPrefs = FakeMapPrefs()
            val client = HttpClient().also { httpClient = it }
            val mapLayersManager =
                MapLayersManager(
                    dispatchers = CoroutineDispatchers(dispatcher, dispatcher, dispatcher),
                    httpClient = client,
                    mapPrefs = mapPrefs,
                    // The real location reads a global application context this test never installs.
                    layersDir = dir.toOkioPath(),
                )

            assertNull(prefs.selectedCustomTileProviderId.value)
            assertEquals(duplicateUrl, googleMapsPrefs.selectedCustomTileUrl.value)

            val firstViewModel =
                mapViewModel(
                    dispatcher = dispatcher,
                    fileStorage = storage,
                    mapLayersManager = mapLayersManager,
                    mapPrefs = mapPrefs,
                    repository = repository(json, dispatcher, prefs),
                    mapTileProviderPrefs = prefs,
                    googleMapsPrefs = googleMapsPrefs,
                )
            advanceUntilIdle()

            val persistedAfterMigration = prefs.customTileProviders.value!!
            val persistedProvider =
                json.decodeFromString<List<CustomTileProviderConfig>>(persistedAfterMigration).single()

            assertNotEquals(legacyJson, persistedAfterMigration)
            assertEquals(persistedProvider.id, prefs.selectedCustomTileProviderId.value)
            assertEquals(persistedProvider.id, firstViewModel.selectedRasterBasemapId.value)
            assertNull(googleMapsPrefs.selectedCustomTileUrl.value)

            val coldViewModel =
                mapViewModel(
                    dispatcher = dispatcher,
                    fileStorage = storage,
                    mapLayersManager = mapLayersManager,
                    mapPrefs = mapPrefs,
                    repository = repository(json, dispatcher, prefs),
                    mapTileProviderPrefs = prefs,
                    googleMapsPrefs = googleMapsPrefs,
                )
            advanceUntilIdle()

            assertEquals(persistedProvider.id, coldViewModel.selectedRasterBasemapId.value)
            assertEquals(persistedProvider.id, prefs.selectedCustomTileProviderId.value)
        } finally {
            try {
                httpClient?.close()
                layersDir?.toFile()?.deleteRecursively()
            } finally {
                Dispatchers.resetMain()
            }
        }
    }

    private class FakeMapFileStorage(private val dir: File) : MapFileStorage {
        override val filesDir: File = dir
        override val cacheDir: File = dir

        override fun openInput(uri: Uri): InputStream? = null
    }

    private class FakeNetworkRepository : NetworkRepository {
        override val networkAvailable = flowOf(true)
        override val resolvedList = flowOf(emptyList<DiscoveredService>())
    }

    private fun mapViewModel(
        dispatcher: CoroutineDispatcher,
        fileStorage: MapFileStorage,
        mapLayersManager: MapLayersManager,
        mapPrefs: FakeMapPrefs,
        repository: CustomTileProviderRepository,
        mapTileProviderPrefs: FakeMapTileProviderPrefs,
        googleMapsPrefs: GoogleMapsPrefs,
    ): MapViewModel {
        val packetRepository = mock<PacketRepository>(MockMode.autofill)
        every { packetRepository.getWaypoints() } returns flowOf(emptyList())
        // Always online: these tests assert persisted-selection behavior and have no business exercising the offline
        // auto-fallback path this ViewModel also has.
        val networkRepository = FakeNetworkRepository()

        return MapViewModel(
            fileStorage = fileStorage,
            dispatchers = CoroutineDispatchers(dispatcher, dispatcher, dispatcher),
            mapLayersManager = mapLayersManager,
            layerOpacityStore = LayerOpacityStore(mapPrefs, CoroutineDispatchers(dispatcher, dispatcher, dispatcher)),
            mapPrefs = mapPrefs,
            googleMapsPrefs = googleMapsPrefs,
            nodeRepository = FakeNodeRepository(),
            packetRepository = packetRepository,
            radioConfigRepository = FakeRadioConfigRepository(),
            radioController = FakeRadioController(),
            customTileProviderRepository = repository,
            mapTileProviderPrefs = mapTileProviderPrefs,
            mapTileHttpClient = MapTileHttpClient(fileStorage, FakeBuildConfigProvider()),
            uiPrefs = FakeUiPrefs(),
            notificationPrefs = FakeNotificationPrefs(),
            savedStateHandle = SavedStateHandle(),
            localeUnitsProvider = FakeLocaleUnitsProvider(),
            networkRepository = networkRepository,
        )
    }

    private class FakeGoogleMapsPrefs(customTileUrl: String?) : GoogleMapsPrefs {
        override val selectedGoogleMapType = MutableStateFlow<String?>(MapType.NORMAL.name)
        override val selectedCustomTileUrl = MutableStateFlow(customTileUrl)
        override val cameraPosition = MutableStateFlow<GoogleCameraPosition?>(null)

        override fun setSelectedGoogleMapType(value: String?) {
            selectedGoogleMapType.value = value
        }

        override fun setSelectedCustomTileUrl(value: String?) {
            selectedCustomTileUrl.value = value
        }

        override suspend fun awaitMapSelection() = GoogleMapSelectionPrefs(
            mapType = selectedGoogleMapType.value ?: MapType.NORMAL.name,
            customTileUrl = selectedCustomTileUrl.value,
        )

        override fun setCameraPosition(value: GoogleCameraPosition) {
            cameraPosition.value = value
        }
    }

    private fun repository(json: Json, dispatcher: CoroutineDispatcher, prefs: FakeMapTileProviderPrefs) =
        CustomTileProviderRepositoryImpl(
            json = json,
            dispatchers = CoroutineDispatchers(dispatcher, dispatcher, dispatcher),
            mapTileProviderPrefs = prefs,
        )
}
