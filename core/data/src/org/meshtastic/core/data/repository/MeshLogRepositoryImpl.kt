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
import androidx.room3.immediateTransaction
import androidx.room3.useWriterConnection
import androidx.sqlite.SQLiteException
import co.touchlab.kermit.Logger
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.SingleIn
import kotlinx.atomicfu.atomic
import kotlinx.atomicfu.update
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import org.meshtastic.core.common.util.nowMillis
import org.meshtastic.core.common.util.safeCatching
import org.meshtastic.core.common.util.validSecondsOrNull
import org.meshtastic.core.data.datasource.NodeInfoReadDataSource
import org.meshtastic.core.database.DatabaseProvider
import org.meshtastic.core.database.MeshtasticDatabase
import org.meshtastic.core.database.dao.MeshLogDao
import org.meshtastic.core.database.entity.MeshLogRow
import org.meshtastic.core.database.entity.asEntity
import org.meshtastic.core.database.entity.asExternalModel
import org.meshtastic.core.database.indexNames
import org.meshtastic.core.database.isCorruptIndexException
import org.meshtastic.core.di.CoroutineDispatchers
import org.meshtastic.core.model.MeshLog
import org.meshtastic.core.model.ReceiveSession
import org.meshtastic.core.model.util.TELEMETRY_CHANNEL_COUNT
import org.meshtastic.core.model.util.TimeConstants
import org.meshtastic.core.model.util.adcVoltage
import org.meshtastic.core.model.util.oneWireTemperature
import org.meshtastic.core.model.util.rxTimeOrNull
import org.meshtastic.core.model.util.withAdcVoltage
import org.meshtastic.core.model.util.withLegacyOneWireTemperatures
import org.meshtastic.core.model.util.withOneWireTemperature
import org.meshtastic.core.repository.MeshLogPrefs
import org.meshtastic.core.repository.MeshLogRepository
import org.meshtastic.core.repository.MeshLogRepository.Companion.DEFAULT_MAX_LOGS
import org.meshtastic.core.repository.MeshLogRetention
import org.meshtastic.proto.EnvironmentMetrics
import org.meshtastic.proto.MeshPacket
import org.meshtastic.proto.MyNodeInfo
import org.meshtastic.proto.PortNum
import org.meshtastic.proto.Telemetry

/**
 * Repository implementation for managing and retrieving logs from the local database.
 *
 * This repository provides methods for inserting, deleting, and querying logs, including specialized methods for
 * telemetry and traceroute data.
 */
