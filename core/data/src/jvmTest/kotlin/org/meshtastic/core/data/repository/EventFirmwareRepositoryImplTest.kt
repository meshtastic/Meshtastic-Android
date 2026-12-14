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
package org.meshtastic.core.data.repository

import app.cash.turbine.test
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.Json
import org.meshtastic.core.data.datasource.EventFirmwareEditionLocalDataSource
import org.meshtastic.core.di.CoroutineDispatchers
import org.meshtastic.core.model.EventFirmwareBuild
import org.meshtastic.core.model.EventFirmwareEdition
import org.meshtastic.core.model.EventFirmwareFonts
import org.meshtastic.core.model.EventFirmwareResponse
import org.meshtastic.core.model.EventFirmwareTheme
import org.meshtastic.core.model.EventFirmwareThemeColors
import org.meshtastic.core.network.EventFirmwareRemoteDataSource
import org.meshtastic.core.testing.database.FakeDatabaseProvider
import org.meshtastic.core.testing.support.runRealTimeTest
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.seconds

class EventFirmwareRepositoryImplTest {

    private val json = Json { ignoreUnknownKeys = true }

    // Real dispatchers via runRealTimeTest (per test), not the virtual-time test dispatcher — see the comment in
    // DeviceLinkRepositoryImplTest for why runTest's virtual clock flakes the withTimeoutOrNull-bounded refresh.
    private val unconfined = Dispatchers.Unconfined
    private val dispatchers = CoroutineDispatchers(main = unconfined, io = unconfined, default = unconfined)

    private lateinit var dbProvider: FakeDatabaseProvider
    private lateinit var local: EventFirmwareEditionLocalDataSource
    private lateinit var api: FakeApiService
    private lateinit var seed: FakeBundledAssetReader
    private lateinit var repository: EventFirmwareRepositoryImpl

    private fun edition(name: String) =
        EventFirmwareEdition(edition = name, displayName = name.lowercase(), welcomeMessage = "hi $name")

    /** Seeds `event_firmware.json` through the real decode path. */
    private fun seedEditions(editions: List<EventFirmwareEdition>) =
        seed.put(EVENT_ASSET, EventFirmwareResponse(editions = editions), json)

    private fun serveEditions(editions: List<EventFirmwareEdition>) {
        api.eventFirmware = { EventFirmwareResponse(editions = editions) }
    }

    @BeforeTest
    fun setup() {
        dbProvider = FakeDatabaseProvider()
        local = EventFirmwareEditionLocalDataSource(dbProvider, dispatchers)
        api = FakeApiService(eventFirmware = { EventFirmwareResponse() })
        seed = FakeBundledAssetReader()
        seedEditions(emptyList())
        repository =
            EventFirmwareRepositoryImpl(
                remoteDataSource = EventFirmwareRemoteDataSource(api, dispatchers),
                assetReader = seed,
                json = json,
                localDataSource = local,
                dispatchers = dispatchers,
            )
    }

    @AfterTest fun tearDown() = dbProvider.close()

    @Test
    fun getEditionReturnsMatchingRecordByEnumName() = runRealTimeTest {
        seedEditions(listOf(edition("HAMVENTION"), edition("DEFCON")))

        assertEquals("hamvention", repository.getEdition("HAMVENTION")?.displayName)
        assertEquals("hi DEFCON", repository.getEdition("DEFCON")?.welcomeMessage)
    }

    @Test
    fun getEditionReturnsNullForUnknownEdition() = runRealTimeTest {
        seedEditions(listOf(edition("HAMVENTION")))

        assertNull(repository.getEdition("VANILLA"))
    }

    @Test
    fun observeEditionReEmitsWhenTheCacheIsRefreshed() = runRealTimeTest {
        // The point of the observable: an edition absent at connect time — because the bundled seed predates it —
        // must reach the UI when the refresh lands, without the caller re-subscribing. The new value therefore has to
        // arrive *through the refresh path*; writing it into the cache by hand would still pass if observeEdition
        // stopped refreshing at all.
        seedEditions(listOf(edition("HAMVENTION")))
        serveEditions(listOf(edition("HAMVENTION"), edition("DEFCON")))

        repository.observeEdition("DEFCON").test(timeout = EMISSION_TIMEOUT) {
            // The first item is null only if the refresh is still in flight when collection starts; under
            // Dispatchers.Unconfined it may already have completed inline. Which of the two happens is timing, not
            // contract, so accept either and assert on the value that matters.
            val observed = assertNotNull(awaitItem() ?: awaitItem(), "expected the refreshed DEFCON edition")
            // DEFCON exists only in the network response, never in the seed, so observing it at all proves the value
            // arrived via refresh → cache write → emission.
            assertEquals("defcon", observed.displayName)
            cancelAndIgnoreRemainingEvents()
        }
        // Collection is what drove that fetch: nothing else in this test touches the network or the cache.
        assertEquals(1, api.eventFirmwareCalls)
    }

