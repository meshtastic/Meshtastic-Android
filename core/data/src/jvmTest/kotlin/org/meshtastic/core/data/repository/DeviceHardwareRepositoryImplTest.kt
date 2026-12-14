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

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import org.meshtastic.core.common.util.safeCatching
import org.meshtastic.core.data.datasource.BundledAssetReader
import org.meshtastic.core.data.datasource.DeviceHardwareLocalDataSource
import org.meshtastic.core.data.datasource.decode
import org.meshtastic.core.di.CoroutineDispatchers
import org.meshtastic.core.model.BootloaderOtaQuirksResponse
import org.meshtastic.core.model.DeviceLink
import org.meshtastic.core.model.NetworkDeviceHardware
import org.meshtastic.core.model.SoftDeviceVariant
import org.meshtastic.core.network.DeviceHardwareRemoteDataSource
import org.meshtastic.core.repository.BootloaderOtaQuirksRepository
import org.meshtastic.core.repository.DeviceLinkRepository
import org.meshtastic.core.testing.FakeDatabaseProvider
import org.meshtastic.core.testing.runRealTimeTest
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

class DeviceHardwareRepositoryImplTest {
    private class FakeDeviceLinkRepository : DeviceLinkRepository {
        var reconcileCalls = 0
        var reconcileFailure: Throwable? = null

        override suspend fun ensureImported() = Unit

        override suspend fun reconcile() {
            reconcileCalls += 1
            reconcileFailure?.let { throw it }
        }

        override suspend fun getLinksForTarget(platformioTarget: String, regionCode: String): List<DeviceLink> =
            emptyList()

        override fun observeAllLinks(): Flow<List<DeviceLink>> = flowOf(emptyList())
    }

    /**
     * Mirrors the pre-migration `loadQuirksAsset()` behavior exactly: reads straight from the same bundled-asset fake
     * the hardware-catalog seed uses, fails open to an empty response on an absent or malformed asset. Real caching and
     * network-refresh behavior is covered separately in BootloaderOtaQuirksRepositoryImplTest; this fake exists so
     * these tests can drive quirk resolution through the bundled quirks asset alone.
     */
    private class FakeBootloaderOtaQuirksRepository(
        private val assetReader: BundledAssetReader,
        private val json: Json,
    ) : BootloaderOtaQuirksRepository {
        var reconcileCalls = 0

        /** One per lookup that reaches the database: every resolve reads the quirk snapshot exactly once. */
        var snapshotCalls = 0

        override suspend fun getSnapshot(): BootloaderOtaQuirksResponse = safeCatching {
            snapshotCalls += 1
            assetReader.decode<BootloaderOtaQuirksResponse>("device_bootloader_ota_quirks.json", json)
        }
            .getOrNull() ?: BootloaderOtaQuirksResponse()

        override suspend fun reconcile() {
            reconcileCalls += 1
        }
    }

    private val json = Json { ignoreUnknownKeys = true }
    private val dispatchers =
        CoroutineDispatchers(Dispatchers.Unconfined, Dispatchers.Unconfined, Dispatchers.Unconfined)
    private val knownHardware =
        NetworkDeviceHardware(
            hwModel = 1,
            hwModelSlug = "KNOWN",
            platformioTarget = "known",
            architecture = "esp32",
            activelySupported = true,
            displayName = "Known",
            images = listOf("known.svg"),
        )

    private val remoteOnlyHardware =
        NetworkDeviceHardware(
            hwModel = 2,
            hwModelSlug = "REMOTE_ONLY",
            platformioTarget = "remote-only",
            architecture = "esp32",
            activelySupported = true,
            displayName = "Remote Only",
            images = listOf("remote-only.svg"),
        )

    private lateinit var databaseProvider: FakeDatabaseProvider
    private lateinit var api: FakeApiService
    private lateinit var links: FakeDeviceLinkRepository
    private lateinit var assetReader: FakeBundledAssetReader
    private lateinit var quirks: FakeBootloaderOtaQuirksRepository
    private lateinit var repository: DeviceHardwareRepositoryImpl

    /** An asset reader serving [hardware] as the bundled catalog. */
    private fun bundledAssets(hardware: List<NetworkDeviceHardware>) =
        FakeBundledAssetReader().apply { put("device_hardware.json", hardware, json) }

