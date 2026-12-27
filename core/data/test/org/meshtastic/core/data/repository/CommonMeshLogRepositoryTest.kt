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

import androidx.room3.executeSQL
import androidx.room3.useWriterConnection
import androidx.sqlite.SQLiteException
import app.cash.turbine.test
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import okio.ByteString.Companion.toByteString
import org.meshtastic.core.common.util.MIN_PLAUSIBLE_EPOCH_SECONDS
import org.meshtastic.core.common.util.nowSeconds
import org.meshtastic.core.data.datasource.FakeNodeInfoReadDataSource
import org.meshtastic.core.database.DatabaseProvider
import org.meshtastic.core.database.MeshtasticDatabase
import org.meshtastic.core.database.entity.MyNodeEntity
import org.meshtastic.core.database.entity.TracerouteNodePositionEntity
import org.meshtastic.core.database.entity.asEntity
import org.meshtastic.core.database.isCorruptIndexException
import org.meshtastic.core.di.CoroutineDispatchers
import org.meshtastic.core.model.InterfaceId
import org.meshtastic.core.model.MeshLog
import org.meshtastic.core.model.ReceiveSession
import org.meshtastic.core.model.util.TELEMETRY_CHANNEL_COUNT
import org.meshtastic.core.model.util.TimeConstants
import org.meshtastic.core.model.util.adcVoltage
import org.meshtastic.core.model.util.oneWireTemperature
import org.meshtastic.core.repository.MeshLogRepository.Companion.DEFAULT_MAX_LOGS
import org.meshtastic.core.repository.MeshLogRetention
import org.meshtastic.core.testing.database.FakeDatabaseProvider
import org.meshtastic.core.testing.prefs.FakeMeshLogPrefs
import org.meshtastic.proto.Data
import org.meshtastic.proto.DeviceMetrics
import org.meshtastic.proto.EnvironmentMetrics
import org.meshtastic.proto.FromRadio
import org.meshtastic.proto.HostMetrics
import org.meshtastic.proto.LocalStats
import org.meshtastic.proto.MeshPacket
import org.meshtastic.proto.PortNum
import org.meshtastic.proto.Position
import org.meshtastic.proto.Telemetry
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import org.meshtastic.core.common.util.nowMillis as realNowMillis

abstract class CommonMeshLogRepositoryTest {

    protected lateinit var dbProvider: FakeDatabaseProvider
    protected lateinit var meshLogPrefs: FakeMeshLogPrefs
    protected lateinit var nodeInfoReadDataSource: FakeNodeInfoReadDataSource
    private val testDispatcher = UnconfinedTestDispatcher()
    private val dispatchers = CoroutineDispatchers(main = testDispatcher, io = testDispatcher, default = testDispatcher)

    protected lateinit var repository: MeshLogRepositoryImpl

    private val nowMillis = 1000000000L

    @BeforeTest
    fun setupRepo() {
        dbProvider = FakeDatabaseProvider()
        meshLogPrefs = FakeMeshLogPrefs()
        meshLogPrefs.setLoggingEnabled(true)
        nodeInfoReadDataSource = FakeNodeInfoReadDataSource()

        repository = MeshLogRepositoryImpl(dbProvider, dispatchers, meshLogPrefs, nodeInfoReadDataSource)
    }

    @AfterTest
    fun tearDown() {
        dbProvider.close()
    }

    @Test
    fun `parseTelemetryLog preserves zero temperature`() = runTest(testDispatcher) {
        val zeroTemp = 0.0f
        val telemetry =
            Telemetry.Builder()
                .also { wb ->
                    wb.environment_metrics =
                        EnvironmentMetrics.Builder().also { wb -> wb.temperature = zeroTemp }.build()
                }
                .build()

        val meshPacket =
            MeshPacket.Builder()
                .also { wb ->
                    wb.decoded =
                        Data.Builder()
                            .also { wb ->
                                wb.payload = telemetry.encode().toByteString()
                                wb.portnum = PortNum.TELEMETRY_APP
                            }
                            .build()
                }
                .build()

        val meshLog =
            MeshLog(
                uuid = "123",
                message_type = "telemetry",
                received_date = nowMillis,
                raw_message = "",
                fromNum = 0,
                portNum = PortNum.TELEMETRY_APP.value,
                fromRadio = FromRadio.Builder().also { wb -> wb.packet = meshPacket }.build(),
            )

        repository.insert(meshLog)

        val result = repository.getTelemetryFrom(0).first()

        assertNotNull(result)
        assertEquals(1, result.size)
        val resultMetrics = result[0].environment_metrics
        assertNotNull(resultMetrics)
        assertEquals(zeroTemp, resultMetrics.temperature ?: 0f, 0.01f)
    }

