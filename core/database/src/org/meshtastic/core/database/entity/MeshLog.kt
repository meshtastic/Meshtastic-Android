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
package org.meshtastic.core.database.entity

import androidx.room3.ColumnInfo
import androidx.room3.Embedded
import androidx.room3.Entity
import androidx.room3.Ignore
import androidx.room3.Index
import androidx.room3.PrimaryKey
import co.touchlab.kermit.Logger
import org.meshtastic.core.model.InterfaceId
import org.meshtastic.core.model.ReceiveSession
import org.meshtastic.core.model.util.decodeOrNull
import org.meshtastic.proto.FromRadio
import org.meshtastic.proto.MeshPacket
import org.meshtastic.proto.MyNodeInfo
import org.meshtastic.proto.NodeInfo
import org.meshtastic.proto.Position
import org.meshtastic.core.model.MeshLog as ExternalMeshLog

/**
 * Represents a log entry in the database.
 *
 * Logs are used for auditing radio traffic, telemetry history, and debugging.
 *
 * @property uuid Unique identifier for this log entry.
 * @property message_type The type of message (e.g., "Packet", "Telemetry", "LogRecord").
 * @property received_date Timestamp when the log was recorded.
 * @property raw_message A text copy of the message, empty for packets, which [fromRadio] renders.
 * @property fromNum The node number that sent the packet.
 * @property portNum The application port number associated with the data.
 * @property fromRadio The decoded [FromRadio] protobuf object.
 * @property sessionId The [RxSessionEntity] of the connection that wrote the row. Not a foreign key and not indexed:
 *   either would rebuild or grow a table that holds every packet. Null on rows from before schema 73.
 * @property sequence The SDK's delivery sequence of a received packet within its session.
 * @property rxTime When the radio heard a received packet, by its own clock in epoch seconds.
 */
@Suppress("EmptyCatchBlock", "SwallowedException", "ConstructorParameterNaming")
@Entity(
    tableName = "log",
    indices =
    [
        Index(value = ["from_num"]),
        Index(value = ["port_num"]),
        Index(value = ["received_date"]),
        Index(value = ["from_num", "port_num", "received_date"]),
        Index(value = ["type", "received_date"]),
    ],
)
data class MeshLog(
    @PrimaryKey val uuid: String,
    @ColumnInfo(name = "type") val message_type: String,
    @ColumnInfo(name = "received_date") val received_date: Long,
    @ColumnInfo(name = "message") val raw_message: String,
    @ColumnInfo(name = "from_num", defaultValue = "0") val fromNum: Int = 0,
    @ColumnInfo(name = "port_num", defaultValue = "0") val portNum: Int = 0,
    @ColumnInfo(name = "from_radio", typeAffinity = ColumnInfo.BLOB, defaultValue = "x''")
    val fromRadio: FromRadio = FromRadio.Builder().build(),
    @ColumnInfo(name = "session_id") val sessionId: Long? = null,
    @ColumnInfo(name = "sequence") val sequence: Long? = null,
    @ColumnInfo(name = "rx_time") val rxTime: Int? = null,
) {

    @Ignore
    val meshPacket: MeshPacket?
        get() = fromRadio.packet

    @Ignore
    val nodeInfo: NodeInfo?
        get() = fromRadio.node_info

    @Ignore
    val myNodeInfo: MyNodeInfo?
        get() = fromRadio.my_info

    @Ignore
    val position: Position?
        get() =
            fromRadio.packet?.decoded?.payload?.let {
                if (fromRadio.packet?.decoded?.portnum == org.meshtastic.proto.PortNum.POSITION_APP) {
                    Position.ADAPTER.decodeOrNull(it, Logger)
                } else {
                    null
                }
            } ?: nodeInfo?.position

    companion object {
        /**
         * The node number used to represent the local node in the logs.
         *
         * Using 0 instead of the actual node number ensures log continuity even if the radio hardware or local ID
         * changes.
         */
        const val NODE_NUM_LOCAL = 0
    }
}

/** One connection to a radio. Holds the kind of link, never the radio's address. */
@Entity(tableName = "rx_session", indices = [Index(value = ["started_at"])])
data class RxSessionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "started_at") val startedAt: Long,
    /** The name of the [org.meshtastic.core.model.InterfaceId] that carried the session, or null when unknown. */
    @ColumnInfo(name = "link") val link: String?,
    @ColumnInfo(name = "my_node_num") val myNodeNum: Int,
    @ColumnInfo(name = "firmware_version") val firmwareVersion: String?,
    @ColumnInfo(name = "app_version") val appVersion: String,
)

/** A [MeshLog] with its rowid, the cursor that continues a receive-order page read. */
data class MeshLogRow(@ColumnInfo(name = "log_rowid") val rowId: Long, @Embedded val log: MeshLog)

fun MeshLog.asExternalModel(session: ReceiveSession? = null) = ExternalMeshLog(
    uuid = uuid,
    message_type = message_type,
    received_date = received_date,
    raw_message = raw_message,
    fromNum = fromNum,
    portNum = portNum,
    fromRadio = fromRadio,
    session = session,
    sequence = sequence,
    rxTime = rxTime,
)

fun RxSessionEntity.asExternalModel() = ReceiveSession(
    startedAt = startedAt,
    link = InterfaceId.entries.firstOrNull { it.name == link },
    myNodeNum = myNodeNum,
    firmwareVersion = firmwareVersion,
    appVersion = appVersion,
)

/** [sessionId] is the stored row of [ExternalMeshLog.session]. */
fun ExternalMeshLog.asEntity(sessionId: Long? = null) = MeshLog(
    uuid = uuid,
    message_type = message_type,
    received_date = received_date,
    raw_message = raw_message,
    fromNum = fromNum,
    portNum = portNum,
    fromRadio = fromRadio,
    sessionId = sessionId,
    sequence = sequence,
    rxTime = rxTime,
)

fun ReceiveSession.asEntity() = RxSessionEntity(
    startedAt = startedAt,
    link = link?.name,
    myNodeNum = myNodeNum,
    firmwareVersion = firmwareVersion,
    appVersion = appVersion,
)