    @BeforeTest
    fun setup() {
        databaseProvider = FakeDatabaseProvider()
        api = FakeApiService(deviceHardware = { listOf(knownHardware) })
        links = FakeDeviceLinkRepository()
        assetReader = bundledAssets(listOf(knownHardware))
        quirks = FakeBootloaderOtaQuirksRepository(assetReader, json)
        repository =
            DeviceHardwareRepositoryImpl(
                remoteDataSource = DeviceHardwareRemoteDataSource(api, dispatchers),
                localDataSource = DeviceHardwareLocalDataSource(databaseProvider),
                assetReader = assetReader,
                json = json,
                deviceLinkRepository = links,
                bootloaderOtaQuirksRepository = quirks,
                dispatchers = dispatchers,
            )
    }

    @AfterTest fun tearDown() = databaseProvider.close()

    @Test
    fun repeatedLookupOfAKnownModelReadsTheDatabaseOnce() = runRealTimeTest {
        val lookups = List(3) { repository.getDeviceHardwareByModel(hwModel = knownHardware.hwModel).getOrThrow() }

        assertEquals(listOf("Known", "Known", "Known"), lookups.map { it?.displayName })
        assertEquals(1, quirks.snapshotCalls)
    }

    @Test
    fun repeatedLookupOfAMissingModelReadsTheDatabaseOnce() = runRealTimeTest {
        repeat(3) { assertNull(repository.getDeviceHardwareByModel(hwModel = 37).getOrThrow()) }

        assertEquals(1, quirks.snapshotCalls)
        assertEquals(1, api.deviceHardwareCalls)
    }

    @Test
    fun failedSeedIsRetriedOnTheNextLookupWithoutARefresh() = runRealTimeTest {
        assetReader.failuresBeforeSuccess = 1
        api.deviceHardware = { emptyList() }
        assertNull(repository.getDeviceHardwareByModel(hwModel = knownHardware.hwModel).getOrThrow())

        val afterSeed = repository.getDeviceHardwareByModel(hwModel = knownHardware.hwModel).getOrThrow()

        assertEquals(knownHardware.displayName, afterSeed?.displayName)
        assertEquals(1, api.deviceHardwareCalls)
    }

    @Test
    fun repeatedLookupWithNoBundledCatalogReadsTheDatabaseOnce() = runRealTimeTest {
        assetReader.remove("device_hardware.json")
        api.deviceHardware = { emptyList() }

        repeat(3) { assertNull(repository.getDeviceHardwareByModel(hwModel = 37).getOrThrow()) }

        assertEquals(1, quirks.snapshotCalls)
        assertEquals(1, api.deviceHardwareCalls)
    }

    @Test
    fun targetsOfOneModelResolveSeparately() = runRealTimeTest {
        repository.getDeviceHardwareByModel(hwModel = knownHardware.hwModel)
        val withTarget = repository.getDeviceHardwareByModel(hwModel = knownHardware.hwModel, target = "other")

        assertEquals("other", withTarget.getOrThrow()?.platformioTarget)
        assertEquals(2, quirks.snapshotCalls)
    }

    @Test
    fun catalogRefreshResolvesEveryModelAgain() = runRealTimeTest {
        assertNull(repository.getDeviceHardwareByModel(hwModel = remoteOnlyHardware.hwModel).getOrThrow())
        assertNull(repository.getDeviceHardwareByModel(hwModel = remoteOnlyHardware.hwModel).getOrThrow())
        assertEquals(1, quirks.snapshotCalls)

        // The refresh is requested for another model, so the first one is re-read because the catalog changed.
        api.deviceHardware = { listOf(knownHardware, remoteOnlyHardware) }
        val _ = repository.getDeviceHardwareByModel(hwModel = knownHardware.hwModel, forceRefresh = true).getOrThrow()
        val afterRefresh = repository.getDeviceHardwareByModel(hwModel = remoteOnlyHardware.hwModel).getOrThrow()
        val _ = repository.getDeviceHardwareByModel(hwModel = remoteOnlyHardware.hwModel).getOrThrow()

        assertEquals(remoteOnlyHardware.displayName, afterRefresh?.displayName)
        assertEquals(3, quirks.snapshotCalls)
    }

