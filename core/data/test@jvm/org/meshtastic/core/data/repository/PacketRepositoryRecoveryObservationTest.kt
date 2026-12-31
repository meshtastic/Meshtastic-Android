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

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.paging.PagingDataEvent
import androidx.paging.PagingDataPresenter
import androidx.paging.cachedIn
import kotlinx.atomicfu.atomic
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.transform
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import okio.ByteString.Companion.toByteString
import okio.FileSystem
import okio.IOException
import org.meshtastic.core.database.DatabaseManager
import org.meshtastic.core.database.DatabaseProvider
import org.meshtastic.core.database.MeshtasticDatabase
import org.meshtastic.core.database.buildDbName
import org.meshtastic.core.database.di.DatabaseDataStore
import org.meshtastic.core.database.di.asDatabaseDataStore
import org.meshtastic.core.database.entity.ContactSettings
import org.meshtastic.core.database.getInMemoryDatabaseBuilder
import org.meshtastic.core.di.CoroutineDispatchers
import org.meshtastic.core.model.DataPacket
import org.meshtastic.core.model.Message
import org.meshtastic.core.model.MessageStatus
import org.meshtastic.core.model.Node
import org.meshtastic.proto.PortNum
import org.meshtastic.proto.User
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.uuid.Uuid
import org.meshtastic.core.database.entity.Packet as RoomPacket

class PacketRepositoryRecoveryObservationTest {

    private val testDispatcher = UnconfinedTestDispatcher()
    private val dispatchers = CoroutineDispatchers(main = testDispatcher, io = testDispatcher, default = testDispatcher)
    private val dir = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "pagerRecovery-${Uuid.random()}"
    private val storeScope = CoroutineScope(SupervisorJob() + testDispatcher)
    private val preferences by lazy {
        FileSystem.SYSTEM.createDirectories(dir)
        PreferenceDataStoreFactory.createWithPath(scope = storeScope) { dir / "test.preferences_pb" }
    }

    @AfterTest
    fun tearDown() = runTest(testDispatcher) {
        storeScope.coroutineContext[Job]?.cancelAndJoin()
        if (FileSystem.SYSTEM.exists(dir)) FileSystem.SYSTEM.deleteRecursively(dir)
    }

    @Test
    fun `a paging request stops after three no-value recovery replacements and waits for a new database`() =
        runTest(testDispatcher) {
            val manager = newManager()
            val provider = ManagedSettingsProvider(manager) { true }
            val repository = PacketRepositoryImpl(provider, dispatchers)
            val cachingJob = Job()
            val cachingScope = CoroutineScope(testDispatcher + cachingJob)
            val presenter = RecordingPresenter()
            var collector: Job? = null
            var failureFallback: Deferred<List<Message>>? = null
            try {
                manager.switchActiveDatabase("addrA")
                val buildsBefore = manager.built.size
                collector = launchPagedCollector(repository, cachingScope, presenter)
                runCurrent()

                assertEquals(1, provider.queryAttempts.value)
                assertEquals(1, provider.liveLatches.value)
                repeat(3) {
                    testDispatcher.scheduler.advanceTimeBy(RECOVERY_TIMEOUT_MS)
                    runCurrent()
                }
                assertEquals(3, manager.built.size - buildsBefore, "the no-value budget permits three replacements")
                assertEquals(4, provider.queryAttempts.value)
                assertEquals(1, provider.observeCalls.value)
                assertEquals(1, provider.liveLatches.value)

                // Register the next-empty waiter before the fourth timeout so the failure fallback is
                // matched by presented content and the latch closing, not by a history index marker.
                val fallbackPage =
                    async(start = CoroutineStart.UNDISPATCHED) {
                        presenter.presentations.first { it.isEmpty() }
                    }
                failureFallback = fallbackPage
                testDispatcher.scheduler.advanceTimeBy(RECOVERY_TIMEOUT_MS)
                runCurrent()
                runBlocking {
                    withTimeout(5_000L) {
                        provider.liveLatches.first { it == 0 }
                        fallbackPage.await()
                    }
                }

                assertEquals(
                    3,
                    manager.built.size - buildsBefore,
                    "the fourth no-value latch terminates instead of replacing the pool again",
                )
                assertEquals(4, provider.queryAttempts.value)
                assertEquals(1, provider.observeCalls.value)
                assertEquals(0, provider.liveLatches.value)
                assertTrue(presenter.snapshots.value.isEmpty())

                repeat(2) {
                    testDispatcher.scheduler.advanceTimeBy(RECOVERY_TIMEOUT_MS)
                    runCurrent()
                }
                assertEquals(4, provider.queryAttempts.value, "no retry occurs until a new database publication")
                assertEquals(3, manager.built.size - buildsBefore)
            } finally {
                failureFallback?.cancel()
                collector?.cancelAndJoin()
                cachingJob.cancelAndJoin()
                manager.close()
            }
        }