    @Test
    fun `deleteLogs redirects local node number to NODE_NUM_LOCAL`() = runTest(testDispatcher) {
        val localNodeNum = 999
        val port = PortNum.TEXT_MESSAGE_APP.value
        val myNodeEntity =
            MyNodeEntity(
                myNodeNum = localNodeNum,
                model = "model",
                firmwareVersion = "1.0",
                minAppVersion = 0,
                hasWifi = false,
            )
        nodeInfoReadDataSource.myNodeInfo.value = myNodeEntity

        val log =
            MeshLog(
                uuid = "123",
                message_type = "TEXT",
                received_date = nowMillis,
                raw_message = "",
                fromNum =
                0, // asEntity will map it if we pass localNodeNum to asEntity, but here we set it manually
                portNum = port,
                fromRadio =
                FromRadio.Builder()
                    .also { wb ->
                        wb.packet =
                            MeshPacket.Builder()
                                .also { wb ->
                                    wb.from = localNodeNum
                                    wb.decoded =
                                        Data.Builder()
                                            .also { wb -> wb.portnum = PortNum.TEXT_MESSAGE_APP }
                                            .build()
                                }
                                .build()
                    }
                    .build(),
            )
        repository.insert(log)

        // Verify it's there
        assertEquals(1, repository.getAllLogs().first().size)

        repository.deleteLogs(localNodeNum, port)

        val logs = repository.getAllLogs().first()
        assertTrue(logs.isEmpty())
    }

    @Test
    fun `getLogsOnPort returns the port's logs since a time from every node including the connected one`() =
        runTest(testDispatcher) {
            fun log(uuid: String, fromNum: Int, port: PortNum, receivedDate: Long) = MeshLog(
                uuid = uuid,
                message_type = "Packet",
                received_date = receivedDate,
                raw_message = "",
                fromNum = fromNum,
                portNum = port.value,
            )
            // The connected node's own packets are stored under NODE_NUM_LOCAL.
            repository.insert(log("local", MeshLog.NODE_NUM_LOCAL, PortNum.NEIGHBORINFO_APP, nowMillis))
            repository.insert(log("remote", 7, PortNum.NEIGHBORINFO_APP, nowMillis + 1))
            repository.insert(log("other-port", 7, PortNum.TRACEROUTE_APP, nowMillis + 2))
            repository.insert(log("too-old", 7, PortNum.NEIGHBORINFO_APP, nowMillis - 1))

            val logs = repository.getLogsOnPort(PortNum.NEIGHBORINFO_APP, sinceMillis = nowMillis).first()

            assertEquals(listOf("remote", "local"), logs.map { it.uuid })
        }

    @Test
    fun `deleteTelemetryLog deletes only the local node log behind that telemetry`() = runTest(testDispatcher) {
        val localNodeNum = 999
        nodeInfoReadDataSource.myNodeInfo.value =
            MyNodeEntity(
                myNodeNum = localNodeNum,
                model = "model",
                firmwareVersion = "1.0",
                minAppVersion = 0,
                hasWifi = false,
            )
        listOf(
            hostLog("older", MeshLog.NODE_NUM_LOCAL, uptime = 10, secondsAgo = 120),
            hostLog("newer", MeshLog.NODE_NUM_LOCAL, uptime = 20, secondsAgo = 60),
        )
            .forEach { repository.insert(it) }
        val shown =
            repository.getTelemetryFrom(localNodeNum).first().single { it.host_metrics?.uptime_seconds == 10 }

        repository.deleteTelemetryLog(localNodeNum, shown)

        assertEquals(listOf("newer"), repository.getAllLogs().first().map { it.uuid })
    }

    @Test
    fun `a telemetry history longer than the default limit can be read and deleted to its oldest reading`() =
        runTest(testDispatcher) {
            val count = DEFAULT_MAX_LOGS + 1
            val logs = (1..count).map { hostLog("log-$it", 7, uptime = it, secondsAgo = it) }
            dbProvider.currentDb.value.meshLogDao().insertAll(logs.map { it.asEntity() })

            val all = repository.getTelemetryFrom(7, maxItem = 2 * count).first { it.size == count }
            assertEquals((1..count).toList(), all.map { it.host_metrics?.uptime_seconds })

            repository.deleteTelemetryLog(7, all.last())
            assertEquals(count - 1, repository.getAllLogs(2 * count).first().size)
        }