    @Test
    fun databaseSwitchResolvesTheModelAgain() = runRealTimeTest {
        api.deviceHardware = { listOf(remoteOnlyHardware) }
        val beforeSwitch = repository.getDeviceHardwareByModel(hwModel = remoteOnlyHardware.hwModel).getOrThrow()
        assertEquals(remoteOnlyHardware.displayName, beforeSwitch?.displayName)

        // The new database holds only the bundled catalog, and the refresh gate is still closed.
        databaseProvider.switchToNewDatabase()

        assertNull(repository.getDeviceHardwareByModel(hwModel = remoteOnlyHardware.hwModel).getOrThrow())
        assertEquals(2, quirks.snapshotCalls)
    }

    @Test
    fun repeatedMissingModelUsesOneSuccessfulCatalogRefresh() = runRealTimeTest {
        // The second lookup runs to completion while the first fetch is held open, so the success TTL cannot be
        // what stops it from fetching again.
        val fetchStarted = CompletableDeferred<Unit>()
        val gate = CompletableDeferred<Unit>()
        api.deviceHardware = {
            fetchStarted.complete(Unit)
            gate.await()
            listOf(knownHardware)
        }
        coroutineScope {
            val first = async { repository.getDeviceHardwareByModel(hwModel = 37) }
            withTimeout(5.seconds) { fetchStarted.await() }
            repository.getDeviceHardwareByModel(hwModel = 37)
            gate.complete(Unit)
            first.await()
        }

        assertEquals(1, api.deviceHardwareCalls, "concurrent callers must share one fetch")
        assertEquals(1, links.reconcileCalls, "concurrent callers must share one reconcile")
    }

    @Test
    fun reconciliationFailureDoesNotTriggerAnotherCatalogRefresh() = runRealTimeTest {
        // The refresher records catalog success BEFORE calling reconcile(), so a reconcile failure must not
        // poison the success TTL window. A subsequent missing-model lookup must NOT cause another hardware
        // fetch, because the catalog was already recorded as fresh.
        links.reconcileFailure = RuntimeException("reconcile boom")
        assertNull(repository.getDeviceHardwareByModel(hwModel = 37).getOrThrow())

        links.reconcileFailure = null
        assertNull(repository.getDeviceHardwareByModel(hwModel = 37).getOrThrow())

        assertEquals(1, api.deviceHardwareCalls, "catalog success must gate further hardware fetches")
        assertEquals(1, links.reconcileCalls, "retry outside TTL must not retry reconcile either")
    }

    @Test
    fun forceRefreshBypassesRecentSuccessfulCatalogRefresh() = runRealTimeTest {
        val _ = repository.getDeviceHardwareByModel(hwModel = 37).getOrThrow()
        val _ = repository.getDeviceHardwareByModel(hwModel = 37, forceRefresh = true).getOrThrow()

        assertEquals(2, api.deviceHardwareCalls)
        assertEquals(2, links.reconcileCalls)
    }

    @Test
    fun emptyForcedRefreshPreservesPreviouslyCachedRemoteCatalog() = runRealTimeTest {
        api.deviceHardware = { listOf(remoteOnlyHardware) }
        val initial = repository.getDeviceHardwareByModel(hwModel = remoteOnlyHardware.hwModel).getOrThrow()
        assertEquals(remoteOnlyHardware.displayName, initial?.displayName)
        assertNull(repository.getDeviceHardwareByModel(hwModel = knownHardware.hwModel).getOrThrow())

        api.deviceHardware = { emptyList() }
        val afterEmptyRefresh =
            repository.getDeviceHardwareByModel(hwModel = remoteOnlyHardware.hwModel, forceRefresh = true).getOrThrow()

        assertEquals(remoteOnlyHardware.displayName, afterEmptyRefresh?.displayName)
        assertEquals(2, api.deviceHardwareCalls)
        assertEquals(2, links.reconcileCalls)
    }

    // ── SoftDevice variant resolution: fail-closed on every unresolvable case ──────────────────────