    @Test
    fun `a wedged settings pool recovers through the same observation into the replacement filtered page`() =
        runTest(testDispatcher) {
            val addrAName = buildDbName("addrA")
            var addrABuilds = 0
            val manager = newManager { name, db ->
                if (name == addrAName) {
                    addrABuilds += 1
                    if (addrABuilds == 2) {
                        seedDatabase(
                            db,
                            filteringDisabled = true,
                            messages = listOf("a normal" to false, "a filtered" to true),
                        )
                    }
                }
            }
            manager.switchActiveDatabase("addrA")
            val wedged = manager.currentDb.value
            val buildsBefore = manager.built.size
            val provider = ManagedSettingsProvider(manager) { database -> database === wedged }
            val repository = PacketRepositoryImpl(provider, dispatchers)
            val cachingJob = Job()
            val cachingScope = CoroutineScope(testDispatcher + cachingJob)
            val presenter = RecordingPresenter()
            var collector: Job? = null
            try {
                collector = launchPagedCollector(repository, cachingScope, presenter)
                runCurrent()
                assertEquals(1, provider.queryAttempts.value)
                assertEquals(1, provider.liveLatches.value)

                testDispatcher.scheduler.advanceTimeBy(RECOVERY_TIMEOUT_MS)
                runCurrent()
                presenter.awaitPresentedContent(listOf("a filtered", "a normal"))

                assertEquals(1, manager.built.size - buildsBefore)
                assertEquals(1, provider.observeCalls.value)
                assertEquals(2, provider.queryAttempts.value)
                assertEquals(1, provider.liveLatches.value)

                repository.savePacket(0, CONTACT, textPacket(3, "a live"), 3L)
                presenter.awaitPresentedContent(listOf("a live", "a filtered", "a normal"))
                assertEquals(1, provider.observeCalls.value)
            } finally {
                collector?.cancelAndJoin()
                cachingJob.cancelAndJoin()
                manager.close()
            }
        }

    @Test
    fun `a first settings value resets the no-value recovery budget for a later pool`() = runTest(testDispatcher) {
        val addrAName = buildDbName("addrA")
        val addrBName = buildDbName("addrB")
        var addrABuilds = 0
        val manager = newManager { name, db ->
            if (name == addrAName) {
                addrABuilds += 1
                if (addrABuilds == 2) {
                    seedDatabase(db, filteringDisabled = false, messages = listOf("a healthy" to false))
                }
            }
        }
        manager.switchActiveDatabase("addrA")
        val wedgedA = manager.currentDb.value
        var stallB = false
        val provider =
            ManagedSettingsProvider(manager) { database ->
                database === wedgedA || (stallB && manager.nameOf(database) == addrBName)
            }
        val repository = PacketRepositoryImpl(provider, dispatchers)
        val cachingJob = Job()
        val cachingScope = CoroutineScope(testDispatcher + cachingJob)
        val presenter = RecordingPresenter()
        var collector: Job? = null
        var failureFallback: Deferred<List<Message>>? = null
        try {
            collector = launchPagedCollector(repository, cachingScope, presenter)
            runCurrent()
            testDispatcher.scheduler.advanceTimeBy(RECOVERY_TIMEOUT_MS)
            runCurrent()
            presenter.awaitPresentedContent(listOf("a healthy"))
            assertEquals(2, addrABuilds)
            assertEquals(1, provider.observeCalls.value)
            assertEquals(2, provider.queryAttempts.value)

            val buildsBeforeB = manager.built.size
            stallB = true
            manager.switchActiveDatabase("addrB")
            provider.awaitQueryAttemptsBlocking(3)

            repeat(3) {
                testDispatcher.scheduler.advanceTimeBy(RECOVERY_TIMEOUT_MS)
                runCurrent()
            }
            assertEquals(
                4,
                manager.built.size - buildsBeforeB,
                "the reset budget allows one initial pool and three no-value replacements; " +
                    "addrBName=$addrBName before=$buildsBeforeB built=${manager.built.map { it.first }} " +
                    "attempts=${provider.queryAttempts.value} observe=${provider.observeCalls.value}",
            )
            assertEquals(6, provider.queryAttempts.value)
            assertEquals(1, provider.observeCalls.value)
            assertEquals(1, provider.liveLatches.value)

            // Register the next-empty waiter before the fourth timeout so the failure fallback is
            // matched by presented content and the latch closing, not by a history index marker.
            val fallbackPage =
                async(start = CoroutineStart.UNDISPATCHED) {
                    presenter.presentations.first { it.isEmpty() }
                }
            failureFallback = fallbackPage
            testDispatcher.scheduler.advanceTimeBy(RECOVERY_TIMEOUT_MS)
            runCurrent()
            runBlocking {
                withTimeout(5_000L) {
                    provider.liveLatches.first { it == 0 }
                    fallbackPage.await()
                }
            }

            assertEquals(
                4,
                manager.built.size - buildsBeforeB,
                "the fourth no-value latch terminates without replacing",
            )
            assertEquals(6, provider.queryAttempts.value)
            assertEquals(1, provider.observeCalls.value)
            assertEquals(0, provider.liveLatches.value)
            assertTrue(presenter.snapshots.value.isEmpty())
        } finally {
            failureFallback?.cancel()
            collector?.cancelAndJoin()
            cachingJob.cancelAndJoin()
            manager.close()
        }
    }