@Suppress("TooManyFunctions")
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
open class MeshLogRepositoryImpl(
    private val dbManager: DatabaseProvider,
    private val dispatchers: CoroutineDispatchers,
    private val meshLogPrefs: MeshLogPrefs,
    private val nodeInfoReadDataSource: NodeInfoReadDataSource,
) : MeshLogRepository {

    /** Retrieves all [MeshLog]s in the database, up to [maxItem]. */
    override fun getAllLogs(maxItem: Int): Flow<List<MeshLog>> = dbManager
        .observeCurrentDb("MeshLogRepository.getAllLogs") { it.meshLogDao().getAllLogs(maxItem) }
        .map { list -> list.map { it.asExternalModel() } }
        .flowOn(dispatchers.io)

    override fun readAllLogsInReceiveOrder(): Flow<MeshLog> = pagedLogs(start = Long.MIN_VALUE) { date, rowId ->
        getLogsInReceiveOrderAfter(date, rowId, RECEIVE_ORDER_PAGE_SIZE)
    }

    override fun readAllLogsNewestFirst(): Flow<MeshLog> = pagedLogs(start = Long.MAX_VALUE) { date, rowId ->
        getLogsNewestFirstBefore(date, rowId, RECEIVE_ORDER_PAGE_SIZE)
    }

    /**
     * Pages through one database under a single read lease, so the logs all come from the same device. [readPage] takes
     * the received date and rowid of the last log read, both [start] for the first page.
     */
    private fun pagedLogs(
        start: Long,
        readPage: suspend MeshLogDao.(receivedDate: Long, rowId: Long) -> List<MeshLogRow>,
    ): Flow<MeshLog> = channelFlow {
        dbManager.withReadDb { db ->
            val dao = db.meshLogDao()
            var receivedDate = start
            var rowId = start
            do {
                val page = dao.readPage(receivedDate, rowId)
                page.forEach { send(it.log.asExternalModel()) }
                page.lastOrNull()?.let { last ->
                    receivedDate = last.log.received_date
                    rowId = last.rowId
                }
            } while (page.size == RECEIVE_ORDER_PAGE_SIZE)
        }
    }
        .flowOn(dispatchers.io)

    /** Retrieves all [MeshLog]s associated with a specific [nodeNum] and [portNum]. */
    override fun getLogsFrom(nodeNum: Int, portNum: Int): Flow<List<MeshLog>> = dbManager
        .observeCurrentDb("MeshLogRepository.getLogsFrom") {
            if (portNum == ANY_PORT) {
                it.meshLogDao().getLogsFrom(nodeNum, portNum, DEFAULT_MAX_LOGS)
            } else {
                it.meshLogDao().getLogsFromPort(nodeNum, portNum, DEFAULT_MAX_LOGS)
            }
        }
        .map { list -> list.map { it.asExternalModel() } }
        .distinctUntilChanged()
        .flowOn(dispatchers.io)

    /** Retrieves all [MeshLog]s containing [MeshPacket]s for a specific [nodeNum]. */
    override fun getMeshPacketsFrom(nodeNum: Int, portNum: Int): Flow<List<MeshPacket>> =
        getLogsFrom(nodeNum, portNum).map { list -> list.mapNotNull { it.fromRadio.packet } }.flowOn(dispatchers.io)

    override fun getTelemetryFrom(nodeNum: Int, maxItem: Int): Flow<List<Telemetry>> = effectiveLogId(nodeNum)
        .flatMapLatest { logId ->
            dbManager.observeCurrentDb("MeshLogRepository.getTelemetryFrom") { db ->
                val history = TelemetryHistory(db.meshLogDao(), logId, maxItem, ::parseTelemetryLog)
                db.meshLogDao()
                    .observeExtent(logId, PortNum.TELEMETRY_APP.value)
                    .distinctUntilChanged()
                    .conflate()
                    .map(history::follow)
            }
        }
        .distinctUntilChanged()
        .flowOn(dispatchers.io)

    /**
     * Retrieves all outgoing request logs for a specific [targetNodeNum] and [portNum].
     *
     * A request log is defined as an outgoing packet (`fromNum = 0`) where `want_response` is true.
     */
    override fun getRequestLogs(targetNodeNum: Int, portNum: PortNum): Flow<List<MeshLog>> = dbManager
        .observeCurrentDb("MeshLogRepository.getRequestLogs") {
            it.meshLogDao().getLogsFromPort(MeshLog.NODE_NUM_LOCAL, portNum.value, DEFAULT_MAX_LOGS)
        }
        .map { list ->
            list
                .map { it.asExternalModel() }
                .filter { log ->
                    val packet = log.fromRadio.packet ?: return@filter false
                    log.fromNum == MeshLog.NODE_NUM_LOCAL &&
                        packet.to == targetNodeNum &&
                        packet.decoded?.want_response == true
                }
        }
        .distinctUntilChanged()
        .conflate()

    override fun getInboundRequestLogs(portNum: PortNum): Flow<List<MeshLog>> = dbManager
        .observeCurrentDb("MeshLogRepository.getInboundRequestLogs") {
            it.meshLogDao().getLogsOnPort(portNum.value, MeshLog.NODE_NUM_LOCAL, DEFAULT_MAX_LOGS)
        }
        .map { list ->
            list.map { it.asExternalModel() }.filter { it.fromRadio.packet?.decoded?.want_response == true }
        }
        .distinctUntilChanged()
        .flowOn(dispatchers.io)

    override fun getResponseLogs(portNum: PortNum, maxItem: Int): Flow<List<MeshLog>> = dbManager
        .observeCurrentDb("MeshLogRepository.getResponseLogs") {
            it.meshLogDao().getLogsOnPort(portNum.value, MeshLog.NODE_NUM_LOCAL, maxItem)
        }
        .map { list ->
            list.map { it.asExternalModel() }.filter { it.fromRadio.packet?.decoded?.want_response == false }
        }
        .distinctUntilChanged()
        .flowOn(dispatchers.io)

    override fun getLogsOnPort(portNum: PortNum, sinceMillis: Long): Flow<List<MeshLog>> = dbManager
        .observeCurrentDb("MeshLogRepository.getLogsOnPort") {
            it.meshLogDao().getLogsOnPortSince(portNum.value, sinceMillis, DEFAULT_MAX_LOGS)
        }
        .map { list -> list.map { it.asExternalModel() } }
        .distinctUntilChanged()
        .flowOn(dispatchers.io)

    private fun parseTelemetryLog(log: MeshLog): Telemetry? = runCatching {
        val decoded = log.fromRadio.packet?.decoded ?: return@runCatching null
        // Requests for telemetry (want_response = true) should not be logged as data points.
        if (decoded.want_response == true) return@runCatching null

        val telemetry = Telemetry.ADAPTER.decode(decoded.payload)
        telemetry
            .newBuilder()
            .also { wb ->
                val fallbackTime = (log.received_date / TimeConstants.MS_PER_SEC).toInt()
                val telemetryTime = validSecondsOrNull(telemetry.time, maxValidTime = fallbackTime)
                val packetTime = validSecondsOrNull(log.fromRadio.packet?.rxTimeOrNull(), maxValidTime = fallbackTime)
                wb.time = telemetryTime ?: packetTime ?: fallbackTime
                wb.environment_metrics = telemetry.environment_metrics?.withSentinelsForAbsentReadings()
            }
            .build()
    }
        .getOrNull()

    /** Returns a flow that maps a [nodeNum] to [MeshLog.NODE_NUM_LOCAL] if it is the locally connected node. */
    private fun effectiveLogId(nodeNum: Int): Flow<Int> = nodeInfoReadDataSource
        .myNodeInfoFlow()
        .map { info -> if (nodeNum == info?.myNodeNum) MeshLog.NODE_NUM_LOCAL else nodeNum }
        .distinctUntilChanged()

    /** Returns the cached [MyNodeInfo] from the system logs. */
    override fun getMyNodeInfo(): Flow<MyNodeInfo?> = dbManager
        .observeCurrentDb("MeshLogRepository.getMyNodeInfo") { db ->
            db.meshLogDao().getLatestOfType(MeshLog.TYPE_MY_INFO)
        }
        .mapLatest { log -> log?.asExternalModel()?.myNodeInfo }
        .distinctUntilChanged()
        .flowOn(dispatchers.io)

    // Writes go through withDb so they register with the cross-transport merge drain barrier (see DatabaseProvider).

    private class LogEntry(val log: MeshLog) {
        /** Why this entry was not stored when others of its batch may have been. */
        var failure: SQLiteException? = null
    }

    private val writer = GroupCommit(LOG_INSERT_BATCH_SIZE, ::commit)

    /** Persists a new log entry to the database if logging is enabled in preferences. */
    override suspend fun insert(log: MeshLog) {
        val entry = LogEntry(log)
        withContext(dispatchers.io) { if (meshLogPrefs.loggingEnabled.value) writer.write(entry) }
        entry.failure?.let { throw it }
    }

    /**
     * After an SQLite error the entries are stored one by one, so one that cannot be stored costs no other. All tries
     * belong to one [DatabaseProvider.withDb] call, so a switch to another radio cannot come between them. A timeout of
     * that call is not retried: its write may still land, and a second one would fail on its rows.
     */
    private suspend fun commit(entries: List<LogEntry>) {
        dbManager.withDb { db ->
            try {
                db.insertLogs(entries)
            } catch (e: SQLiteException) {
                Logger.w(e) { "Writing ${entries.size} log entries one by one" }
                entries.forEach { db.insertAlone(it) }
            }
        }
    }

    private suspend fun MeshtasticDatabase.insertAlone(entry: LogEntry) {
        try {
            insertLogs(listOf(entry))
        } catch (e: SQLiteException) {
            entry.failure = e
        }
    }

    /** The newest session written to [db], which a retention pass must leave even when no log names it yet. */
    private class LiveSession(val db: MeshtasticDatabase, val startedAt: Long, val id: Long)

    private val liveSession = atomic<LiveSession?>(null)

    /**
     * Writes the batch in one transaction. The preference is read while holding it: read any earlier, an insert could
     * land after the clear that follows turning logging off. Each session is looked up here too, once per batch, so a
     * clear between two batches of one connection costs the later rows nothing: their session is stored again.
     */
    private suspend fun MeshtasticDatabase.insertLogs(entries: List<LogEntry>) {
        var newest: Map.Entry<ReceiveSession, Long>? = null
        useWriterConnection { connection ->
            connection.immediateTransaction {
                if (meshLogPrefs.loggingEnabled.value) newest = storeWithSessions(entries)
            }
        }
        val written = newest ?: return
        liveSession.update { live ->
            if (live != null && live.db === this && live.startedAt > written.key.startedAt) {
                live
            } else {
                LiveSession(this, written.key.startedAt, written.value)
            }
        }
    }

    /** Returns the newest session of [entries] with its id, or null when none has one. */
    private suspend fun MeshtasticDatabase.storeWithSessions(
        entries: List<LogEntry>,
    ): Map.Entry<ReceiveSession, Long>? {
        val dao = meshLogDao()
        val ids = entries.mapNotNull { it.log.session }.distinct().associateWith { dao.sessionIdOf(it.asEntity()) }
        dao.insertAll(entries.map { entry -> entry.log.asEntity(entry.log.session?.let(ids::get)) })
        return ids.maxByOrNull { it.key.startedAt }
    }

    /** Drops the sessions from before [cutoffTime] whose logs are all gone. */
    private suspend fun MeshtasticDatabase.deleteUnusedSessions(cutoffTime: Long) {
        val live = liveSession.value?.takeIf { it.db === this && meshLogPrefs.loggingEnabled.value }
        val keep = live?.id ?: NO_SESSION
        meshLogDao().deleteUnusedSessionsOlderThan(cutoffTime, keep)
    }

    /** Clears all logs from the database. */
    override suspend fun deleteAll() {
        withContext(dispatchers.io) { dbManager.withDb { it.meshLogDao().deleteAll() } }
    }

    override suspend fun deleteAllOfEveryRadio() {
        val upTo = safeCatching {
            meshLogPrefs.awaitCleanupPolicy().unfinishedClearUpTo
        }
            .onFailure { Logger.w(it) { "Clearing the logs without reading the stored request" } }
            .getOrNull()
        clearEveryRadio(upTo, clearOpen = { deleteAll() }, clearOther = { it.meshLogDao().deleteAll() })
    }

    /** Deletes in batches, so a log too large for one pass still shrinks with each. */
    override suspend fun finishClear(upTo: Long) = withContext(dispatchers.io) {
        val cutoffTime = upTo + 1
        clearEveryRadio(
            upTo,
            clearOpen = { deleteOlderThanRepairingIndices(cutoffTime) },
            clearOther = { db ->
                do {
                    val deleted = db.meshLogDao().deleteOlderThan(cutoffTime, RETENTION_DELETE_BATCH_SIZE)
                    yield()
                } while (deleted == RETENTION_DELETE_BATCH_SIZE)
                db.deleteUnusedSessions(cutoffTime)
            },
        )
    }

    private suspend fun clearEveryRadio(
        upTo: Long?,
        clearOpen: suspend () -> Unit,
        clearOther: suspend (MeshtasticDatabase) -> Unit,
    ) {
        val open = dbManager.currentDb.value
        var switched = false
        clearOpen()
        val reachedOthers = dbManager.withEachOtherDb { db ->
            if (db === open) switched = true
            clearOther(db)
        }
        // A radio selected meanwhile is in neither step, even when the first one is selected again by now.
        if (upTo != null && reachedOthers && !switched && dbManager.currentDb.value === open) {
            meshLogPrefs.setClearFinished(upTo)
        }
    }

    /** Deletes a specific log entry by its [uuid]. */
    override suspend fun deleteLog(uuid: String) {
        withContext(dispatchers.io) { dbManager.withDb { it.meshLogDao().deleteLogsByUuid(listOf(uuid)) } }
    }

    /** Deletes all logs associated with a specific [nodeNum] and [portNum]. */
    override suspend fun deleteLogs(nodeNum: Int, portNum: Int) = withContext(dispatchers.io) {
        val myNodeNum = nodeInfoReadDataSource.myNodeInfoFlow().firstOrNull()?.myNodeNum
        val logId = if (nodeNum == myNodeNum) MeshLog.NODE_NUM_LOCAL else nodeNum
        dbManager.withDb { it.meshLogDao().deleteLogs(logId, portNum) }
        Unit
    }

    /** Matches on the parsed value, so [telemetry] must come from [getTelemetryFrom] for the same [nodeNum]. */
    override suspend fun deleteTelemetryLog(nodeNum: Int, telemetry: Telemetry) = withContext(dispatchers.io) {
        val myNodeNum = nodeInfoReadDataSource.myNodeInfoFlow().firstOrNull()?.myNodeNum
        val logId = if (nodeNum == myNodeNum) MeshLog.NODE_NUM_LOCAL else nodeNum
        dbManager.withDb { selectedDb ->
            var last: MeshLogRow? = null
            do {
                val page =
                    selectedDb
                        .meshLogDao()
                        .getPortLogsBefore(logId, PortNum.TELEMETRY_APP.value, last, TELEMETRY_SNAPSHOT_PAGE_SIZE)
                val match = page.firstOrNull { parseTelemetryLog(it.log.asExternalModel()) == telemetry }
                match?.let { selectedDb.meshLogDao().deleteLogsByUuid(listOf(it.log.uuid)) }
                last = page.lastOrNull()
            } while (match == null && page.size == TELEMETRY_SNAPSHOT_PAGE_SIZE)
        }
        Unit
    }

    /**
     * Deletes only local stats telemetry logs for [nodeNum], preserving other telemetry types. The bounded keyset scan
     * and atomic deletion remain under one manager-tracked database lease, while protobuf parsing runs on the compute
     * dispatcher.
     */
    override suspend fun deleteLocalStatsLogs(nodeNum: Int) = withContext(dispatchers.io) {
        val myNodeNum = nodeInfoReadDataSource.myNodeInfoFlow().firstOrNull()?.myNodeNum
        val logId = if (nodeNum == myNodeNum) MeshLog.NODE_NUM_LOCAL else nodeNum
        dbManager.withDb { selectedDb ->
            val dao = selectedDb.meshLogDao()
            val uuidsToDelete = mutableListOf<String>()
            var beforeReceivedDate: Long? = null
            var beforeUuid: String? = null
            do {
                val page =
                    dao.getLogsSnapshotPage(
                        fromNum = logId,
                        portNum = PortNum.TELEMETRY_APP.value,
                        beforeReceivedDate = beforeReceivedDate,
                        beforeUuid = beforeUuid,
                        pageSize = TELEMETRY_SNAPSHOT_PAGE_SIZE,
                    )
                uuidsToDelete +=
                    withContext(dispatchers.default) {
                        page
                            .asSequence()
                            .map { it.asExternalModel() }
                            .filter { parseTelemetryLog(it)?.local_stats != null }
                            .map { it.uuid }
                            .toList()
                    }
                page.lastOrNull()?.let { last ->
                    beforeReceivedDate = last.received_date
                    beforeUuid = last.uuid
                }
            } while (page.size == TELEMETRY_SNAPSHOT_PAGE_SIZE)

            if (uuidsToDelete.isNotEmpty()) {
                dao.deleteLogsByUuidAtomic(uuidsToDelete)
            }
        }
        Unit
    }

    /**
     * Prunes the log database based on the configured [retentionDays]. The sentinel values are resolved by
     * [MeshLogRetention], so "never delete" is a no-op and "1 hour" trims to the last hour rather than scaling the
     * sentinel by days.
     *
     * Each batch is its own [DatabaseProvider.withDb] call and write transaction, so writers queued on the database run
     * between batches and cancellation stops the pass at a batch boundary.
     */
    override suspend fun deleteLogsOlderThan(retentionDays: Int) = withContext(dispatchers.io) {
        val window = MeshLogRetention.windowOrNull(retentionDays) ?: return@withContext
        deleteOlderThanRepairingIndices(nowMillis - window.inWholeMilliseconds)
    }

    private suspend fun deleteOlderThanRepairingIndices(cutoffTime: Long) {
        try {
            deleteOlderThan(cutoffTime)
        } catch (e: SQLiteException) {
            if (!isCorruptIndexException(e)) throw e
            Logger.w(e) { "Rebuilding the log indices after a retention delete found one corrupt" }
            reindexRetentionTables()
            deleteOlderThan(cutoffTime)
        }
    }

    /**
     * Rebuilds every index a retention delete writes: those of `log`, of the table its rows cascade into and of its
     * sessions. Each index is its own write, so no single rebuild holds the database for the whole pass, and one that
     * fails does not keep the rest from being rebuilt.
     */
    private suspend fun reindexRetentionTables() {
        val indices = dbManager.withReadDb { it.indexNames(LOG_TABLE, TRACEROUTE_POSITION_TABLE, SESSION_TABLE) }
        val failures = indices.mapNotNull { index ->
            safeCatching { dbManager.withDb { db -> db.useWriterConnection { it.executeSQL("REINDEX `$index`") } } }
                .exceptionOrNull()
        }
        failures.firstOrNull()?.let { throw it }
    }

    private suspend fun deleteOlderThan(cutoffTime: Long) {
        do {
            val deleted =
                dbManager.withDb { db ->
                    db.meshLogDao().deleteOlderThan(cutoffTime, RETENTION_DELETE_BATCH_SIZE).also {
                        if (it < RETENTION_DELETE_BATCH_SIZE) db.deleteUnusedSessions(cutoffTime)
                    }
                } ?: 0
            yield()
        } while (deleted == RETENTION_DELETE_BATCH_SIZE)
    }

    companion object {
        /** Log rows per insert transaction, which bounds how long a node list or a replay holds the write lock. */
        internal const val LOG_INSERT_BATCH_SIZE = 100

        private const val TELEMETRY_SNAPSHOT_PAGE_SIZE = 512

        /** The `portNum` that asks for a node's logs on every port. */
        private const val ANY_PORT = -1

        /**
         * Rows per retention delete transaction. Each deleted row also dirties roughly one random page of the uuid
         * primary-key index, and this size is chosen to keep one batch's WAL writes under SQLite's default 1000-page
         * auto-checkpoint.
         */
        internal const val RETENTION_DELETE_BATCH_SIZE = 500

        private const val LOG_TABLE = "log"
        private const val TRACEROUTE_POSITION_TABLE = "traceroute_node_position"
        private const val SESSION_TABLE = "rx_session"

        /** No stored session has this id. */
        private const val NO_SESSION = 0L

        internal const val RECEIVE_ORDER_PAGE_SIZE = 500
    }
}