    /** An open history adds new rows to what it holds, and has to notice when that is not all that changed. */
    @Test
    fun `an open telemetry history matches a fresh read after every kind of change`() = runTest(testDispatcher) {
        fun log(id: Int, secondsAgo: Int) = hostLog("log-$id", 7, uptime = id, secondsAgo = secondsAgo)
        (1..4).forEach { repository.insert(log(it, secondsAgo = 100 - it)) }
        suspend fun fresh() = repository.getTelemetryFrom(7, maxItem = 5).first()
        val changes: List<suspend () -> Unit> =
            listOf(
                { repository.insert(log(7, secondsAgo = 200)) },
                { repository.insert(log(5, secondsAgo = 50)) },
                { repository.insert(log(6, secondsAgo = 50)) },
                { repository.deleteLog("log-6") },
                { repository.deleteLog("log-3") },
                { repository.insert(log(8, secondsAgo = 10)) },
                { repository.deleteLogs(7, PortNum.TELEMETRY_APP.value) },
                { repository.insert(log(9, secondsAgo = 5)) },
            )

        repository.getTelemetryFrom(7, maxItem = 5).test {
            assertEquals(fresh(), awaitItem())
            changes.forEachIndexed { index, change ->
                val before = fresh()
                change()
                val after = fresh()
                if (after != before) assertEquals(after, awaitItem(), "after change $index")
            }
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `deleteTelemetryLog deletes a remote node log only when one matches`() = runTest(testDispatcher) {
        val remoteNodeNum = 4321
        listOf(
            hostLog("target", remoteNodeNum, uptime = 10, secondsAgo = 120),
            hostLog("other", remoteNodeNum, uptime = 20, secondsAgo = 60),
        )
            .forEach { repository.insert(it) }
        val shown =
            repository.getTelemetryFrom(remoteNodeNum).first().single { it.host_metrics?.uptime_seconds == 10 }
        val unstored = shown.newBuilder().also { wb -> wb.time = shown.time - 1 }.build()

        repository.deleteTelemetryLog(remoteNodeNum, unstored)
        assertEquals(setOf("target", "other"), repository.getAllLogs().first().map { it.uuid }.toSet())

        repository.deleteTelemetryLog(remoteNodeNum, shown)
        assertEquals(listOf("other"), repository.getAllLogs().first().map { it.uuid })
    }

    private fun hostLog(uuid: String, nodeNum: Int, uptime: Int, secondsAgo: Int) = telemetryLog(
        uuid = uuid,
        nodeNum = nodeNum,
        telemetry =
        Telemetry.Builder()
            .also { wb ->
                wb.time = nowSeconds.toInt() - secondsAgo
                wb.host_metrics = HostMetrics.Builder().also { it.uptime_seconds = uptime }.build()
            }
            .build(),
        receivedDate = nowMillis - secondsAgo * 1000L,
    )

    @Test
    fun `deleteLocalStatsLogs deletes only local stats telemetry`() = runTest(testDispatcher) {
        val nodeNum = 1234
        val localStatsLog =
            telemetryLog(
                uuid = "local-stats",
                nodeNum = nodeNum,
                telemetry =
                Telemetry.Builder()
                    .also { wb ->
                        wb.local_stats = LocalStats.Builder().also { wb -> wb.noise_floor = -112 }.build()
                    }
                    .build(),
                receivedDate = nowMillis + 3,
            )
        val deviceLog =
            telemetryLog(
                uuid = "device",
                nodeNum = nodeNum,
                telemetry =
                Telemetry.Builder()
                    .also { wb ->
                        wb.device_metrics = DeviceMetrics.Builder().also { wb -> wb.battery_level = 80 }.build()
                    }
                    .build(),
                receivedDate = nowMillis + 2,
            )
        val environmentLog =
            telemetryLog(
                uuid = "environment",
                nodeNum = nodeNum,
                telemetry =
                Telemetry.Builder()
                    .also { wb ->
                        wb.environment_metrics =
                            EnvironmentMetrics.Builder().also { wb -> wb.temperature = 21f }.build()
                    }
                    .build(),
                receivedDate = nowMillis + 1,
            )
        val localStatsRequestLog =
            telemetryLog(
                uuid = "local-stats-request",
                nodeNum = nodeNum,
                telemetry =
                Telemetry.Builder().also { wb -> wb.local_stats = LocalStats.Builder().build() }.build(),
                receivedDate = nowMillis,
                wantResponse = true,
            )

        listOf(localStatsLog, deviceLog, environmentLog, localStatsRequestLog).forEach { repository.insert(it) }

        repository.deleteLocalStatsLogs(nodeNum)

        val remainingIds = repository.getAllLogs().first().map { it.uuid }.toSet()
        assertEquals(setOf("device", "environment", "local-stats-request"), remainingIds)
    }

    @Test
    fun `deleteLogsOlderThan one hour sentinel keeps the last hour instead of wiping the table`() =
        runTest(testDispatcher) {
            val now = realNowMillis
            repository.insert(retentionLog("recent", now - 30.minutes.inWholeMilliseconds))
            repository.insert(retentionLog("stale", now - 2.hours.inWholeMilliseconds))

            repository.deleteLogsOlderThan(MeshLogRetention.ONE_HOUR)

            assertEquals(setOf("recent"), repository.getAllLogs().first().map { it.uuid }.toSet())
        }

    @Test
    fun `deleteLogsOlderThan keep forever sentinel deletes nothing`() = runTest(testDispatcher) {
        val now = realNowMillis
        repository.insert(retentionLog("ancient", now - 400.days.inWholeMilliseconds))
        repository.insert(retentionLog("recent", now))

        repository.deleteLogsOlderThan(MeshLogRetention.KEEP_FOREVER)

        assertEquals(setOf("ancient", "recent"), repository.getAllLogs().first().map { it.uuid }.toSet())
    }

    @Test
    fun `deleteLogsOlderThan trims to the configured day count`() = runTest(testDispatcher) {
        val now = realNowMillis
        repository.insert(retentionLog("within", now - 6.days.inWholeMilliseconds))
        repository.insert(retentionLog("outside", now - 8.days.inWholeMilliseconds))

        repository.deleteLogsOlderThan(7)

        assertEquals(setOf("within"), repository.getAllLogs().first().map { it.uuid }.toSet())
    }

    @Test
    fun `deleteLogsOlderThan removes a backlog in separate bounded writes`() = runTest(testDispatcher) {
        val now = realNowMillis
        val batch = MeshLogRepositoryImpl.RETENTION_DELETE_BATCH_SIZE
        val dao = dbProvider.currentDb.value.meshLogDao()
        dao.insertIgnore(
            List(batch * 2 + batch / 2) { retentionLog("stale-$it", now - 8.days.inWholeMilliseconds).asEntity() },
        )
        val recent = setOf("recent-0", "recent-1", "recent-2")
        dao.insertIgnore(recent.map { retentionLog(it, now - 6.days.inWholeMilliseconds).asEntity() })
        val rowsBeforeEachWrite = mutableListOf<Int>()
        dbProvider.beforeWithDb = { rowsBeforeEachWrite += dao.getAllLogsSnapshot().size }

        repository.deleteLogsOlderThan(7)

        val deletedPerWrite = (rowsBeforeEachWrite + dao.getAllLogsSnapshot().size).zipWithNext { a, b -> a - b }
        assertEquals(listOf(batch, batch, batch / 2), deletedPerWrite)
        assertEquals(recent, repository.getAllLogs().first().map { it.uuid }.toSet())
    }

    @Test
    fun `deleteLogsOlderThan cancelled during a batch finishes that batch and starts no other`() =
        runTest(testDispatcher) {
            val now = realNowMillis
            val batch = MeshLogRepositoryImpl.RETENTION_DELETE_BATCH_SIZE
            val dao = dbProvider.currentDb.value.meshLogDao()
            dao.insertIgnore(List(batch * 3) { retentionLog("stale-$it", now - 8.days.inWholeMilliseconds).asEntity() })
            // As in DatabaseManager.withDb, a batch that has started finishes even when its caller is cancelled.
            val startedBatchesFinish =
                object : DatabaseProvider by dbProvider {
                    override suspend fun <T> withDb(block: suspend (MeshtasticDatabase) -> T): T? =
                        withContext(NonCancellable) { dbProvider.withDb(block) }
                }
            val cancellable =
                MeshLogRepositoryImpl(startedBatchesFinish, dispatchers, meshLogPrefs, nodeInfoReadDataSource)
            var writes = 0
            lateinit var pass: Job
            dbProvider.beforeWithDb = {
                writes++
                pass.cancel()
            }
            pass = launch(start = CoroutineStart.LAZY) { cancellable.deleteLogsOlderThan(7) }

            pass.join()

            assertTrue(pass.isCancelled)
            assertEquals(1, writes)
            assertEquals(batch * 2, dao.getAllLogsSnapshot().size)
        }

    @Test
    fun `an entry that cannot be stored fails alone and the rest of its batch is stored`() = runTest(testDispatcher) {
        dbProvider.currentDb.value.useWriterConnection {
            it.executeSQL(
                "CREATE TRIGGER refuse BEFORE INSERT ON log WHEN NEW.uuid = 'bad' " +
                    "BEGIN SELECT RAISE(ABORT, 'no'); END",
            )
        }
        // Holds the first write open, so the others share the next batch.
        val gate = CompletableDeferred<Unit>()
        dbProvider.beforeWithDb = { gate.await() }
        val writes =
            listOf("open", "before", "bad", "after").map { uuid ->
                async { runCatching { repository.insert(retentionLog(uuid, nowMillis)) } }
            }
        runCurrent()
        gate.complete(Unit)

        assertEquals(listOf(true, true, false, true), writes.map { it.await().isSuccess })
        assertEquals(setOf("open", "before", "after"), repository.getAllLogs().first().map { it.uuid }.toSet())
    }

    /** A delete cannot remove a row an index has no entry for, so every retention pass failed and nothing aged out. */
    @Test
    fun `deleteLogsOlderThan rebuilds a log index missing entries and then trims`() = runTest(testDispatcher) {
        val now = realNowMillis
        val db = dbProvider.currentDb.value
        val dao = db.meshLogDao()
        db.writeBehindIndex("index_log_port_num") {
            dao.insertIgnore(listOf(retentionLog("outside", now - 8.days.inWholeMilliseconds).asEntity()))
            dao.insertIgnore(listOf(retentionLog("within", now - 6.days.inWholeMilliseconds).asEntity()))
        }
        val unrepaired = assertFailsWith<SQLiteException> { dao.deleteOlderThan(now, limit = 1) }
        assertTrue(isCorruptIndexException(unrepaired), "expected a corrupt index, got ${unrepaired.message}")

        repository.deleteLogsOlderThan(7)

        assertEquals(setOf("within"), repository.getAllLogs().first().map { it.uuid }.toSet())
    }

    /** Deleting a traceroute log also deletes its node positions, so their indices can fail the pass the same way. */
    @Test
    fun `deleteLogsOlderThan rebuilds an index of the positions a deleted log cascades into`() =
        runTest(testDispatcher) {
            val now = realNowMillis
            val db = dbProvider.currentDb.value
            val dao = db.meshLogDao()
            dao.insertIgnore(listOf(retentionLog("outside", now - 8.days.inWholeMilliseconds).asEntity()))
            db.writeBehindIndex("index_traceroute_node_position_request_id") {
                db.tracerouteNodePositionDao()
                    .insertAll(
                        listOf(
                            TracerouteNodePositionEntity(
                                logUuid = "outside",
                                requestId = 1,
                                nodeNum = 7,
                                position = Position.Builder().build(),
                            ),
                        ),
                    )
            }
            val unrepaired = assertFailsWith<SQLiteException> { dao.deleteOlderThan(now, limit = 1) }
            assertTrue(isCorruptIndexException(unrepaired), "expected a corrupt index, got ${unrepaired.message}")

            repository.deleteLogsOlderThan(7)

            assertEquals(emptyList(), dao.getAllLogsSnapshot().map { it.uuid })
            assertEquals(emptyList(), db.tracerouteNodePositionDao().getAllSnapshot())
        }

    /** A rebuild that outlasts the write timeout fails its caller, and the damaged index may be a later one. */
    @Test
    fun `deleteLogsOlderThan rebuilds the remaining indices when one rebuild fails`() = runTest(testDispatcher) {
        val now = realNowMillis
        val db = dbProvider.currentDb.value
        val dao = db.meshLogDao()
        db.writeBehindIndex("index_log_port_num") {
            dao.insertIgnore(listOf(retentionLog("outside", now - 8.days.inWholeMilliseconds).asEntity()))
        }
        var writes = 0
        // The first write is the delete that finds the damage; the second is the first index rebuild.
        dbProvider.beforeWithDb = { if (++writes == 2) error("rebuild timed out") }

        val failure = assertFailsWith<IllegalStateException> { repository.deleteLogsOlderThan(7) }
        dbProvider.beforeWithDb = {}

        assertEquals("rebuild timed out", failure.message)
        assertEquals(1, dao.deleteOlderThan(now, limit = 1))
    }

    /**
     * Runs [write] with [index] detached from the schema, then reattaches it, leaving the index without entries for the
     * rows written: the state a damaged file presents.
     */
    private suspend fun MeshtasticDatabase.writeBehindIndex(index: String, write: suspend () -> Unit) {
        useWriterConnection { connection ->
            connection.executeSQL("CREATE TEMP TABLE detached AS SELECT * FROM sqlite_master WHERE name = '$index'")
        }
        editSchema("DELETE FROM sqlite_master WHERE name = '$index'")
        write()
        editSchema("INSERT INTO sqlite_master SELECT * FROM temp.detached")
        useWriterConnection { connection -> connection.executeSQL("DROP TABLE temp.detached") }
    }

    private suspend fun MeshtasticDatabase.editSchema(sql: String) = useWriterConnection { connection ->
        connection.executeSQL("PRAGMA writable_schema = ON")
        connection.executeSQL(sql)
        connection.executeSQL("PRAGMA writable_schema = RESET")
    }

    /** Retention is measured against the real clock, so these rows are stamped relative to it. */
    @Test
    fun `getResponseLogs returns other nodes answers newest first without requests or our own logs`() =
        runTest(testDispatcher) {
            val telemetry = Telemetry.Builder().build()
            val logs =
                listOf(
                    telemetryLog("ours", MeshLog.NODE_NUM_LOCAL, telemetry, receivedDate = 400),
                    telemetryLog("request", 7, telemetry, receivedDate = 300, wantResponse = true),
                    telemetryLog("old answer", 7, telemetry, receivedDate = 100),
                    telemetryLog("new answer", 8, telemetry, receivedDate = 200),
                )
            dbProvider.currentDb.value.meshLogDao().insertIgnore(logs.map { it.asEntity() })

            val read = repository.getResponseLogs(PortNum.TELEMETRY_APP, maxItem = 10).first()

            assertEquals(listOf("new answer", "old answer"), read.map { it.uuid })
        }

    private fun retentionLog(uuid: String, receivedDate: Long) =
        MeshLog(uuid = uuid, message_type = "TEXT", received_date = receivedDate, raw_message = "")

    private fun connection(startedAt: Long) = ReceiveSession(startedAt, InterfaceId.TCP, 42, "2.7.0", "test")

    /** When the session each log names started, or null for a log that names none or one that is not stored. */
    private suspend fun sessionStartOfLogs(): Map<String, Long?> {
        val dao = dbProvider.currentDb.value.meshLogDao()
        val startedAt = dao.getSessions().associate { it.id to it.startedAt }
        return dao.getAllLogsSnapshot().associate { it.uuid to startedAt[it.sessionId] }
    }

    private suspend fun storedSessionStarts() =
        dbProvider.currentDb.value.meshLogDao().getSessions().map { it.startedAt }

    @Test
    fun `the logs of one connection share one stored session and another connection has its own`() =
        runTest(testDispatcher) {
            repository.insert(retentionLog("first", nowMillis).copy(session = connection(startedAt = 100)))
            repository.insert(retentionLog("second", nowMillis).copy(session = connection(startedAt = 100)))
            repository.insert(retentionLog("later", nowMillis).copy(session = connection(startedAt = 200)))
            repository.insert(retentionLog("none", nowMillis))

            assertEquals(listOf(100L, 200L), storedSessionStarts())
            assertEquals(
                mapOf("first" to 100L, "second" to 100L, "later" to 200L, "none" to null),
                sessionStartOfLogs(),
            )
        }

    @Test
    fun `a log written after Clear Logs in the same connection names a stored session`() = runTest(testDispatcher) {
        repository.insert(retentionLog("before", nowMillis).copy(session = connection(startedAt = 100)))
        repository.deleteAll()
        assertEquals(emptyList(), storedSessionStarts())

        repository.insert(retentionLog("after", nowMillis).copy(session = connection(startedAt = 100)))

        assertEquals(mapOf("after" to 100L), sessionStartOfLogs())
    }

    @Test
    fun `a log read back names the connection that wrote it and a log from before names none`() =
        runTest(testDispatcher) {
            repository.insert(retentionLog("new", nowMillis).copy(session = connection(startedAt = 100)))
            dbProvider.currentDb.value.meshLogDao().insertIgnore(listOf(retentionLog("old", nowMillis - 1).asEntity()))
            val expected = mapOf("old" to null, "new" to connection(startedAt = 100))

            assertEquals(expected, repository.getAllLogs().first().associate { it.uuid to it.session })
            assertEquals(expected, repository.readAllLogsInReceiveOrder().toList().associate { it.uuid to it.session })
        }

    @Test
    fun `retention drops every session no log is left of whenever it started`() = runTest(testDispatcher) {
        val now = realNowMillis
        fun daysAgo(days: Double) = now - (days * 1.days.inWholeMilliseconds).toLong()
        val ended = connection(daysAgo(10.0))
        // Its last log arrived after the next connection started, so no window of time says which session is in
        // use.
        val overlapping = connection(daysAgo(9.0))
        val live = connection(daysAgo(8.0))
        repository.insert(retentionLog("ended", daysAgo(9.5)).copy(session = ended))
        repository.insert(retentionLog("early", daysAgo(8.5)).copy(session = overlapping))
        repository.insert(retentionLog("live", daysAgo(7.5)).copy(session = live))
        repository.insert(retentionLog("late", daysAgo(1.0)).copy(session = overlapping))
        // The phone clock moved back after this one connected.
        repository.insert(retentionLog("clock", daysAgo(8.0)).copy(session = connection(daysAgo(2.0))))

        repository.deleteLogsOlderThan(7)

        assertEquals(mapOf("late" to overlapping.startedAt), sessionStartOfLogs())
        assertEquals(listOf(overlapping.startedAt), storedSessionStarts())
    }

    @Test
    fun `paged reads return every log across pages in receive order and in its reverse`() = runTest(testDispatcher) {
        val count = MeshLogRepositoryImpl.RECEIVE_ORDER_PAGE_SIZE * 5 / 2
        // Seven logs share most received dates, so tie groups straddle both page boundaries, and uuids run
        // against insertion order so ordering ties by uuid would reverse every group.
        val logs =
            List(count) { i ->
                MeshLog(
                    uuid = (count - i).toString().padStart(5, '0'),
                    message_type = "TEXT",
                    received_date = (i % 179).toLong(),
                    raw_message = "",
                )
            }
        dbProvider.currentDb.value.meshLogDao().insertIgnore(logs.map { it.asEntity() })

        val read = repository.readAllLogsInReceiveOrder().toList()

        assertEquals(logs.sortedBy { it.received_date }.map { it.uuid }, read.map { it.uuid })

        val newestFirst = repository.readAllLogsNewestFirst().toList()

        assertEquals(read.map { it.uuid }.asReversed(), newestFirst.map { it.uuid })
    }

    @Test
    fun `an insert waiting on the database when logging is turned off leaves no row or session behind the clear`() =
        runTest(testDispatcher) {
            val db = dbProvider.currentDb.value
            lateinit var insert: Job
            db.useWriterConnection {
                insert =
                    this@runTest.launch(start = CoroutineStart.UNDISPATCHED) {
                        repository.insert(retentionLog("late", nowMillis).copy(session = connection(startedAt = 100)))
                    }
                meshLogPrefs.setLoggingEnabled(false)
                db.meshLogDao().deleteAll()
            }
            insert.join()

            assertEquals(emptyList(), db.meshLogDao().getAllLogsSnapshot().map { it.uuid })
            assertEquals(emptyList(), storedSessionStarts())
        }

    @Test
    fun `parseTelemetryLog lifts legacy one-wire list onto per-channel fields`() = runTest(testDispatcher) {
        // Firmware before 2.8 emitted the repeated field; stored logs must still chart after the repoint.
        @Suppress("DEPRECATION")
        val telemetry =
            Telemetry.Builder()
                .also { wb ->
                    wb.environment_metrics =
                        EnvironmentMetrics.Builder()
                            .also { wb -> wb.one_wire_temperature = listOf(11f, 0f, 33f) }
                            .build()
                }
                .build()
        repository.insert(telemetryLog("legacy-one-wire", 0, telemetry, nowMillis))

        val metrics = repository.getTelemetryFrom(0).first().single().environment_metrics
        assertNotNull(metrics)

        assertEquals(11f, metrics.oneWireTemperature(0)!!, 0.01f)
        // A stored 0°C is a real reading, so it must survive the lift rather than reading as absent.
        assertEquals(0f, metrics.oneWireTemperature(1)!!, 0.01f)
        assertEquals(33f, metrics.oneWireTemperature(2)!!, 0.01f)
        // Channels the legacy list never carried normalize to the NaN the charts filter on.
        assertTrue(metrics.oneWireTemperature(3)!!.isNaN())
    }

    @Test
    fun `parseTelemetryLog normalizes absent per-channel readings to NaN`() = runTest(testDispatcher) {
        val telemetry =
            Telemetry.Builder()
                .also { wb ->
                    wb.environment_metrics =
                        EnvironmentMetrics.Builder().also { wb -> wb.temperature = 21f }.build()
                }
                .build()
        repository.insert(telemetryLog("absent-channels", 0, telemetry, nowMillis))

        val metrics = repository.getTelemetryFrom(0).first().single().environment_metrics
        assertNotNull(metrics)

        for (channel in 0 until TELEMETRY_CHANNEL_COUNT) {
            assertTrue(metrics.oneWireTemperature(channel)!!.isNaN(), "1-Wire ch$channel should be NaN")
            assertTrue(metrics.adcVoltage(channel)!!.isNaN(), "ADC ch$channel should be NaN")
        }
    }

    @Test
    fun `parseTelemetryLog preserves zero per-channel readings`() = runTest(testDispatcher) {
        // 0 V on an unloaded ADC input and 0°C on a probe are measurements, not "no sensor" sentinels.
        val telemetry =
            Telemetry.Builder()
                .also { wb ->
                    wb.environment_metrics =
                        EnvironmentMetrics.Builder()
                            .also { wb ->
                                wb.one_wire_temperature_ch0 = 0f
                                wb.adc_voltage_ch0 = 0f
                            }
                            .build()
                }
                .build()
        repository.insert(telemetryLog("zero-channels", 0, telemetry, nowMillis))

        val metrics = repository.getTelemetryFrom(0).first().single().environment_metrics
        assertNotNull(metrics)

        assertEquals(0f, metrics.oneWireTemperature(0)!!, 0.01f)
        assertEquals(0f, metrics.adcVoltage(0)!!, 0.01f)
    }

    @Test
    fun `parseTelemetryLog preserves valid telemetry timestamp`() = runTest(testDispatcher) {
        val validTime = nowSeconds.toInt() - 100
        createAndStoreTelemetry(
            telemetrySeconds = validTime,
            packetSeconds = nowSeconds.toInt() - 50,
            receivedSeconds = nowSeconds.toInt(),
        )

        val result = repository.getTelemetryFrom(0).first()

        assertNotNull(result)
        assertEquals(1, result.size)
        val resultTelemetry = result[0]
        assertNotNull(resultTelemetry)
        assertEquals(validTime, resultTelemetry.time)
    }

    @Test
    fun `parseTelemetryLog skips future telemetry timestamp in favor of packet time`() = runTest(testDispatcher) {
        val now = nowSeconds.toInt()
        val validTime = now - 50
        val future = now + 1000
        createAndStoreTelemetry(
            telemetrySeconds = future,
            packetSeconds = validTime,
            receivedSeconds = now,
        )
        val result = repository.getTelemetryFrom(0).first()
        assertEquals(validTime, result[0].time)
    }

    @Test
    fun `parseTelemetryLog skips invalid telemetry and packet timestamps in favor of received time`() =
        runTest(testDispatcher) {
            val now = nowSeconds.toInt()
            createAndStoreTelemetry(
                telemetrySeconds = 1000, // invalid
                packetSeconds = 2000, // invalid
                receivedSeconds = now,
            )

            val result = repository.getTelemetryFrom(0).first()

            assertNotNull(result)
            assertEquals(1, result.size)
            val resultTelemetry = result[0]
            assertNotNull(resultTelemetry)
            assertEquals(now, resultTelemetry.time)
        }

    @Test
    fun `parseTelemetryLog skips invalid telemetry and future packet in favor of received time`() =
        runTest(testDispatcher) {
            val now = nowSeconds.toInt()
            val future = now + 1000
            createAndStoreTelemetry(
                telemetrySeconds = 1000,
                packetSeconds = future,
                receivedSeconds = now,
            )
            val result = repository.getTelemetryFrom(0).first()
            assertNotNull(result)
            assertEquals(1, result.size)
            val resultTelemetry = result[0]
            assertNotNull(resultTelemetry)
            assertEquals(now, resultTelemetry.time)
        }

    @Test
    fun `parseTelemetryLog prefers valid telemetry time over future packet time`() = runTest(testDispatcher) {
        val now = nowSeconds.toInt()
        val validTelemetryTime = now - 100
        val futurePacketTime = now + 1000
        createAndStoreTelemetry(
            telemetrySeconds = validTelemetryTime,
            packetSeconds = futurePacketTime,
            receivedSeconds = now,
        )
        val result = repository.getTelemetryFrom(0).first()
        assertNotNull(result)
        assertEquals(1, result.size)
        val resultTelemetry = result[0]
        assertNotNull(resultTelemetry)
        assertEquals(validTelemetryTime, resultTelemetry.time)
    }

    @Test
    fun `parseTelemetryLog rejects empty telemetry timestamp`() = runTest(testDispatcher) {
        val now = nowSeconds.toInt()
        val packetSeconds = now - 50
        createAndStoreTelemetry(
            telemetrySeconds = 0,
            packetSeconds = packetSeconds,
            receivedSeconds = now,
        )
        val result = repository.getTelemetryFrom(0).first()
        assertNotNull(result)
        assertEquals(1, result.size)
        val resultTelemetry = result[0]
        assertNotNull(resultTelemetry)
        assertEquals(packetSeconds, resultTelemetry.time)
    }

    @Test
    fun `parseTelemetryLog accepts timestamp exactly at minimum plausible epoch`() = runTest(testDispatcher) {
        val now = nowSeconds.toInt()
        val packetSeconds = now - 50
        createAndStoreTelemetry(
            telemetrySeconds = MIN_PLAUSIBLE_EPOCH_SECONDS,
            packetSeconds = packetSeconds,
            receivedSeconds = now,
        )
        val result = repository.getTelemetryFrom(0).first()
        assertNotNull(result)
        assertEquals(1, result.size)
        val resultTelemetry = result[0]
        assertNotNull(resultTelemetry)
        assertEquals(MIN_PLAUSIBLE_EPOCH_SECONDS, resultTelemetry.time)
    }

    @Test
    fun `parseTelemetryLog rejects timestamp below minimum plausible epoch`() = runTest(testDispatcher) {
        val now = nowSeconds.toInt()
        val packetSeconds = now - 50
        createAndStoreTelemetry(
            telemetrySeconds = MIN_PLAUSIBLE_EPOCH_SECONDS - 1,
            packetSeconds = packetSeconds,
            receivedSeconds = now,
        )
        val result = repository.getTelemetryFrom(0).first()
        assertNotNull(result)
        assertEquals(1, result.size)
        val resultTelemetry = result[0]
        assertNotNull(resultTelemetry)
        assertEquals(packetSeconds, resultTelemetry.time)
    }

    @Test
    fun `parseTelemetryLog accepts timestamp exactly at received time`() = runTest(testDispatcher) {
        val now = nowSeconds.toInt()
        createAndStoreTelemetry(
            telemetrySeconds = now,
            packetSeconds = now - 50,
            receivedSeconds = now,
        )
        val result = repository.getTelemetryFrom(0).first()
        assertNotNull(result)
        assertEquals(1, result.size)
        val resultTelemetry = result[0]
        assertNotNull(resultTelemetry)
        assertEquals(now, resultTelemetry.time)
    }

    private suspend fun createAndStoreTelemetry(telemetrySeconds: Int, packetSeconds: Int, receivedSeconds: Int) {
        val telemetry =
            Telemetry.Builder()
                .also { wb ->
                    wb.time = telemetrySeconds
                }
                .build()

        val meshPacket =
            MeshPacket.Builder()
                .also { wb ->
                    wb.decoded =
                        Data.Builder()
                            .also { wb ->
                                wb.payload = telemetry.encode().toByteString()
                                wb.portnum = PortNum.TELEMETRY_APP
                            }
                            .build()
                    wb.rx_time = packetSeconds
                }
                .build()

        val meshLog =
            MeshLog(
                uuid = "123",
                message_type = "telemetry",
                received_date = receivedSeconds * TimeConstants.MS_PER_SEC,
                raw_message = "",
                fromNum = 0,
                portNum = PortNum.TELEMETRY_APP.value,
                fromRadio = FromRadio.Builder().also { wb -> wb.packet = meshPacket }.build(),
            )

        repository.insert(meshLog)
    }

    private fun telemetryLog(
        uuid: String,
        nodeNum: Int,
        telemetry: Telemetry,
        receivedDate: Long,
        wantResponse: Boolean = false,
    ) = MeshLog(
        uuid = uuid,
        message_type = "telemetry",
        received_date = receivedDate,
        raw_message = "",
        fromNum = nodeNum,
        portNum = PortNum.TELEMETRY_APP.value,
        fromRadio =
        FromRadio.Builder()
            .also { wb ->
                wb.packet =
                    MeshPacket.Builder()
                        .also { wb ->
                            wb.from = nodeNum
                            wb.decoded =
                                Data.Builder()
                                    .also { wb ->
                                        wb.payload = telemetry.encode().toByteString()
                                        wb.portnum = PortNum.TELEMETRY_APP
                                        wb.want_response = wantResponse
                                    }
                                    .build()
                        }
                        .build()
            }
            .build(),
    )
}