    @Test
    fun `a transient settings failure retries the same database and presents its rows`() = runTest(testDispatcher) {
        val addrAName = buildDbName("addrA")
        val manager = newManager { name, db ->
            if (name == addrAName) {
                seedDatabase(
                    db,
                    filteringDisabled = false,
                    messages = listOf("a normal" to false, "a filtered" to true),
                )
            }
        }
        manager.switchActiveDatabase("addrA")
        val provider =
            FailingSettingsProvider(manager) { _, attempt ->
                if (attempt == 1) IOException("transient settings query failure") else null
            }
        val repository = PacketRepositoryImpl(provider, dispatchers)
        val cachingJob = Job()
        val cachingScope = CoroutineScope(testDispatcher + cachingJob)
        val presenter = RecordingPresenter()
        var collector: Job? = null
        try {
            collector = launchPagedCollector(repository, cachingScope, presenter)
            runCurrent()
            assertEquals(1, provider.queryAttempts.value)
            assertTrue(presenter.snapshots.value.isEmpty(), "a failed settings read must present no rows")

            testDispatcher.scheduler.advanceTimeBy(SETTINGS_RETRY_DELAY_MS)
            runCurrent()

            presenter.awaitPresentedContent(listOf("a normal"))
            assertEquals(2, provider.queryAttempts.value)
        } finally {
            collector?.cancelAndJoin()
            cachingJob.cancelAndJoin()
            manager.close()
        }
    }

    @Test
    fun `a persistent transient settings failure stops retrying until another database is published`() =
        runTest(testDispatcher) {
            val addrAName = buildDbName("addrA")
            val addrBName = buildDbName("addrB")
            val manager = newManager { name, db ->
                when (name) {
                    addrAName -> seedDatabase(db, filteringDisabled = false, messages = listOf("a normal" to false))
                    addrBName -> seedDatabase(db, filteringDisabled = false, messages = listOf("b normal" to false))
                }
            }
            manager.switchActiveDatabase("addrA")
            val provider =
                FailingSettingsProvider(manager) { database, _ ->
                    if (manager.nameOf(database) == addrAName) {
                        IOException("persistent settings query failure")
                    } else {
                        null
                    }
                }
            val repository = PacketRepositoryImpl(provider, dispatchers)
            val cachingJob = Job()
            val cachingScope = CoroutineScope(testDispatcher + cachingJob)
            val presenter = RecordingPresenter()
            var collector: Job? = null
            try {
                collector = launchPagedCollector(repository, cachingScope, presenter)
                runCurrent()
                assertEquals(1, provider.queryAttempts.value)

                repeat(SETTINGS_RETRY_ATTEMPTS + 1) {
                    testDispatcher.scheduler.advanceTimeBy(SETTINGS_RETRY_DELAY_MS)
                    runCurrent()
                }
                assertEquals(
                    1 + SETTINGS_RETRY_ATTEMPTS,
                    provider.queryAttempts.value,
                    "the initial failure and the bounded retries stop without a spin",
                )
                assertTrue(presenter.snapshots.value.isEmpty())

                testDispatcher.scheduler.advanceTimeBy(SETTINGS_RETRY_DELAY_MS * 10)
                runCurrent()
                assertEquals(
                    1 + SETTINGS_RETRY_ATTEMPTS,
                    provider.queryAttempts.value,
                    "an exhausted retry budget waits for another database publication",
                )

                manager.switchActiveDatabase("addrB")
                runCurrent()
                presenter.awaitPresentedContent(listOf("b normal"))
            } finally {
                collector?.cancelAndJoin()
                cachingJob.cancelAndJoin()
                manager.close()
            }
        }

    @Test
    fun `an exhausted settings wait reobserves a database after a conflated A to B to A publication`() =
        runTest(testDispatcher) {
            val addrAName = buildDbName("addrA")
            val addrBName = buildDbName("addrB")
            val manager = newManager { name, db ->
                when (name) {
                    addrAName -> seedDatabase(db, filteringDisabled = false, messages = listOf("a old" to false))
                    addrBName -> seedDatabase(db, filteringDisabled = false, messages = listOf("b normal" to false))
                }
            }
            manager.switchActiveDatabase("addrA")
            val dbA = manager.currentDb.value
            var failA = true
            val failingProvider =
                FailingSettingsProvider(manager) { database, _ ->
                    if (failA && database === dbA) IOException("persistent settings query failure") else null
                }
            val provider = HeldPublicationProvider(failingProvider)
            val repository = PacketRepositoryImpl(provider, dispatchers)
            val cachingJob = Job()
            val cachingScope = CoroutineScope(testDispatcher + cachingJob)
            val presenter = RecordingPresenter()
            var collector: Job? = null
            try {
                collector = launchPagedCollector(repository, cachingScope, presenter)
                runCurrent()
                assertEquals(1, failingProvider.queryAttempts.value)

                repeat(SETTINGS_RETRY_ATTEMPTS) {
                    testDispatcher.scheduler.advanceTimeBy(SETTINGS_RETRY_DELAY_MS)
                    runCurrent()
                }
                assertEquals(1 + SETTINGS_RETRY_ATTEMPTS, failingProvider.queryAttempts.value)
                assertEquals(1 + SETTINGS_RETRY_ATTEMPTS, failingProvider.attemptsFor(dbA))

                testDispatcher.scheduler.advanceTimeBy(SETTINGS_RETRY_DELAY_MS * 10)
                runCurrent()
                assertEquals(
                    1 + SETTINGS_RETRY_ATTEMPTS,
                    failingProvider.queryAttempts.value,
                    "an exhausted failure stays quiet without a database publication",
                )

                runBlocking {
                    dbA.packetDao()
                        .upsertContactSettings(
                            listOf(ContactSettings(contact_key = CONTACT, filteringDisabled = true)),
                        )
                    dbA.packetDao()
                        .insert(
                            RoomPacket(
                                uuid = 0L,
                                myNodeNum = 0,
                                port_num = PortNum.TEXT_MESSAGE_APP.value,
                                contact_key = CONTACT,
                                received_time = 10L,
                                read = true,
                                data = textPacket(10, "a fresh filtered"),
                                packetId = 10,
                                filtered = true,
                                messageText = "a fresh filtered",
                            ),
                        )
                }
                failA = false
                manager.switchActiveDatabase("addrB")
                manager.switchActiveDatabase("addrA")

                provider.releaseConflatedPublication()
                runCurrent()
                assertEquals(
                    1 + SETTINGS_RETRY_ATTEMPTS + 1,
                    failingProvider.attemptsFor(dbA),
                    "the fast flip back to A starts a fresh settings observation",
                )
                presenter.awaitPresentedContent(listOf("a fresh filtered", "a old"))
            } finally {
                collector?.cancelAndJoin()
                cachingJob.cancelAndJoin()
                manager.close()
            }
        }