/**
 * Replaces absent optional readings with the sentinel the graphing layer filters on, so every field reaches the charts
 * through one representation.
 *
 * Only presence is normalized: a reported `0` is a real reading on every field here and is preserved. Historical logs
 * predating firmware 2.8 carry 1-Wire temperatures in the deprecated repeated field, so those are lifted onto the
 * per-channel fields first — see [withLegacyOneWireTemperatures].
 */
private fun EnvironmentMetrics.withSentinelsForAbsentReadings(): EnvironmentMetrics =
    withLegacyOneWireTemperatures().withScalarSentinels().withChannelSentinels()

private fun EnvironmentMetrics.withScalarSentinels(): EnvironmentMetrics = this.newBuilder()
    .also { wb ->
        wb.temperature = temperature ?: Float.NaN
        wb.relative_humidity = relative_humidity ?: Float.NaN
        wb.soil_temperature = soil_temperature ?: Float.NaN
        wb.barometric_pressure = barometric_pressure ?: Float.NaN
        wb.gas_resistance = gas_resistance ?: Float.NaN
        wb.voltage = voltage ?: Float.NaN
        wb.current = current ?: Float.NaN
        wb.lux = lux ?: Float.NaN
        wb.uv_lux = uv_lux ?: Float.NaN
        wb.iaq = iaq ?: Int.MIN_VALUE
        wb.soil_moisture = soil_moisture ?: Int.MIN_VALUE
    }
    .build()

private fun EnvironmentMetrics.withChannelSentinels(): EnvironmentMetrics =
    (0 until TELEMETRY_CHANNEL_COUNT).fold(this) { metrics, channel ->
        metrics
            .withOneWireTemperature(channel, metrics.oneWireTemperature(channel) ?: Float.NaN)
            .withAdcVoltage(channel, metrics.adcVoltage(channel) ?: Float.NaN)
    }
