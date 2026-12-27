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
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.room3.Room
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import okio.ByteString.Companion.encodeUtf8
import okio.FileSystem
import okio.IOException
import okio.Path
import org.meshtastic.core.common.util.nowMillis
import org.meshtastic.core.data.datasource.FakeNodeInfoReadDataSource
import org.meshtastic.core.database.DatabaseManager
import org.meshtastic.core.database.DatabaseProvider
import org.meshtastic.core.database.MeshtasticDatabase
import org.meshtastic.core.database.MeshtasticDatabase.Companion.configureCommon
import org.meshtastic.core.database.MeshtasticDatabaseConstructor
import org.meshtastic.core.database.buildDbName
import org.meshtastic.core.database.di.DatabaseDataStore
import org.meshtastic.core.database.di.asDatabaseDataStore
import org.meshtastic.core.di.CoroutineDispatchers
import org.meshtastic.core.model.InterfaceId
import org.meshtastic.core.model.MeshLog
import org.meshtastic.core.model.ReceiveSession
import org.meshtastic.core.repository.MeshLogCleanupPolicy
import org.meshtastic.core.repository.MeshLogPrefs
import org.meshtastic.core.repository.MeshLogRetention
import org.meshtastic.core.service.MeshLogCleanup
import org.meshtastic.core.testing.prefs.FakeMeshLogPrefs
import org.meshtastic.proto.Data
import org.meshtastic.proto.FromRadio
import org.meshtastic.proto.MeshPacket
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.hours
import kotlin.uuid.Uuid

class ClearEveryRadioLogTest {
    private val testDispatcher = UnconfinedTestDispatcher()
    private val dispatchers = CoroutineDispatchers(testDispatcher, testDispatcher, testDispatcher)
    private val dir = FileSystem.SYSTEM_TEMPORARY_DIRECTORY / "clearEveryRadio-${Uuid.random()}"
    private val storeScope = CoroutineScope(SupervisorJob() + testDispatcher)
    private val preferences =
        PreferenceDataStoreFactory.createWithPath(scope = storeScope) { dir / "test.preferences_pb" }

    private val logPrefs = FakeMeshLogPrefs()

    @AfterTest
    fun tearDown() = runTest(testDispatcher) {
        storeScope.coroutineContext[Job]?.cancelAndJoin()
        FileSystem.SYSTEM.deleteRecursively(dir)
    }

    @Test
    fun `clearing every radio empties closed databases and keeps their nodes and messages`() = runTest(testDispatcher) {
        storeThreeRadios()
        val lastUsed = radioFiles().map { longPreferencesKey("db_last_used:" + it.name.removeSuffix(".db")) }
        preferences.edit { prefs -> lastUsed.forEach { prefs[it] = 1L } }

        withRadioC { repositoryOf(it).deleteAllOfEveryRadio() }

        val after = preferences.data.first()
        assertEquals(2, lastUsed.count { after[it] == 1L }, "clearing a closed database is not a use of it")
        assertEquals(List(3) { logTables.map { 0L } }, radioFiles().map { it.count(logTables) })
        assertEquals(List(3) { keep.map { 1L } }, radioFiles().map { it.count(keep) })
    }

    @Test
    fun `turning logging off and on again still finishes the clear the app died in`() = runTest(testDispatcher) {
        storeThreeRadios()
        logPrefs.setLoggingEnabled(false)

        withRadioC(failure = CancellationException("the app died")) {
            assertFailsWith<CancellationException> { repositoryOf(it).deleteAllOfEveryRadio() }
        }
        logPrefs.setLoggingEnabled(true)
        logPrefs.setRetentionDays(MeshLogRetention.KEEP_FOREVER)
        assertNextCleanupClearsWhatIsLeft()
    }

    @Test
    fun `finishing Clear Logs in a database that could not open keeps the packets logged since`() =
        runTest(testDispatcher) {
            storeThreeRadios()
            logPrefs.requestClear()

            withRadioC(failure = IllegalStateException("cannot open")) {
                repositoryOf(it).deleteAllOfEveryRadio()
                val newer = LOG.copy(uuid = "newer", received_date = nowMillis + 1.hours.inWholeMilliseconds)
                repositoryOf(it).insert(newer)
            }
            assertNextCleanupClearsWhatIsLeft(newer = 1)
        }

    @Test
    fun `a radio in use only while the others were listed is cleared by the next cleanup`() = runTest(testDispatcher) {
        storeThreeRadios()
        logPrefs.requestClear()

        withRadioC { manager ->
            val switchingMeanwhile =
                object : DatabaseProvider by manager {
                    override suspend fun withEachOtherDb(block: suspend (MeshtasticDatabase) -> Unit): Boolean {
                        manager.switchActiveDatabase("radioB")
                        return manager.withEachOtherDb(block).also { manager.switchActiveDatabase("radioC") }
                    }
                }
            repositoryOf(switchingMeanwhile).deleteAllOfEveryRadio()
        }
        assertNextCleanupClearsWhatIsLeft()
    }