    @Test
    fun `a terminal settings failure during a conflated publication recovers the current database immediately`() =
        runTest(testDispatcher) {
            val addrAName = buildDbName("addrA")
            val addrBName = buildDbName("addrB")
            val manager = newManager { name, db ->
                when (name) {
                    addrAName ->
                        seedDatabase(
                            db,
                            filteringDisabled = false,
                            messages = listOf("a normal" to false, "a filtered" to true),
                        )

                    addrBName -> seedDatabase(db, filteringDisabled = false, messages = listOf("b normal" to false))
                }
            }
            manager.switchActiveDatabase("addrA")
            val dbA = manager.currentDb.value
            val provider = ConflatedSettingsFailureProvider(manager)
            val repository = PacketRepositoryImpl(provider, dispatchers)
            val cachingJob = Job()
            val cachingScope = CoroutineScope(testDispatcher + cachingJob)
            val presenter = RecordingPresenter()
            var collector: Job? = null
            try {
                collector = launchPagedCollector(repository, cachingScope, presenter)
                runCurrent()
                presenter.awaitPresentedContent(listOf("a normal"))

                // Change A's stored filter while its first settings read is parked after serving its value.
                // The recovered page can only show the filtered row after A is observed again.
                runBlocking {
                    dbA.packetDao()
                        .upsertContactSettings(
                            listOf(ContactSettings(contact_key = CONTACT, filteringDisabled = true)),
                        )
                }
                manager.switchActiveDatabase("addrB")
                manager.switchActiveDatabase("addrA")
                provider.releaseConflatedPublication()
                provider.failRead()
                runCurrent()

                presenter.awaitPresentedContent(listOf("a filtered", "a normal"))
                assertEquals(2, provider.queryAttempts.value)
            } finally {
                collector?.cancelAndJoin()
                cachingJob?.cancelAndJoin()
                manager.close()
            }
        }

    @Test
    fun `a stalled returning pager visit recovers the pool and presents the replacement filter`() =
        runTest(testDispatcher) {
            val addrAName = buildDbName("addrA")
            var addrABuilds = 0
            val manager = newManager { name, db ->
                if (name == addrAName) {
                    addrABuilds += 1
                    if (addrABuilds == 1) {
                        seedDatabase(
                            db,
                            filteringDisabled = false,
                            messages = listOf("a normal" to false, "a filtered" to true),
                        )
                    } else {
                        seedDatabase(
                            db,
                            filteringDisabled = true,
                            messages = listOf("a recovered normal" to false, "a recovered filtered" to true),
                        )
                    }
                }
            }
            manager.switchActiveDatabase("addrA")
            val originalA = manager.currentDb.value
            val dbB = getInMemoryDatabaseBuilder().build()
            val providerJob = SupervisorJob()
            val providerScope = CoroutineScope(providerJob + testDispatcher)
            val provider =
                ConflatedPagerProvider(manager, providerScope) { database, attempt ->
                    database === originalA && attempt >= 2
                }
            val repository = PacketRepositoryImpl(provider, dispatchers)
            val cachingJob = Job()
            val cachingScope = CoroutineScope(testDispatcher + cachingJob)
            val presenter = RecordingPresenter()
            var collector: Job? = null
            try {
                collector = launchPagedCollector(repository, cachingScope, presenter)
                runCurrent()
                presenter.awaitPresentedContent(listOf("a normal"))
                val buildsBefore = manager.built.size

                provider.publishPagerDatabase(dbB)
                runCurrent()
                presenter.awaitPresentedContent(emptyList())
                assertEquals(0, provider.attemptsFor(dbB), "the settings observer conflated the B visit")

                provider.publishPagerDatabase(originalA)
                runCurrent()
                presenter.awaitPresentedContent(emptyList())
                provider.awaitAttemptsBlocking(originalA, 2)

                testDispatcher.scheduler.advanceTimeBy(RECOVERY_TIMEOUT_MS - 1)
                runCurrent()
                assertEquals(
                    buildsBefore,
                    manager.built.size,
                    "the returning visit read must stay bounded until the watchdog deadline",
                )

                testDispatcher.scheduler.advanceTimeBy(1)
                runCurrent()
                presenter.awaitPresentedContent(listOf("a recovered filtered", "a recovered normal"))
                assertEquals(buildsBefore + 1, manager.built.size)

                testDispatcher.scheduler.advanceTimeBy(RECOVERY_TIMEOUT_MS * 2)
                runCurrent()
                assertEquals(
                    buildsBefore + 1,
                    manager.built.size,
                    "a served replacement pool must remain current without another recovery",
                )
            } finally {
                providerJob.cancelAndJoin()
                collector?.cancelAndJoin()
                cachingJob.cancelAndJoin()
                dbB.close()
                manager.close()
            }
        }