    private fun nrfHardware(target: String = "rak4631", softDevice: String? = "6.1.1") = NetworkDeviceHardware(
        hwModel = 9,
        hwModelSlug = "RAK4631",
        platformioTarget = target,
        architecture = "nrf52840",
        activelySupported = true,
        displayName = "RAK4631",
        images = listOf("$target.svg"),
        softDevice = softDevice,
    )

    /** Rebuilds the repository around an nRF catalog so SoftDevice resolution can be exercised. */
    private fun nrfRepository(
        vararg hardware: NetworkDeviceHardware,
        remote: suspend () -> List<NetworkDeviceHardware> = { hardware.toList() },
    ): DeviceHardwareRepositoryImpl {
        api = FakeApiService(deviceHardware = remote)
        assetReader = bundledAssets(hardware.toList())
        return DeviceHardwareRepositoryImpl(
            remoteDataSource = DeviceHardwareRemoteDataSource(api, dispatchers),
            localDataSource = DeviceHardwareLocalDataSource(databaseProvider),
            assetReader = assetReader,
            json = json,
            deviceLinkRepository = links,
            bootloaderOtaQuirksRepository = FakeBootloaderOtaQuirksRepository(assetReader, json),
            dispatchers = dispatchers,
        )
    }

    /** Two rows for the same hwModel with different SoftDevices — the shape hwModel 94 actually has. */
    private fun ambiguousRepository() =
        nrfRepository(nrfHardware(), nrfHardware(target = "rak4631_v2", softDevice = "7.3.0"))

    @Test
    fun softDeviceResolvesFromTheReportedTargetsRow() = runRealTimeTest {
        val repo = ambiguousRepository()

        assertEquals(
            SoftDeviceVariant.S140_6_1_1,
            repo.getDeviceHardwareByModel(hwModel = 9, target = "rak4631").getOrNull()?.softDeviceVariant,
        )
        assertEquals(
            SoftDeviceVariant.S140_7_3_0,
            repo.getDeviceHardwareByModel(hwModel = 9, target = "rak4631_v2").getOrNull()?.softDeviceVariant,
        )
    }

    @Test
    fun softDeviceResolvesFromTheExactCaseRowWhenTargetsDifferOnlyInCase() = runRealTimeTest {
        val repo = nrfRepository(nrfHardware(), nrfHardware(target = "RAK4631", softDevice = "7.3.0"))

        assertEquals(
            SoftDeviceVariant.S140_7_3_0,
            repo.getDeviceHardwareByModel(hwModel = 9, target = "RAK4631").getOrNull()?.softDeviceVariant,
        )
        assertEquals(
            SoftDeviceVariant.S140_6_1_1,
            repo.getDeviceHardwareByModel(hwModel = 9, target = "rak4631").getOrNull()?.softDeviceVariant,
        )
    }

    @Test
    fun aCacheWrittenBeforeRowsCarriedASoftDeviceReseedsFromTheBundledCatalog() = runRealTimeTest {
        // An install upgraded past the 70→71 migration, offline: only the bundled catalog can supply the SoftDevice.
        val repo = nrfRepository(nrfHardware(), remote = { error("offline") })
        DeviceHardwareLocalDataSource(databaseProvider).insertAllDeviceHardware(listOf(nrfHardware(softDevice = null)))

        val hardware = repo.getDeviceHardwareByModel(hwModel = 9, target = "rak4631").getOrNull()

        assertEquals(SoftDeviceVariant.S140_6_1_1, hardware?.softDeviceVariant)
    }

    @Test
    fun softDeviceIsNullWhenTheRowCarriesNone() = runRealTimeTest {
        val repo = nrfRepository(nrfHardware(softDevice = null))

        val hardware = repo.getDeviceHardwareByModel(hwModel = 9, target = "rak4631").getOrNull()

        assertNotNull(hardware, "hardware lookup must still succeed — only the variant is unavailable")
        assertEquals(null, hardware.softDeviceVariant)
    }

