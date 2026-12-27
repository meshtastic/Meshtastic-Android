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
package org.meshtastic.core.repository

import kotlinx.coroutines.flow.Flow
import org.meshtastic.core.model.MeshLog
import org.meshtastic.proto.MeshPacket
import org.meshtastic.proto.MyNodeInfo
import org.meshtastic.proto.PortNum
import org.meshtastic.proto.Telemetry

/**
 * Repository interface for managing and retrieving logs from the database.
 *
 * This component provides access to the application's message log, telemetry history, and debug records. It supports
 * reactive queries for packets, telemetry data, and node-specific logs.
 *
 * This interface is shared across platforms via Kotlin Multiplatform (KMP).
 */
@Suppress("TooManyFunctions")
interface MeshLogRepository {
    /** Retrieves all [MeshLog]s in the database, up to [maxItem]. */
    fun getAllLogs(maxItem: Int = DEFAULT_MAX_LOGS): Flow<List<MeshLog>>

    /**
     * Emits every [MeshLog] once, oldest first, then completes. The logs are read a page at a time rather than held in
     * memory together.
     */
    fun readAllLogsInReceiveOrder(): Flow<MeshLog>

    /** [readAllLogsInReceiveOrder] in the opposite order, newest first. */
    fun readAllLogsNewestFirst(): Flow<MeshLog>

    /** Retrieves all [MeshLog]s associated with a specific [nodeNum] and [portNum]. */
    fun getLogsFrom(nodeNum: Int, portNum: Int): Flow<List<MeshLog>>

    /** Retrieves all [MeshLog]s containing [MeshPacket]s for a specific [nodeNum]. */
    fun getMeshPacketsFrom(nodeNum: Int, portNum: Int = -1): Flow<List<MeshPacket>>

    /** The newest [maxItem] telemetry readings of [nodeNum], newest first. Once loaded, only added rows are read. */
    fun getTelemetryFrom(nodeNum: Int, maxItem: Int = DEFAULT_MAX_LOGS): Flow<List<Telemetry>>

    /**
     * Retrieves all outgoing request logs for a specific [targetNodeNum] and [portNum].
     *
     * A request log is defined as an outgoing packet where `want_response` is true.
     */
    fun getRequestLogs(targetNodeNum: Int, portNum: PortNum): Flow<List<MeshLog>>

    /** Retrieves the request logs other nodes sent on [portNum], where `want_response` is true. */
    fun getInboundRequestLogs(portNum: PortNum): Flow<List<MeshLog>>

    /** Retrieves the logs among the newest [maxItem] other nodes sent on [portNum] that are not requests. */
    fun getResponseLogs(portNum: PortNum, maxItem: Int): Flow<List<MeshLog>>

    /** The [MeshLog]s on [portNum] from every node, the connected one included, since [sinceMillis], newest first. */
    fun getLogsOnPort(portNum: PortNum, sinceMillis: Long): Flow<List<MeshLog>>

    /** Returns the cached [MyNodeInfo] from the system logs. */
    fun getMyNodeInfo(): Flow<MyNodeInfo?>

    /** Persists a new log entry to the database. */
    suspend fun insert(log: MeshLog)

    /** Clears all logs from the database. */
    suspend fun deleteAll()

    /** Clears the logs of every radio, not only the one whose database is open. */
    suspend fun deleteAllOfEveryRadio()

    /**
     * Finishes a clear [deleteAllOfEveryRadio] did not: deletes what every radio logged up to [upTo], in epoch millis,
     * and keeps what was logged since.
     */
    suspend fun finishClear(upTo: Long)

    /** Deletes a specific log entry by its [uuid]. */
    suspend fun deleteLog(uuid: String)

    /** Deletes all logs associated with a specific [nodeNum] and [portNum]. */
    suspend fun deleteLogs(nodeNum: Int, portNum: Int)

    /** Deletes the telemetry log for [nodeNum] that [getTelemetryFrom] emitted as [telemetry]. */
    suspend fun deleteTelemetryLog(nodeNum: Int, telemetry: Telemetry)

    /** Deletes only local stats telemetry logs for [nodeNum], preserving other telemetry logs. */
    suspend fun deleteLocalStatsLogs(nodeNum: Int)

    /**
     * Prunes the log database based on the configured [retentionDays], which carries the [MeshLogRetention] sentinels:
     * [MeshLogRetention.KEEP_FOREVER] deletes nothing and [MeshLogRetention.ONE_HOUR] keeps only the last hour.
     */
    suspend fun deleteLogsOlderThan(retentionDays: Int)

    companion object {
        const val DEFAULT_MAX_LOGS = 5000

        /** The most telemetry readings a history screen holds in memory. */
        const val MAX_TELEMETRY_HISTORY = 10_000
    }
}