    @Test
    fun `a stalled returning pager visit stops after the shared recovery budget and resumes on publication`() =
        runTest(testDispatcher) {
            val addrAName = buildDbName("addrA")
            val addrBName = buildDbName("addrB")
            val manager = newManager { name, db ->
                when (name) {
                    addrAName -> seedDatabase(db, filteringDisabled = false, messages = listOf("a normal" to false))

                    addrBName ->
                        seedDatabase(
                            db,
                            filteringDisabled = true,
                            messages = listOf("b normal" to false, "b filtered" to true),
                        )
                }
            }
            manager.switchActiveDatabase("addrA")
            val originalA = manager.currentDb.value
            val dbB = getInMemoryDatabaseBuilder().build()
            val providerJob = SupervisorJob()
            val providerScope = CoroutineScope(providerJob + testDispatcher)
            val provider =
                ConflatedPagerProvider(manager, providerScope) { database, attempt ->
                    if (manager.nameOf(database) == addrAName) {
                        database !== originalA || attempt >= 2
                    } else {
                        false
                    }
                }
            val repository = PacketRepositoryImpl(provider, dispatchers)
            val cachingJob = Job()
            val cachingScope = CoroutineScope(testDispatcher + cachingJob)
            val presenter = RecordingPresenter()
            var collector: Job? = null
            var fallbackPage: Deferred<List<Message>>? = null
            try {
                collector = launchPagedCollector(repository, cachingScope, presenter)
                runCurrent()
                presenter.awaitPresentedContent(listOf("a normal"))
                val buildsBefore = manager.built.size

                provider.publishPagerDatabase(dbB)
                runCurrent()
                presenter.awaitPresentedContent(emptyList())
                assertEquals(0, provider.attemptsFor(dbB), "the settings observer conflated the B visit")

                provider.publishPagerDatabase(originalA)
                runCurrent()
                presenter.awaitPresentedContent(emptyList())
                provider.awaitAttemptsBlocking(originalA, 2)

                testDispatcher.scheduler.advanceTimeBy(RECOVERY_TIMEOUT_MS)
                runCurrent()
                assertEquals(
                    1,
                    manager.built.size - buildsBefore,
                    "the stalled returning visit triggers the first recovery replacement",
                )

                repeat(2) {
                    testDispatcher.scheduler.advanceTimeBy(RECOVERY_TIMEOUT_MS)
                    runCurrent()
                }
                assertEquals(
                    3,
                    manager.built.size - buildsBefore,
                    "the shared request budget permits three replacements total",
                )
                provider.awaitActiveReadsBlocking(1)

                val fallback =
                    async(start = CoroutineStart.UNDISPATCHED) {
                        presenter.presentations.first { it.isEmpty() }
                    }
                fallbackPage = fallback
                testDispatcher.scheduler.advanceTimeBy(RECOVERY_TIMEOUT_MS)
                runCurrent()
                runBlocking { withTimeout(5_000L) { fallback.await() } }
                provider.awaitActiveReadsBlocking(0)
                assertEquals(
                    3,
                    manager.built.size - buildsBefore,
                    "the fourth stalled visit terminates instead of replacing the pool again",
                )
                assertTrue(presenter.snapshots.value.isEmpty())

                repeat(2) {
                    testDispatcher.scheduler.advanceTimeBy(RECOVERY_TIMEOUT_MS)
                    runCurrent()
                }
                assertEquals(
                    3,
                    manager.built.size - buildsBefore,
                    "an exhausted settings wait retries only after a new database publication",
                )

                manager.switchActiveDatabase("addrB")
                runCurrent()
                presenter.awaitPresentedContent(listOf("b filtered", "b normal"))
            } finally {
                fallbackPage?.cancel()
                providerJob.cancelAndJoin()
                collector?.cancelAndJoin()
                cachingJob.cancelAndJoin()
                dbB.close()
                manager.close()
            }
        }

