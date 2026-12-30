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
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okio.FileSystem
import okio.Path
import org.meshtastic.core.database.MeshtasticDatabase.Companion.configureCommon
import org.meshtastic.core.database.di.DatabaseDataStore
import org.meshtastic.core.database.di.asDatabaseDataStore
import org.meshtastic.core.di.CoroutineDispatchers
import java.io.IOException
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlin.uuid.Uuid

/**
 * Storage identity follows the existence of the backing database file: a failed deletion that leaves the file intact
 * keeps the identity so pending recovery obligations still apply on reopen, while a confirmed deletion mints a new
 * identity for a recreated database.
 */
class DatabaseManagerStorageIdentityJvmTest {

    private val testDispatcher = UnconfinedTestDispatcher()
    private lateinit var tmpDir: Path
    private lateinit var persistentDir: Path
    private lateinit var dataStoreScope: CoroutineScope
    private lateinit var datastore: DatabaseDataStore
    private lateinit var dispatchers: CoroutineDispatchers

    @BeforeTest
    fun setUp() {
        tmpDir = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "storageIdentity-${Uuid.random()}"
        persistentDir = tmpDir / "databases"
        FileSystem.SYSTEM.createDirectories(persistentDir)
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

    @Test
    fun `a database whose deletion leaves the file intact keeps its storage identity`() = runTest(testDispatcher) {
        val manager = PersistentIdentityManager(datastore, dispatchers, persistentDir)
        manager.leaveFilesOnDelete = true
        try {
            manager.switchActiveDatabase("addrA")
            val first = manager.currentDb.value
            val fileName = buildDbName("addrA")
            val dbFile = persistentDir / "$fileName.db"
            assertTrue(FileSystem.SYSTEM.exists(dbFile), "precondition: the backing database file exists")

            manager.switchActiveDatabase("addrB")
            datastore.edit { it[intPreferencesKey(DatabaseConstants.CACHE_LIMIT_KEY)] = 1 }
            manager.cacheLimit.first { it == 1 }
            manager.debugEnforceCacheLimit()

            assertTrue(FileSystem.SYSTEM.exists(dbFile), "the failed deletion leaves the database file")
            assertEquals(listOf(fileName), manager.deletedDatabaseNames)
            assertEquals(0L, manager.retirementRevision)
            assertTrue(manager.isIdentityLive(first.storageIdentity), "a retained database file is not retired")

            manager.switchActiveDatabase("addrA")
            val reopened = manager.currentDb.value
            assertEquals(
                first.storageIdentity,
                reopened.storageIdentity,
                "a retained database keeps the identity its pending obligations are bound to",
            )
        } finally {
            manager.close()
            runCurrent()
        }
    }

    @Test
    fun `a successfully deleted database gets a new storage identity when recreated`() = runTest(testDispatcher) {
        val manager = PersistentIdentityManager(datastore, dispatchers, persistentDir)
        try {
            manager.switchActiveDatabase("addrA")
            val first = manager.currentDb.value
            val fileName = buildDbName("addrA")
            val dbFile = persistentDir / "$fileName.db"
            assertTrue(FileSystem.SYSTEM.exists(dbFile), "precondition: the backing database file exists")

            manager.switchActiveDatabase("addrB")
            datastore.edit { it[intPreferencesKey(DatabaseConstants.CACHE_LIMIT_KEY)] = 1 }
            manager.cacheLimit.first { it == 1 }
            manager.debugEnforceCacheLimit()

            assertFalse(FileSystem.SYSTEM.exists(dbFile), "the evicted database file is removed")
            assertEquals(listOf(fileName), manager.deletedDatabaseNames)
            assertEquals(1L, manager.retirementRevision)
            assertFalse(manager.isIdentityLive(first.storageIdentity))

            manager.switchActiveDatabase("addrA")
            val reopened = manager.currentDb.value
            assertNotEquals(
                first.storageIdentity,
                reopened.storageIdentity,
                "a recreated database is a new storage incarnation",
            )
            assertEquals(1L, manager.retirementRevision)
            assertTrue(manager.isIdentityLive(reopened.storageIdentity))
        } finally {
            manager.close()
            runCurrent()
        }
    }

    @Test
    fun `a marker cleanup failure after deletion retires the identity and recreates a different one`() =
        runTest(testDispatcher) {
            val manager = PersistentIdentityManager(datastore, dispatchers, persistentDir)
            manager.failClearCorruptMark = true
            try {
                manager.switchActiveDatabase("addrA")
                val first = manager.currentDb.value
                val fileName = buildDbName("addrA")
                val dbFile = persistentDir / "$fileName.db"
                assertTrue(FileSystem.SYSTEM.exists(dbFile), "precondition: the backing database file exists")

                manager.switchActiveDatabase("addrB")
                datastore.edit { it[intPreferencesKey(DatabaseConstants.CACHE_LIMIT_KEY)] = 1 }
                manager.cacheLimit.first { it == 1 }
                manager.debugEnforceCacheLimit()

                assertFalse(FileSystem.SYSTEM.exists(dbFile), "the evicted database file is removed")
                assertEquals(listOf(fileName), manager.deletedDatabaseNames)
                assertEquals(1L, manager.retirementRevision)
                assertFalse(manager.isIdentityLive(first.storageIdentity))

                manager.failClearCorruptMark = false
                manager.switchActiveDatabase("addrA")
                val reopened = manager.currentDb.value
                assertNotEquals(first.storageIdentity, reopened.storageIdentity)
                assertEquals(1L, manager.retirementRevision)
                assertFalse(manager.isIdentityLive(first.storageIdentity))
                assertTrue(manager.isIdentityLive(reopened.storageIdentity))
            } finally {
                manager.failClearCorruptMark = false
                manager.close()
                runCurrent()
            }
        }

    @Test
    fun `switching away or closing a still-valid cached database does not retire it`() = runTest(testDispatcher) {
        val manager = PersistentIdentityManager(datastore, dispatchers, persistentDir)
        try {
            manager.switchActiveDatabase("addrA")
            val first = manager.currentDb.value
            val fileName = buildDbName("addrA")
            manager.switchActiveDatabase("addrB")
            assertEquals(0L, manager.retirementRevision, "a transient switch must not retire the prior storage")

            manager.closeCachedForTest(fileName)
            assertTrue(FileSystem.SYSTEM.exists(persistentDir / "$fileName.db"), "the closed database file remains")
            assertEquals(0L, manager.retirementRevision, "closing a still-valid file must not retire its storage")
            assertTrue(manager.isIdentityLive(first.storageIdentity))

            manager.switchActiveDatabase("addrA")
            assertEquals(first.storageIdentity, manager.currentDb.value.storageIdentity)
            assertEquals(0L, manager.retirementRevision)
        } finally {
            manager.close()
            runCurrent()
        }
    }

    @Test
    fun `moving a corrupt database aside retires its old storage identity`() = runTest(testDispatcher) {
        val manager = PersistentIdentityManager(datastore, dispatchers, persistentDir)
        try {
            manager.switchActiveDatabase("addrA")
            val first = manager.currentDb.value
            val fileName = buildDbName("addrA")
            manager.switchActiveDatabase("addrB")
            manager.closeCachedForTest(fileName)
            manager.markCorruptForTest(fileName)

            manager.switchActiveDatabase("addrA")

            val recreated = manager.currentDb.value
            assertNotEquals(first.storageIdentity, recreated.storageIdentity)
            assertEquals(1L, manager.retirementRevision)
            assertFalse(manager.isIdentityLive(first.storageIdentity))
            assertTrue(manager.isIdentityLive(recreated.storageIdentity))
            assertTrue(
                FileSystem.SYSTEM.list(persistentDir).any { it.name.startsWith("$fileName.db.corrupt-") },
                "the corrupt database files move aside",
            )
        } finally {
            manager.close()
            runCurrent()
        }
    }

    @Test
    fun `applying a staged restore retires the replaced storage identity`() = runTest(testDispatcher) {
        val manager = PersistentIdentityManager(datastore, dispatchers, persistentDir)
        manager.applyStagedRestores = true
        try {
            val fileName = buildDbName("addrA")
            val dbFile = persistentDir / "$fileName.db"
            val oldIdentity = manager.identityFor(fileName)
            val backup = tmpDir / "restore-source.db"
            createValidDatabaseFile(backup)
            FileSystem.SYSTEM.copy(backup, DatabaseBackup.stagedPath(dbFile))

            manager.switchActiveDatabase("addrA")

            assertNotEquals(oldIdentity, manager.currentDb.value.storageIdentity)
            assertEquals(1L, manager.retirementRevision)
            assertFalse(manager.isIdentityLive(oldIdentity))
            assertTrue(manager.isIdentityLive(manager.currentDb.value.storageIdentity))
            assertFalse(FileSystem.SYSTEM.exists(DatabaseBackup.stagedPath(dbFile)))
        } finally {
            manager.close()
            runCurrent()
        }
    }

    @Test
    fun `discarding an invalid staged restore keeps the existing storage identity`() = runTest(testDispatcher) {
        val manager = PersistentIdentityManager(datastore, dispatchers, persistentDir)
        manager.applyStagedRestores = true
        try {
            val fileName = buildDbName("addrA")
            val dbFile = persistentDir / "$fileName.db"
            val existingIdentity = manager.identityFor(fileName)
            val staged = DatabaseBackup.stagedPath(dbFile)
            FileSystem.SYSTEM.write(staged) { writeUtf8("not a database") }

            manager.switchActiveDatabase("addrA")

            assertEquals(existingIdentity, manager.currentDb.value.storageIdentity)
            assertEquals(0L, manager.retirementRevision)
            assertTrue(manager.isIdentityLive(existingIdentity))
            assertFalse(FileSystem.SYSTEM.exists(staged))
        } finally {
            manager.close()
            runCurrent()
        }
    }

    private suspend fun createValidDatabaseFile(file: Path) {
        FileSystem.SYSTEM.createDirectories(file.parent!!)
        val database =
            Room.databaseBuilder<MeshtasticDatabase>(
                name = file.toString(),
                factory = { MeshtasticDatabaseConstructor.initialize() },
            )
                .configureCommon()
                .setDriver(BundledSQLiteDriver())
                .build()
        try {
            database.nodeInfoDao().getMyNodeEntity()
        } finally {
            database.close()
        }
    }

    private class PersistentIdentityManager(
        datastore: DatabaseDataStore,
        private val testDispatchers: CoroutineDispatchers,
        private val persistentDir: Path,
    ) : DatabaseManager(datastore, testDispatchers) {
        var leaveFilesOnDelete = false
        var applyStagedRestores = false
        var failClearCorruptMark = false
        val deletedDatabaseNames = mutableListOf<String>()
        val retirementRevision: Long
            get() = storageRetirementRevision.value

        fun identityFor(dbName: String): String = backingStorageIdentity(dbName)

        fun isIdentityLive(identity: String): Boolean = isStorageIdentityLive(identity)

        fun markCorruptForTest(dbName: String) = markCorrupt(dbName)

        suspend fun closeCachedForTest(dbName: String) = closeCachedDatabase(dbName)

        override fun applyPendingRestore(dbName: String) {
            if (applyStagedRestores) super.applyPendingRestore(dbName)
        }

        override fun clearCorruptMark(dbName: String) {
            if (failClearCorruptMark) throw IOException("corrupt marker cleanup failed")
            super.clearCorruptMark(dbName)
        }

        override fun buildDatabase(dbName: String): MeshtasticDatabase = Room.databaseBuilder<MeshtasticDatabase>(
            name = (persistentDir / "$dbName.db").toString(),
            factory = { MeshtasticDatabaseConstructor.initialize() },
        )
            .configureCommon()
            .setDriver(BundledSQLiteDriver())
            .build()
            .also { it.storageIdentity = backingStorageIdentity(dbName) }

        override fun databaseDirectory(): Path = persistentDir

        override fun databaseFileFor(dbName: String): Path = persistentDir / "$dbName.db"

        override fun createPoolLane(): CoroutineDispatcher = testDispatchers.io

        override fun schedulePostSwitchMaintenance(dbName: String, db: MeshtasticDatabase) = Unit

        override fun deleteDatabaseFiles(dbName: String) {
            deletedDatabaseNames += dbName
            if (leaveFilesOnDelete) return
            listOf("$dbName.db", "$dbName.db-wal", "$dbName.db-shm", "$dbName.db-journal").forEach { fileName ->
                FileSystem.SYSTEM.delete(persistentDir / fileName, mustExist = false)
            }
        }
    }
}