    @Test
    fun softDeviceIsNullWhenTheReportedTargetIsNotInTheCatalog() = runRealTimeTest {
        // The dangerous case: hwModel matches but the device reports a build the catalog does not list. disambiguate()
        // falls back to the model's first row for display; borrowing that row's SoftDevice would write an erase image
        // into the wrong one.
        val repo = nrfRepository(nrfHardware())

        val hardware = repo.getDeviceHardwareByModel(hwModel = 9, target = "rak4631_some_other_build").getOrNull()

        assertNotNull(hardware)
        assertEquals(null, hardware.softDeviceVariant, "a target mismatch must refuse, not fall back")
    }

    @Test
    fun softDeviceIsNullWhenOnlyAnotherModelsRowMatchesTheTarget() = runRealTimeTest {
        // An hwModel the catalog lacks falls back to a target-only lookup, which can return another model's row.
        val repo = nrfRepository(nrfHardware())

        val hardware = repo.getDeviceHardwareByModel(hwModel = 999, target = "rak4631").getOrNull()

        assertNotNull(hardware)
        assertEquals(null, hardware.softDeviceVariant, "another model's row must not lend its SoftDevice")
    }

    @Test
    fun softDeviceResolvesWithoutAReportedTargetWhenTheModelIsUnambiguous() = runRealTimeTest {
        val repo = nrfRepository(nrfHardware())

        val hardware = repo.getDeviceHardwareByModel(hwModel = 9, target = null).getOrNull()

        assertEquals(SoftDeviceVariant.S140_6_1_1, hardware?.softDeviceVariant)
    }

    @Test
    fun softDeviceIsNullWithoutAReportedTargetWhenTheModelHasMultipleVariants() = runRealTimeTest {
        // Without a device-reported build target, platformioTarget may be disambiguate()'s arbitrary pick — it
        // must not choose between rows whose SoftDevices differ.
        val repo = ambiguousRepository()

        val hardware = repo.getDeviceHardwareByModel(hwModel = 9, target = null).getOrNull()

        assertEquals(null, hardware?.softDeviceVariant, "an ambiguous model must not resolve from a guessed target")
    }

    @Test
    fun softDeviceTreatsABlankReportedTargetAsAbsent() = runRealTimeTest {
        val repo = ambiguousRepository()

        val hardware = repo.getDeviceHardwareByModel(hwModel = 9, target = "").getOrNull()

        assertEquals(null, hardware?.softDeviceVariant)
    }

    @Test
    fun softDeviceIsNullWhenTheValueIsUnrecognised() = runRealTimeTest {
        val repo = nrfRepository(nrfHardware(softDevice = "6.1.2"))

        val hardware = repo.getDeviceHardwareByModel(hwModel = 9, target = "rak4631").getOrNull()

        assertEquals(null, hardware?.softDeviceVariant, "an unknown SoftDevice string must not map to an image")
    }
}

class DeviceHardwareRefreshGateTest {
    private val gate = DeviceHardwareRefreshGate(retryIntervalMs = 100, successTtlMs = 1_000)

    @Test
    fun freshCacheNeedsNoRefresh() {
        assertFalse(gate.shouldRefresh(nowMs = 0, forceRefresh = false, cacheNeedsRefresh = false))
    }

    @Test
    fun failedAttemptIsThrottledUntilRetryInterval() {
        assertTrue(gate.shouldRefresh(nowMs = 0, forceRefresh = false, cacheNeedsRefresh = true))
        gate.recordAttempt(0)

        assertFalse(gate.shouldRefresh(nowMs = 99, forceRefresh = false, cacheNeedsRefresh = true))
        assertTrue(gate.shouldRefresh(nowMs = 100, forceRefresh = false, cacheNeedsRefresh = true))
    }

    @Test
    fun successfulCatalogIsAuthoritativeForTtl() {
        gate.recordAttempt(0)
        gate.recordSuccess(10)

        assertFalse(gate.shouldRefresh(nowMs = 1_009, forceRefresh = false, cacheNeedsRefresh = true))
        assertTrue(gate.shouldRefresh(nowMs = 1_010, forceRefresh = false, cacheNeedsRefresh = true))
    }

    @Test
    fun forceRefreshAlwaysBypassesGate() {
        gate.recordAttempt(100)
        gate.recordSuccess(100)

        assertTrue(gate.shouldRefresh(nowMs = 101, forceRefresh = true, cacheNeedsRefresh = true))
    }
}