    @Test
    fun `cancelling a stalled returning pager visit does not recover the pool`() = runTest(testDispatcher) {
        val addrAName = buildDbName("addrA")
        val manager = newManager { name, db ->
            if (name == addrAName) {
                seedDatabase(db, filteringDisabled = false, messages = listOf("a normal" to false))
            }
        }
        manager.switchActiveDatabase("addrA")
        val originalA = manager.currentDb.value
        val dbB = getInMemoryDatabaseBuilder().build()
        val providerJob = SupervisorJob()
        val providerScope = CoroutineScope(providerJob + testDispatcher)
        val provider =
            ConflatedPagerProvider(manager, providerScope) { database, attempt ->
                database === originalA && attempt >= 2
            }
        val repository = PacketRepositoryImpl(provider, dispatchers)
        val cachingJob = Job()
        val cachingScope = CoroutineScope(testDispatcher + cachingJob)
        val presenter = RecordingPresenter()
        var collector: Job? = null
        try {
            collector = launchPagedCollector(repository, cachingScope, presenter)
            runCurrent()
            presenter.awaitPresentedContent(listOf("a normal"))
            val buildsBefore = manager.built.size

            provider.publishPagerDatabase(dbB)
            runCurrent()
            presenter.awaitPresentedContent(emptyList())
            provider.publishPagerDatabase(originalA)
            runCurrent()
            presenter.awaitPresentedContent(emptyList())
            provider.awaitAttemptsBlocking(originalA, 2)

            collector?.cancelAndJoin()
            cachingJob.cancelAndJoin()
            provider.awaitActiveReadsBlocking(0)
            testDispatcher.scheduler.advanceTimeBy(RECOVERY_TIMEOUT_MS * 2)
            runCurrent()
            assertEquals(
                buildsBefore,
                manager.built.size,
                "cancelling the paging request must disarm the returning watchdog",
            )
        } finally {
            providerJob.cancelAndJoin()
            collector?.cancelAndJoin()
            cachingJob.cancelAndJoin()
            dbB.close()
            manager.close()
        }
    }

    @Test
    fun `a database switch during the retry delay cancels the replaced database retry`() = runTest(testDispatcher) {
        val addrAName = buildDbName("addrA")
        val addrBName = buildDbName("addrB")
        val manager = newManager { name, db ->
            when (name) {
                addrAName -> seedDatabase(db, filteringDisabled = false, messages = listOf("a normal" to false))
                addrBName -> seedDatabase(db, filteringDisabled = false, messages = listOf("b normal" to false))
            }
        }
        manager.switchActiveDatabase("addrA")
        val dbA = manager.currentDb.value
        val provider =
            FailingSettingsProvider(manager) { database, _ ->
                if (manager.nameOf(database) == addrAName) {
                    IOException("transient settings query failure")
                } else {
                    null
                }
            }
        val repository = PacketRepositoryImpl(provider, dispatchers)
        val cachingJob = Job()
        val cachingScope = CoroutineScope(testDispatcher + cachingJob)
        val presenter = RecordingPresenter()
        var collector: Job? = null
        try {
            collector = launchPagedCollector(repository, cachingScope, presenter)
            runCurrent()
            assertEquals(1, provider.attemptsFor(dbA))

            manager.switchActiveDatabase("addrB")
            runCurrent()
            presenter.awaitPresentedContent(listOf("b normal"))

            testDispatcher.scheduler.advanceTimeBy(SETTINGS_RETRY_DELAY_MS * 10)
            runCurrent()
            assertEquals(1, provider.attemptsFor(dbA), "the replaced database must not be retried after a switch")
            assertEquals(1, provider.attemptsFor(manager.currentDb.value))
        } finally {
            collector?.cancelAndJoin()
            cachingJob.cancelAndJoin()
            manager.close()
        }
    }

    private fun newManager(onBuild: (String, MeshtasticDatabase) -> Unit = { _, _ -> }): TestDatabases =
        TestDatabases(preferences.asDatabaseDataStore(), dispatchers, onBuild)

    private fun seedDatabase(
        db: MeshtasticDatabase,
        filteringDisabled: Boolean,
        messages: List<Pair<String, Boolean>>,
    ) {
        runBlocking {
            db.packetDao()
                .upsertContactSettings(
                    listOf(ContactSettings(contact_key = CONTACT, filteringDisabled = filteringDisabled)),
                )
            messages.forEachIndexed { index, (text, filtered) ->
                db.packetDao()
                    .insert(
                        RoomPacket(
                            uuid = 0L,
                            myNodeNum = 0,
                            port_num = PortNum.TEXT_MESSAGE_APP.value,
                            contact_key = CONTACT,
                            received_time = (index + 1).toLong(),
                            read = true,
                            data = textPacket(index + 1, text),
                            packetId = index + 1,
                            filtered = filtered,
                            messageText = text,
                        ),
                    )
            }
        }
    }

    private fun CoroutineScope.launchPagedCollector(
        repository: PacketRepositoryImpl,
        cachingScope: CoroutineScope,
        presenter: RecordingPresenter,
    ): Job = launch(testDispatcher) {
        repository
            .getMessagesFromPaged(CONTACT, showFiltered = false, getNode = ::testNode)
            .cachedIn(cachingScope)
            .collect { presenter.collectFrom(it) }
    }

