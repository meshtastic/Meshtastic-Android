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
package org.meshtastic.core.database.dao

import androidx.room3.Dao
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.Query
import androidx.room3.Transaction
import kotlinx.coroutines.flow.Flow
import org.meshtastic.core.database.DatabaseConstants.SQLITE_MAX_BIND_PARAMETERS
import org.meshtastic.core.database.entity.MeshLog
import org.meshtastic.core.database.entity.MeshLogRow
import org.meshtastic.core.database.entity.RxSessionEntity

/** See [MeshLogDao.observeExtent]. */
data class LogExtent(val count: Int, val newest: Long?)

@Dao
@Suppress("TooManyFunctions")
interface MeshLogDao {

    companion object {
        /** Shared SQL for querying logs by from_num and port_num, used by both Flow and snapshot variants. */
        private const val LOGS_FROM_QUERY =
            """
            SELECT * FROM log
            WHERE from_num = :fromNum AND (:portNum = -1 OR port_num = :portNum)
            ORDER BY received_date DESC LIMIT :maxItem
            """
    }

    @Query("SELECT * FROM log ORDER BY received_date DESC LIMIT :maxItem")
    fun getAllLogs(maxItem: Int): Flow<List<MeshLog>>

    /**
     * Returns up to [pageSize] logs after ([afterReceivedDate], [afterRowId]), oldest first. Equal received dates stay
     * in rowid order, which is the order a scan of the received_date index returns. Start from [Long.MIN_VALUE] for
     * both and continue from the last row returned.
     */
    @Query(
        """
        SELECT rowid AS log_rowid, * FROM log
        WHERE (received_date, rowid) > (:afterReceivedDate, :afterRowId)
        ORDER BY received_date ASC, rowid ASC
        LIMIT :pageSize
        """,
    )
    suspend fun getLogsInReceiveOrderAfter(afterReceivedDate: Long, afterRowId: Long, pageSize: Int): List<MeshLogRow>

    /** [getLogsInReceiveOrderAfter] walked backwards, newest first. Start from [Long.MAX_VALUE] for both cursors. */
    @Query(
        """
        SELECT rowid AS log_rowid, * FROM log
        WHERE (received_date, rowid) < (:beforeReceivedDate, :beforeRowId)
        ORDER BY received_date DESC, rowid DESC
        LIMIT :pageSize
        """,
    )
    suspend fun getLogsNewestFirstBefore(beforeReceivedDate: Long, beforeRowId: Long, pageSize: Int): List<MeshLogRow>

    /**
     * Retrieves [MeshLog]s matching 'from_num' (nodeNum) and 'port_num' (PortNum).
     *
     * @param portNum If -1, returns all logs regardless of port. If 0, returns logs with port 0.
     */
    @Query(LOGS_FROM_QUERY)
    fun getLogsFrom(fromNum: Int, portNum: Int, maxItem: Int): Flow<List<MeshLog>>

    /**
     * [getLogsFrom] for one port. Without the any-port branch SQLite walks the (from_num, port_num, received_date)
     * index newest first and stops at [maxItem], with no sort.
     */
    @Query(
        """
        SELECT * FROM log
        WHERE from_num = :fromNum AND port_num = :portNum
        ORDER BY received_date DESC LIMIT :maxItem
        """,
    )
    fun getLogsFromPort(fromNum: Int, portNum: Int, maxItem: Int): Flow<List<MeshLog>>

    /** How many logs a node has on a port and when the newest arrived; both come from the index alone. */
    @Query(
        """
        SELECT COUNT(*) AS count, MAX(received_date) AS newest FROM log
        WHERE from_num = :fromNum AND port_num = :portNum
        """,
    )
    fun observeExtent(fromNum: Int, portNum: Int): Flow<LogExtent>

    /** One page of a node's logs on a port, newest first and in index order, so no page sorts the history. */
    @Query(
        """
        SELECT rowid AS log_rowid, * FROM log
        WHERE from_num = :fromNum AND port_num = :portNum
            AND (received_date, rowid) < (:beforeReceivedDate, :beforeRowId)
        ORDER BY received_date DESC, rowid DESC LIMIT :pageSize
        """,
    )
    suspend fun getPortLogsBefore(
        fromNum: Int,
        portNum: Int,
        beforeReceivedDate: Long,
        beforeRowId: Long,
        pageSize: Int,
    ): List<MeshLogRow>

    /** The page after [last], or the first one. */
    suspend fun getPortLogsBefore(fromNum: Int, portNum: Int, last: MeshLogRow?, pageSize: Int): List<MeshLogRow> =
        getPortLogsBefore(
            fromNum,
            portNum,
            last?.log?.received_date ?: Long.MAX_VALUE,
            last?.rowId ?: Long.MAX_VALUE,
            pageSize,
        )

    /** The newest log of [type], or null. Re-runs on every log write, so it reads one row through its index. */
    @Query("SELECT * FROM log WHERE type = :type ORDER BY received_date DESC LIMIT 1")
    fun getLatestOfType(type: String): Flow<MeshLog?>

    /** Retrieves [MeshLog]s on 'port_num' (PortNum) from any node except [excludeFromNum]. */
    @Query(
        """
        SELECT * FROM log
        WHERE port_num = :portNum AND from_num != :excludeFromNum
        ORDER BY received_date DESC LIMIT :maxItem
        """,
    )
    fun getLogsOnPort(portNum: Int, excludeFromNum: Int, maxItem: Int): Flow<List<MeshLog>>

