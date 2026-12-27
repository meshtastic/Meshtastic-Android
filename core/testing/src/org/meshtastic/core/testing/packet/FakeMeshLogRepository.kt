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
package org.meshtastic.core.testing.packet

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import org.meshtastic.core.common.util.nowMillis
import org.meshtastic.core.model.MeshLog
import org.meshtastic.core.repository.MeshLogRepository
import org.meshtastic.core.repository.MeshLogRetention
import org.meshtastic.core.repository.PacketCapture
import org.meshtastic.core.testing.support.BaseFake
import org.meshtastic.proto.MeshPacket
import org.meshtastic.proto.MyNodeInfo
import org.meshtastic.proto.PortNum
import org.meshtastic.proto.Telemetry

/** A test double for [MeshLogRepository] that provides in-memory log storage. */
@Suppress("TooManyFunctions")
class FakeMeshLogRepository :
    BaseFake(),
    MeshLogRepository {
    private val logsFlow = mutableStateFlow<List<MeshLog>>(emptyList())
    val currentLogs: List<MeshLog>
        get() = logsFlow.value

    var lastDeletedOlderThan: Int? = null
        private set

    var deleteAllCalled = false
    var deleteAllOfEveryRadioCalled = false
        private set

    var lastDeletedLocalStatsNodeNum: Int? = null
        private set

    var deleteLogsOlderThanCalls = 0
        private set

    /** Runs at the start of every [deleteLogsOlderThan], so a test can hold a prune open or make it fail. */
    var beforeDeleteLogsOlderThan: suspend () -> Unit = {}

    override fun reset() {
        super.reset()
        lastDeletedOlderThan = null
        deleteAllCalled = false
        deleteAllOfEveryRadioCalled = false
        lastDeletedLocalStatsNodeNum = null
        deletedTelemetryLogs.clear()
        captures.clear()
        deleteLogsOlderThanCalls = 0
        beforeDeleteLogsOlderThan = {}
    }

    override fun getAllLogs(maxItem: Int): Flow<List<MeshLog>> = logsFlow.map { it.take(maxItem) }

    override fun readAllLogsInReceiveOrder(): Flow<MeshLog> = flow {
        logsFlow.value.sortedBy { it.received_date }.forEach { emit(it) }
    }

    override fun readAllLogsNewestFirst(): Flow<MeshLog> = flow {
        logsFlow.value.sortedBy { it.received_date }.asReversed().forEach { emit(it) }
    }

    override fun getLogsFrom(nodeNum: Int, portNum: Int): Flow<List<MeshLog>> = logsFlow.map {
        it.filter { log -> log.fromNum == nodeNum && log.portNum == portNum }
    }

    override fun getMeshPacketsFrom(nodeNum: Int, portNum: Int): Flow<List<MeshPacket>> = MutableStateFlow(emptyList())

    override fun getTelemetryFrom(nodeNum: Int, maxItem: Int): Flow<List<Telemetry>> = MutableStateFlow(emptyList())

    override fun getRequestLogs(targetNodeNum: Int, portNum: PortNum): Flow<List<MeshLog>> = logsFlow.map {
        it.filter { log ->
            val packet = log.fromRadio.packet
            log.fromNum == MeshLog.NODE_NUM_LOCAL &&
                log.portNum == portNum.value &&
                packet?.to == targetNodeNum &&
                packet.decoded?.want_response == true
        }
    }

    override fun getInboundRequestLogs(portNum: PortNum): Flow<List<MeshLog>> = logsFlow.map {
        it.filter { log ->
            log.fromNum != MeshLog.NODE_NUM_LOCAL &&
                log.portNum == portNum.value &&
                log.fromRadio.packet?.decoded?.want_response == true
        }
    }

    override fun getResponseLogs(portNum: PortNum, maxItem: Int): Flow<List<MeshLog>> = logsFlow.map {
        it.filter { log -> log.fromNum != MeshLog.NODE_NUM_LOCAL && log.portNum == portNum.value }
            .sortedByDescending { log -> log.received_date }
            .take(maxItem)
            .filter { log -> log.fromRadio.packet?.decoded?.want_response == false }
    }

    override fun getLogsOnPort(portNum: PortNum, sinceMillis: Long): Flow<List<MeshLog>> = logsFlow.map {
        it.filter { log -> log.portNum == portNum.value && log.received_date >= sinceMillis }
            .sortedByDescending { log -> log.received_date }
    }

    override fun getMyNodeInfo(): Flow<MyNodeInfo?> = MutableStateFlow(null)

    override suspend fun insert(log: MeshLog) {
        logsFlow.value = logsFlow.value + log
    }

    /** What each [insertPacket] recorded, by the log's uuid. */
    val captures = mutableMapOf<String, PacketCapture>()

    override suspend fun insertPacket(log: MeshLog, capture: PacketCapture) {
        captures[log.uuid] = capture
        insert(log)
    }

    override suspend fun deleteAll() {
        logsFlow.value = emptyList()
        deleteAllCalled = true
    }

    override suspend fun deleteAllOfEveryRadio() {
        deleteAll()
        deleteAllOfEveryRadioCalled = true
    }

    override suspend fun deleteLog(uuid: String) {
        logsFlow.value = logsFlow.value.filter { it.uuid != uuid }
    }

    override suspend fun deleteLogs(nodeNum: Int, portNum: Int) {
        logsFlow.value = logsFlow.value.filterNot { it.fromNum == nodeNum && it.portNum == portNum }
    }

    val deletedTelemetryLogs = mutableListOf<Pair<Int, Telemetry>>()

    override suspend fun deleteTelemetryLog(nodeNum: Int, telemetry: Telemetry) {
        deletedTelemetryLogs += nodeNum to telemetry
    }

    override suspend fun deleteLocalStatsLogs(nodeNum: Int) {
        lastDeletedLocalStatsNodeNum = nodeNum
        logsFlow.value =
            logsFlow.value.filterNot { log ->
                log.fromNum == nodeNum && log.portNum == PortNum.TELEMETRY_APP.value && log.hasLocalStatsTelemetry()
            }
    }

    override suspend fun deleteLogsOlderThan(retentionDays: Int) {
        deleteLogsOlderThanCalls++
        beforeDeleteLogsOlderThan()
        lastDeletedOlderThan = retentionDays
        val window = MeshLogRetention.windowOrNull(retentionDays) ?: return
        val cutoff = nowMillis - window.inWholeMilliseconds
        logsFlow.value = logsFlow.value.filter { it.received_date >= cutoff }
    }

    fun setLogs(logs: List<MeshLog>) {
        logsFlow.value = logs
    }

    private fun MeshLog.hasLocalStatsTelemetry(): Boolean = runCatching {
        val decoded = fromRadio.packet?.decoded ?: return false
        if (decoded.want_response == true) return false
        Telemetry.ADAPTER.decode(decoded.payload).local_stats != null
    }
        .getOrDefault(false)
}