    /**
     * Blocks the test scheduler so real Room work can finish without advancing the manager's virtual watchdog. The wait
     * is a content predicate on the settled snapshot, not an event-history index or count.
     */
    private fun RecordingPresenter.awaitPresentedContent(texts: List<String>): List<Message> = runBlocking {
        try {
            withTimeout(5_000L) {
                snapshots.first { page -> page.map { it.text } == texts }
            }
        } catch (timeout: TimeoutCancellationException) {
            throw AssertionError(
                "timed out waiting for $texts; latest=${snapshots.value.map { it.text }}",
                timeout,
            )
        }
    }

    private class RecordingPresenter : PagingDataPresenter<Message>(EmptyCoroutineContext) {
        private val _snapshots = MutableStateFlow<List<Message>>(emptyList())
        val snapshots: StateFlow<List<Message>> = _snapshots

        val presentations = MutableSharedFlow<List<Message>>(extraBufferCapacity = 64)

        override suspend fun presentPagingDataEvent(event: PagingDataEvent<Message>) {
            val items = snapshot().items
            _snapshots.value = items
            presentations.emit(items)
        }
    }

    /**
     * Mirrors a conflated publication while a settings read is parked after its first value: the wrapper withholds the
     * intermediate B from both currentDb and observeCurrentDb, and [releaseConflatedPublication] advances only the
     * revision for the same final A. The parked read then fails terminally through [failRead], and a later observation
     * reads the database normally.
     */
    private class ConflatedSettingsFailureProvider(private val manager: TestDatabases) : DatabaseProvider by manager {
        private val publishedDb = MutableStateFlow(manager.currentDb.value)
        private val publishedRevision = MutableStateFlow(manager.currentDbRevision.value)
        private val failGate = CompletableDeferred<Unit>()
        private var failNextRead = true
        val queryAttempts = atomic(0)

        override val currentDb: StateFlow<MeshtasticDatabase> = publishedDb
        override val currentDbRevision: StateFlow<Long> = publishedRevision

        fun releaseConflatedPublication() {
            publishedDb.value = manager.currentDb.value
            publishedRevision.value = manager.currentDbRevision.value
        }

        fun failRead() {
            failGate.complete(Unit)
        }

        override fun <T> observeCurrentDb(name: String?, query: (MeshtasticDatabase) -> Flow<T>): Flow<T> =
            publishedDb.flatMapLatest { database ->
                flow {
                    queryAttempts.incrementAndGet()
                    if (failNextRead) {
                        failNextRead = false
                        emitAll(
                            query(database).transform { value ->
                                emit(value)
                                failGate.await()
                                throw IllegalStateException(
                                    "the settings read failed during the conflated publication",
                                )
                            },
                        )
                    } else {
                        emitAll(query(database))
                    }
                }
            }
    }

    /**
     * Mirrors a collector suspended while A to B to A happens: the wrapper never publishes the intermediate B, and at
     * [releaseConflatedPublication] only the advanced revision reveals that the final A was republished.
     */
    private class HeldPublicationProvider(private val inner: DatabaseProvider) : DatabaseProvider by inner {
        private val publishedDb = MutableStateFlow(inner.currentDb.value)
        private val publishedRevision = MutableStateFlow(inner.currentDbRevision.value)
        override val currentDb: StateFlow<MeshtasticDatabase> = publishedDb
        override val currentDbRevision: StateFlow<Long> = publishedRevision

        fun releaseConflatedPublication() {
            publishedDb.value = inner.currentDb.value
            publishedRevision.value = inner.currentDbRevision.value
        }
    }

    /**
     * Splits the pager's active database from the database observed by settings so a test can publish an intermediate
     * pager visit the settings observer conflates, while the real [TestDatabases] provider still owns first-emission
     * recovery and the request's shared recovery budget. Manager database publications, including replacement pools,
     * still reach the pager view.
     */
    private class ConflatedPagerProvider(
        private val manager: TestDatabases,
        scope: CoroutineScope,
        private val stallRead: (MeshtasticDatabase, Int) -> Boolean,
    ) : DatabaseProvider by manager {
        private val pagerDb = MutableStateFlow(manager.currentDb.value)
        override val currentDb: StateFlow<MeshtasticDatabase> = pagerDb
        private val attempts = MutableStateFlow<Map<MeshtasticDatabase, Int>>(emptyMap())
        private val activeReads = MutableStateFlow(0)

        init {
            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                manager.currentDb.collect { database -> pagerDb.value = database }
            }
        }

        fun publishPagerDatabase(database: MeshtasticDatabase) {
            pagerDb.value = database
        }

        fun attemptsFor(database: MeshtasticDatabase): Int = attempts.value[database] ?: 0

        fun awaitAttemptsBlocking(database: MeshtasticDatabase, count: Int) {
            runBlocking {
                withTimeout(5_000L) {
                    attempts.first { counts -> (counts[database] ?: 0) >= count }
                }
            }
        }

        fun awaitActiveReadsBlocking(count: Int) {
            runBlocking { withTimeout(5_000L) { activeReads.first { it == count } } }
        }