    /** Retrieves [MeshLog]s on 'port_num' (PortNum) from every node received at or after [sinceMillis]. */
    @Query(
        """
        SELECT * FROM log
        WHERE port_num = :portNum AND received_date >= :sinceMillis
        ORDER BY received_date DESC LIMIT :maxItem
        """,
    )
    fun getLogsOnPortSince(portNum: Int, sinceMillis: Long, maxItem: Int): Flow<List<MeshLog>>

    @Insert suspend fun insert(log: MeshLog)

    @Insert suspend fun insertAll(logs: List<MeshLog>)

    /**
     * Snapshot + IGNORE-insert used by DatabaseMerger to carry telemetry/position/traceroute history across transports.
     * uuid is a unique string per row, so IGNORE is just belt-and-suspenders against a rare clash.
     */
    @Query("SELECT * FROM log")
    suspend fun getAllLogsSnapshot(): List<MeshLog>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(logs: List<MeshLog>)

    /** Clears the log and the sessions its rows named. */
    @Transaction
    suspend fun deleteAll() {
        deleteAllLogs()
        deleteAllSessions()
    }

    @Query("DELETE FROM log")
    suspend fun deleteAllLogs()

    @Query("DELETE FROM rx_session")
    suspend fun deleteAllSessions()

    @Insert suspend fun insertSession(session: RxSessionEntity): Long

    /** The stored row of a session. A clear or a retention pass may have deleted it mid-connection. */
    @Query(
        """
        SELECT id FROM rx_session
        WHERE started_at = :startedAt AND my_node_num = :myNodeNum AND link IS :link LIMIT 1
        """,
    )
    suspend fun findSession(startedAt: Long, myNodeNum: Int, link: String?): Long?

    /** The id [session] has in this database, storing it first when it is not here. Its own id is ignored. */
    suspend fun sessionIdOf(session: RxSessionEntity): Long =
        findSession(session.startedAt, session.myNodeNum, session.link) ?: insertSession(session.copy(id = 0))

    @Query("SELECT * FROM rx_session ORDER BY id")
    suspend fun getSessions(): List<RxSessionEntity>

    /**
     * Deletes the sessions started before [cutoff] that no log names, except [keep]. `log` has no index on its session,
     * so this reads the whole table once, unless no session is older than [cutoff].
     */
    @Transaction
    suspend fun deleteUnusedSessionsOlderThan(cutoff: Long, keep: Long) {
        if (hasSessionOlderThan(cutoff, keep)) deleteSessionsNoLogNames(cutoff, keep)
    }

    @Query("SELECT EXISTS(SELECT 1 FROM rx_session WHERE started_at < :cutoff AND id != :keep)")
    suspend fun hasSessionOlderThan(cutoff: Long, keep: Long): Boolean

    @Query(
        """
        DELETE FROM rx_session WHERE started_at < :cutoff AND id != :keep
            AND id NOT IN (SELECT session_id FROM log WHERE session_id IS NOT NULL)
        """,
    )
    suspend fun deleteSessionsNoLogNames(cutoff: Long, keep: Long)

    @Query("DELETE FROM log WHERE uuid IN (:uuids)")
    suspend fun deleteLogsByUuid(uuids: List<String>)

    @Query("DELETE FROM log WHERE from_num = :fromNum AND port_num = :portNum")
    suspend fun deleteLogs(fromNum: Int, portNum: Int)

    /**
     * Deletes at most [limit] logs received before [cutoffTimestamp] and returns how many it removed. Callers repeat it
     * until it removes fewer than [limit], so a retention pass never holds the write lock for the whole backlog.
     */
    @Query(
        """
        DELETE FROM log WHERE rowid IN (
            SELECT rowid FROM log WHERE received_date < :cutoffTimestamp LIMIT :limit
        )
        """,
    )
    suspend fun deleteOlderThan(cutoffTimestamp: Long, limit: Int): Int

    /**
     * Suspend snapshot variant of [getLogsFrom] for one-shot reads (no Flow observer overhead). Used when a caller
     * needs to read-then-process-then-delete in two steps — the selection requires Kotlin parsing so it stays outside
     * the delete transaction, but the delete itself is atomic (see [deleteLogsByUuidAtomic]).
     */
    @Query(LOGS_FROM_QUERY)
    suspend fun getLogsSnapshot(fromNum: Int, portNum: Int, maxItem: Int): List<MeshLog>

    /**
     * Returns one deterministic keyset page for bounded snapshot processing. [beforeReceivedDate] and [beforeUuid]
     * identify the last row of the previous page; null values start from the newest row.
     */
    @Query(
        """
        SELECT * FROM log
        WHERE from_num = :fromNum
          AND (:portNum = -1 OR port_num = :portNum)
          AND (
            :beforeReceivedDate IS NULL
            OR (received_date, uuid) < (:beforeReceivedDate, :beforeUuid)
          )
        ORDER BY received_date DESC, uuid DESC
        LIMIT :pageSize
        """,
    )
    suspend fun getLogsSnapshotPage(
        fromNum: Int,
        portNum: Int,
        beforeReceivedDate: Long?,
        beforeUuid: String?,
        pageSize: Int,
    ): List<MeshLog>

    /**
     * Atomically deletes all logs matching [uuids], chunking internally to stay under SQLite's bind-parameter limit.
     * The entire batch is all-or-nothing: a failure rolls back every chunk.
     */
    @Transaction
    suspend fun deleteLogsByUuidAtomic(uuids: List<String>) {
        if (uuids.isEmpty()) return
        for (chunk in uuids.chunked(SQLITE_MAX_BIND_PARAMETERS)) {
            deleteLogsByUuid(chunk)
        }
    }
}