    @Test
    fun observeEditionEmitsNullForUnknownEdition() = runRealTimeTest {
        seedEditions(listOf(edition("HAMVENTION")))

        assertNull(repository.observeEdition("VANILLA").first())
    }

    @Test
    fun absentAssetYieldsNullWithoutCrashing() = runRealTimeTest {
        seed.remove(EVENT_ASSET)

        assertNull(repository.getEdition("HAMVENTION"))
    }

    @Test
    fun seedsFromBundledJsonOnlyWhenTableEmpty() = runRealTimeTest {
        val first = listOf(edition("HAMVENTION"))
        seedEditions(first)
        repository.getEdition("HAMVENTION")
        assertEquals(1, local.count())

        // A larger snapshot must NOT re-seed once the table is populated.
        seedEditions(first + edition("DEFCON"))
        repository.getEdition("DEFCON")
        assertEquals(1, local.count())
    }

    @Test
    fun networkRefreshReplacesBundledSnapshot() = runRealTimeTest {
        seedEditions(listOf(edition("HAMVENTION")))
        serveEditions(listOf(edition("DEFCON")))

        // First call is always stale (never refreshed yet), so it triggers + awaits the network fetch.
        assertNull(repository.getEdition("HAMVENTION"))
        assertEquals("hi DEFCON", repository.getEdition("DEFCON")?.welcomeMessage)
    }

    @Test
    fun emptyNetworkResponseLeavesBundledSnapshotInPlace() = runRealTimeTest {
        seedEditions(listOf(edition("HAMVENTION")))
        serveEditions(emptyList())

        assertEquals("hamvention", repository.getEdition("HAMVENTION")?.displayName)
    }

    @Test
    fun failedRefreshDoesNotRetryOnEveryCall() = runRealTimeTest {
        // Empty response never advances the success timestamp; without the retry cooldown the second call would
        // re-enter the stale branch and fetch again. The cooldown (minutes) means a second immediate call skips it.
        seedEditions(listOf(edition("HAMVENTION")))
        serveEditions(emptyList())

        repository.getEdition("HAMVENTION")
        repository.getEdition("HAMVENTION")

        assertEquals(1, api.eventFirmwareCalls)
    }

    @Test
    fun v2FieldsRoundTripThroughCache() = runRealTimeTest {
        seedEditions(
            listOf(
                EventFirmwareEdition(
                    edition = "HAMVENTION",
                    displayName = "Dayton Hamvention 2026",
                    welcomeMessage = "hi",
                    tag = "Hamvention",
                    domain = "hamvention.meshtastic.org",
                    theme =
                    EventFirmwareTheme(
                        name = "Radio Adventure",
                        palette = listOf("#BF1E2E"),
                        colors = EventFirmwareThemeColors(primary = "#BF1E2E"),
                        fonts = EventFirmwareFonts(heading = "Lato", body = "Atkinson Hyperlegible"),
                    ),
                    firmware = EventFirmwareBuild(version = "2.7.23.07741e6", zipUrl = "https://example/f.zip"),
                ),
            ),
        )

        val got = repository.getEdition("HAMVENTION")!!

        assertEquals("Hamvention", got.tag)
        assertEquals("hamvention.meshtastic.org", got.domain)
        assertEquals("Radio Adventure", got.theme?.name)
        assertEquals("#BF1E2E", got.theme?.colors?.primary)
        assertEquals(listOf("#BF1E2E"), got.theme?.palette)
        assertEquals("Lato", got.theme?.fonts?.heading)
        assertEquals("Atkinson Hyperlegible", got.theme?.fonts?.body)
        assertEquals("2.7.23.07741e6", got.firmware?.version)
        assertEquals("https://example/f.zip", got.firmware?.zipUrl)
    }

    @Test
    fun persistsAcrossRepositoryInstancesBackedByTheSameDb() = runRealTimeTest {
        seedEditions(listOf(edition("HAMVENTION")))
        repository.getEdition("HAMVENTION")

        // A fresh repository instance (e.g. after a process restart) reads the same DB without re-seeding.
        seedEditions(emptyList())
        val restarted =
            EventFirmwareRepositoryImpl(
                remoteDataSource = EventFirmwareRemoteDataSource(api, dispatchers),
                assetReader = seed,
                json = json,
                localDataSource = local,
                dispatchers = dispatchers,
            )

        assertEquals("hamvention", restarted.getEdition("HAMVENTION")?.displayName)
    }

    private companion object {
        /** Room's invalidation tracker plus the fake network round-trip; generous, since it only bounds a failure. */
        private val EMISSION_TIMEOUT = 10.seconds

        private const val EVENT_ASSET = "event_firmware.json"
    }
}