        override fun <T> observeFirstEmissionOn(
            database: MeshtasticDatabase,
            name: String?,
            query: (MeshtasticDatabase) -> Flow<T>,
        ): Flow<T> = manager.observeFirstEmissionOn(database, name) { db ->
            flow {
                activeReads.update { it + 1 }
                try {
                    var attempt = 0
                    attempts.update { counts ->
                        attempt = (counts[db] ?: 0) + 1
                        counts + (db to attempt)
                    }
                    if (stallRead(db, attempt)) {
                        awaitCancellation()
                    } else {
                        emitAll(query(db))
                    }
                } finally {
                    activeReads.update { it - 1 }
                }
            }
        }
    }

    private class ManagedSettingsProvider(
        private val manager: TestDatabases,
        private val stall: (MeshtasticDatabase) -> Boolean,
    ) : DatabaseProvider by manager {
        val observeCalls = atomic(0)
        val queryAttempts = MutableStateFlow(0)
        val liveLatches = MutableStateFlow(0)

        fun awaitQueryAttemptsBlocking(count: Int) {
            runBlocking { withTimeout(5_000L) { queryAttempts.first { it >= count } } }
        }

        override fun <T> observeCurrentDb(name: String?, query: (MeshtasticDatabase) -> Flow<T>): Flow<T> {
            observeCalls.incrementAndGet()
            return manager.observeCurrentDb(name) { db ->
                flow {
                    queryAttempts.update { it + 1 }
                    liveLatches.update { it + 1 }
                    try {
                        if (stall(db)) {
                            // Production invokes the query before its watchdog can stall the latch;
                            // keep that database registration while replacing the read with a stall.
                            query(db)
                            awaitCancellation()
                        } else {
                            emitAll(query(db))
                        }
                    } finally {
                        liveLatches.update { it - 1 }
                    }
                }
            }
        }
    }

    private class TestDatabases(
        datastore: DatabaseDataStore,
        private val testDispatchers: CoroutineDispatchers,
        private val onBuild: (String, MeshtasticDatabase) -> Unit = { _, _ -> },
    ) : DatabaseManager(datastore, testDispatchers) {
        val built = mutableListOf<Pair<String, MeshtasticDatabase>>()
        var recoveryClockMillis = 0L

        fun nameOf(database: MeshtasticDatabase): String? = built.firstOrNull { it.second === database }?.first

        override fun buildDatabase(dbName: String): MeshtasticDatabase =
            getInMemoryDatabaseBuilder().build().also { database ->
                built += dbName to database
                onBuild(dbName, database)
            }

        override fun applyPendingRestore(dbName: String) = Unit

        override fun schedulePostSwitchMaintenance(dbName: String, db: MeshtasticDatabase) = Unit

        override suspend fun probeDatabaseOpen(database: MeshtasticDatabase) = Unit

        override suspend fun isWriteLockHeldElsewhere(database: MeshtasticDatabase): Boolean = false

        /** Real Room writes can outlast virtual time; leave them unbounded like the manager test fixture. */
        override val withDbTimeoutMillis: Long = 0

        override fun createPoolLane(): CoroutineDispatcher = testDispatchers.io

        override fun markCorrupt(dbName: String) = Unit

        override fun isMarkedCorrupt(dbName: String): Boolean = false

        override fun clearCorruptMark(dbName: String) = Unit

        override fun recoveryNowMillis(): Long = recoveryClockMillis
    }

    /** Fails the selected settings observations with a transient error before the repository's query flow runs. */
    private class FailingSettingsProvider(
        private val manager: TestDatabases,
        private val failure: (MeshtasticDatabase, Int) -> Exception?,
    ) : DatabaseProvider by manager {
        val queryAttempts = atomic(0)
        private val attemptsByDatabase = MutableStateFlow<Map<MeshtasticDatabase, Int>>(emptyMap())

        fun attemptsFor(database: MeshtasticDatabase): Int = attemptsByDatabase.value[database] ?: 0

        override fun <T> observeCurrentDb(name: String?, query: (MeshtasticDatabase) -> Flow<T>): Flow<T> =
            manager.observeCurrentDb(name) { db ->
                flow {
                    val attempt = (attemptsByDatabase.value[db] ?: 0) + 1
                    attemptsByDatabase.update { it + (db to attempt) }
                    queryAttempts.incrementAndGet()
                    val error = failure(db, attempt)
                    if (error != null) {
                        // Invoke the repository's query builder so its observation records this database even
                        // though no settings latch starts for the failed read.
                        query(db)
                        throw error
                    }
                    emitAll(query(db))
                }
            }
    }

    private companion object {
        const val CONTACT = "0^all"

        /** Mirrors DatabaseManager.FLOW_FIRST_EMISSION_TIMEOUT_MS, which is internal to core/database. */
        const val RECOVERY_TIMEOUT_MS = 45_000L

        /** Mirrors PacketRepositoryImpl.SETTINGS_RETRY_DELAY_MS, private to the repository. */
        const val SETTINGS_RETRY_DELAY_MS = 500L

        /** Mirrors PacketRepositoryImpl.MAX_SETTINGS_RETRY_ATTEMPTS. */
        const val SETTINGS_RETRY_ATTEMPTS = 3

        fun textPacket(id: Int, text: String) = DataPacket(
            from = "!aaaa0001",
            to = "^all",
            bytes = text.encodeToByteArray().toByteString(),
            dataType = PortNum.TEXT_MESSAGE_APP.value,
            id = id,
            status = MessageStatus.RECEIVED,
        )

        fun testNode(id: String?) = Node(num = 0, user = User.Builder().also { wb -> wb.id = id.orEmpty() }.build())
    }
}
