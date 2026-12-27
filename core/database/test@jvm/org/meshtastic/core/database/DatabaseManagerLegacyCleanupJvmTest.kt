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
package org.meshtastic.core.database

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okio.FileSystem
import okio.Path
import org.meshtastic.core.database.MeshtasticDatabase.Companion.configureCommon
import org.meshtastic.core.database.di.DatabaseDataStore
import org.meshtastic.core.database.di.asDatabaseDataStore
import org.meshtastic.core.di.CoroutineDispatchers
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.uuid.Uuid

/** Switching to a device database runs the real post-switch maintenance, which removes the legacy database once. */
class DatabaseManagerLegacyCleanupJvmTest {

    private lateinit var tmpDir: Path
    private lateinit var dbDir: Path
    private lateinit var dataStoreScope: CoroutineScope
    private lateinit var datastore: DatabaseDataStore
    private lateinit var dispatchers: CoroutineDispatchers
    private lateinit var testDispatcher: TestDispatcher

    @BeforeTest
    fun setUp() {
        tmpDir = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "legacyCleanup-${Uuid.random()}"
        dbDir = tmpDir / "databases"
        FileSystem.SYSTEM.createDirectories(dbDir)
        testDispatcher = UnconfinedTestDispatcher()
        dataStoreScope = CoroutineScope(SupervisorJob() + testDispatcher)
        datastore =
            PreferenceDataStoreFactory.createWithPath(
                scope = dataStoreScope,
                produceFile = { tmpDir / "test.preferences_pb" },
            )
                .asDatabaseDataStore()
        dispatchers = CoroutineDispatchers(testDispatcher, testDispatcher, testDispatcher)
    }

    @AfterTest
    fun tearDown() = runTest(testDispatcher) {
        dataStoreScope.coroutineContext[Job]?.cancelAndJoin()
        FileSystem.SYSTEM.deleteRecursively(tmpDir)
    }

    // Regression: the one-time legacy cleanup never running after a switch, leaving the pre-multi-device DB behind.
    @Test
    fun theLegacyDatabaseIsDeletedOnSwitchWhenTheCleanupFlagIsNotSet() = runTest(testDispatcher) {
        val legacyFile = dbDir / "${DatabaseConstants.LEGACY_DB_NAME}.db"
        FileSystem.SYSTEM.write(legacyFile) { writeUtf8("legacy") }
        val stagedRestore = DatabaseBackup.stagedPath(legacyFile)
        FileSystem.SYSTEM.write(stagedRestore) { writeUtf8("backup") }
        assertTrue(FileSystem.SYSTEM.exists(legacyFile), "precondition: legacy DB exists before the switch")
        val manager = MaintainedManager(datastore, dispatchers, dbDir)
        try {
            manager.switchActiveDatabase(ADDRESS)
            // The datastore and room do real I/O off the test scheduler, so wait in real time.
            withContext(Dispatchers.Default) {
                repeat(MAINTENANCE_POLLS) {
                    if (!FileSystem.SYSTEM.exists(stagedRestore)) return@withContext
                    delay(MAINTENANCE_POLL_MS)
                }
            }

            assertFalse(FileSystem.SYSTEM.exists(legacyFile), "legacy DB should be deleted after the switch")
            assertFalse(
                FileSystem.SYSTEM.exists(stagedRestore),
                "a restore for a deleted database should go with it",
            )
        } finally {
            manager.close()
            runCurrent()
        }
    }

    @Test
    fun aStagedRestoreStaysWhenItsDatabaseCannotBeDeleted() = runTest(testDispatcher) {
        val legacyFile = dbDir / "${DatabaseConstants.LEGACY_DB_NAME}.db"
        val stagedRestore = DatabaseBackup.stagedPath(legacyFile)
        FileSystem.SYSTEM.write(legacyFile) { writeUtf8("legacy") }
        FileSystem.SYSTEM.write(stagedRestore) { writeUtf8("backup") }
        val deletionTried = CompletableDeferred<Unit>()
        val manager = MaintainedManager(datastore, dispatchers, dbDir) { deletionTried.complete(Unit) }
        try {
            manager.switchActiveDatabase(ADDRESS)
            withContext(Dispatchers.Default) { withTimeout(5.seconds) { deletionTried.await() } }
        } finally {
            manager.close()
            runCurrent()
        }

        assertTrue(FileSystem.SYSTEM.exists(stagedRestore))
    }

    private class MaintainedManager(
        datastore: DatabaseDataStore,
        private val testDispatchers: CoroutineDispatchers,
        private val dbDir: Path,
        private val failDeletion: (() -> Unit)? = null,
    ) : DatabaseManager(datastore, testDispatchers) {
        override fun buildDatabase(dbName: String): MeshtasticDatabase = Room.databaseBuilder<MeshtasticDatabase>(
            name = (dbDir / "$dbName.db").toString(),
            factory = { MeshtasticDatabaseConstructor.initialize() },
        )
            .configureCommon()
            .setDriver(BundledSQLiteDriver())
            .build()

        override fun databaseDirectory(): Path = dbDir

        override fun databaseFileFor(dbName: String): Path = dbDir / "$dbName.db"

        override fun createPoolLane(): kotlinx.coroutines.CoroutineDispatcher = testDispatchers.io

        override fun applyPendingRestore(dbName: String) = Unit

        override fun deleteDatabaseFiles(dbName: String) {
            failDeletion?.let {
                return it()
            }
            listOf("$dbName.db", "$dbName.db-wal", "$dbName.db-shm", "$dbName.db-journal").forEach { fileName ->
                FileSystem.SYSTEM.delete(dbDir / fileName, mustExist = false)
            }
        }
    }

    private companion object {
        const val ADDRESS = "x0123456789ab"
        const val MAINTENANCE_POLLS = 50
        const val MAINTENANCE_POLL_MS = 100L
    }
}