    @Test
    fun `clearing every radio still deletes when the preferences cannot be read`() = runTest(testDispatcher) {
        storeThreeRadios()
        val unreadable =
            object : MeshLogPrefs by logPrefs {
                override suspend fun awaitCleanupPolicy(): MeshLogCleanupPolicy = throw IOException("cannot read")
            }

        withRadioC { repositoryOf(it, unreadable).deleteAllOfEveryRadio() }

        assertEquals(List(3) { logTables.map { 0L } }, radioFiles().map { it.count(logTables) })
    }

    /** The radio in use holds [newer] packets logged since the clear. */
    private suspend fun assertNextCleanupClearsWhatIsLeft(newer: Long = 0) {
        val inUse = buildDbName("radioC")
        val expected = radioFiles().map { file -> logTables.map { if (inUse in file.name) newer else 0L } }
        assertEquals(1, radioFiles().zip(expected).count { (file, rows) -> file.count(logTables) != rows }, "logs left")

        withRadioC { MeshLogCleanup(repositoryOf(it), logPrefs).runOnce() }

        assertEquals(expected, radioFiles().map { it.count(logTables) })
        assertNull(logPrefs.awaitCleanupPolicy().unfinishedClearUpTo)
    }

    private suspend fun storeThreeRadios() {
        FileSystem.SYSTEM.createDirectories(dir)
        val manager = FileManager(preferences.asDatabaseDataStore(), dispatchers, dir)
        listOf("radioA", "radioB", "radioC").forEach { address ->
            manager.switchActiveDatabase(address)
            repositoryOf(manager).insert(LOG)
        }
        manager.close()
        radioFiles().forEach { file -> file.use { keep.forEach { insertRow(it) } } }
        assertEquals(List(3) { logTables.map { 1L } }, radioFiles().map { it.count(logTables) })
    }

    /** Runs [block] in a new app start connected to radioC. Opening the last other radio throws [failure]. */
    private suspend fun withRadioC(failure: Exception? = null, block: suspend (DatabaseManager) -> Unit) {
        val manager = FileManager(preferences.asDatabaseDataStore(), dispatchers, dir)
        manager.switchActiveDatabase("radioC")
        val current = buildDbName("radioC")
        if (failure != null) {
            manager.refused = radioFiles().map { it.name.removeSuffix(".db") }.last { it != current } to failure
        }
        block(manager)
        assertEquals("radioC", manager.currentAddress.value)
        manager.close()
    }

    private fun repositoryOf(databases: DatabaseProvider, prefs: MeshLogPrefs = logPrefs) = MeshLogRepositoryImpl(
        databases,
        dispatchers,
        prefs,
        FakeNodeInfoReadDataSource(),
    )

    private fun radioFiles() = FileSystem.SYSTEM.list(dir).filter { it.name.endsWith(".db") && "default" !in it.name }

    private fun <T> Path.use(block: SQLiteConnection.() -> T): T {
        val connection = BundledSQLiteDriver().open(toString())
        return try {
            connection.block()
        } finally {
            connection.close()
        }
    }

    private fun Path.count(tables: List<String>): List<Long> = use {
        tables.map { table ->
            prepare("SELECT count(*) FROM $table").use {
                it.step()
                it.getLong(0)
            }
        }
    }

    /** Fills every column of one new row, whatever the schema version calls them. */
    private fun SQLiteConnection.insertRow(table: String) {
        val columns = buildList {
            prepare("PRAGMA table_info($table)").use { while (it.step()) add("`${it.getText(1)}`") }
        }
        prepare("INSERT INTO $table (${columns.joinToString()}) VALUES (${columns.joinToString { "1" }})").use {
            it.step()
        }
    }

    private class FileManager(
        datastore: DatabaseDataStore,
        private val dispatchers: CoroutineDispatchers,
        private val dir: Path,
    ) : DatabaseManager(datastore, dispatchers) {
        override fun databaseDirectory(): Path = dir

        override fun databaseFileFor(dbName: String): Path = dir / "$dbName.db"

        override fun applyPendingRestore(dbName: String) = Unit

        /** Virtual time runs ahead of Room's own threads. */
        override val withDbTimeoutMillis: Long = 0

        override fun createPoolLane(): CoroutineDispatcher = dispatchers.io

        override fun schedulePostSwitchMaintenance(dbName: String, db: MeshtasticDatabase) = Unit

        var refused: Pair<String, Exception>? = null

        override fun buildDatabase(dbName: String): MeshtasticDatabase {
            refused?.let { (name, failure) -> if (name == dbName) throw failure }
            return Room.databaseBuilder<MeshtasticDatabase>(databaseFileFor(dbName).toString()) {
                MeshtasticDatabaseConstructor.initialize()
            }
                .configureCommon()
                .setDriver(BundledSQLiteDriver())
                .build()
        }
    }

    private companion object {
        val logTables = listOf("log", "rx_session")
        val keep = listOf("nodes", "packet")
        val LOG =
            MeshPacket.Builder()
                .also { it.id = 5 }
                .also { it.decoded = Data.Builder().also { data -> data.payload = "hi".encodeUtf8() }.build() }
                .build()
                .let { packet ->
                    MeshLog(
                        "one",
                        "Packet",
                        1_700_000_000_000,
                        "",
                        7,
                        1,
                        FromRadio.Builder().also { it.packet = packet }.build(),
                        session = ReceiveSession(1_600_000_000_000, InterfaceId.TCP, 7, null, "test"),
                    )
                }
    }
}
