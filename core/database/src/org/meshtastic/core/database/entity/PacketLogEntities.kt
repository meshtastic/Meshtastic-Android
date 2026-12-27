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
import androidx.room3.Entity
import androidx.room3.ForeignKey
import androidx.room3.Index
import androidx.room3.PrimaryKey
import org.meshtastic.proto.Data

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

/**
 * One mesh packet, received or sent, with its header fields as first heard. What differs per hearing is in
 * [PacketReceptionEntity], including when: retention can delete the first hearing and keep the packet for a later one,
 * so [loggedAt] can be older than every hearing left.
 */
@Suppress("LongParameterList")
@Entity(
    tableName = "mesh_packet",
    foreignKeys =
    [
        ForeignKey(
            entity = RxSessionEntity::class,
            parentColumns = ["id"],
            childColumns = ["session_id"],
            onDelete = ForeignKey.SET_NULL,
        ),
    ],
    // Not unique: a sender reuses ids across reboots, and 0 means the packet has none.
    indices = [Index(value = ["logged_at"]), Index(value = ["from_num", "packet_id"]), Index(value = ["session_id"])],
)
data class MeshPacketEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** Phone time in milliseconds when the packet first arrived or was sent: its first `log` row's `received_date`. */
    @ColumnInfo(name = "logged_at") val loggedAt: Long,
    /** The connection that sent the packet. Null for a received one, whose receptions each name theirs. */
    @ColumnInfo(name = "session_id") val sessionId: Long?,
    @ColumnInfo(name = "outgoing") val outgoing: Boolean,
    /**
     * The sender's own number, also for the connected node, which `log` stores as [MeshLog.NODE_NUM_LOCAL]. That marker
     * is here only on a packet sent before the radio named its node, or logged by a snapshot build before 2.8.7.
     */
    @ColumnInfo(name = "from_num") val fromNum: Int,
    @ColumnInfo(name = "to_num") val toNum: Int,
    @ColumnInfo(name = "packet_id") val packetId: Int,
    /** Null when the packet could not be decrypted. */
    @ColumnInfo(name = "port_num") val portNum: Int?,
    @ColumnInfo(name = "channel") val channel: Int,
    @ColumnInfo(name = "hop_start") val hopStart: Int,
    @ColumnInfo(name = "want_ack") val wantAck: Boolean,
    @ColumnInfo(name = "want_response") val wantResponse: Boolean,
    @ColumnInfo(name = "pki_encrypted") val pkiEncrypted: Boolean,
    @ColumnInfo(name = "priority") val priority: Int,
    @ColumnInfo(name = "request_id") val requestId: Int,
    /** What was decrypted, with its secrets redacted before it got here; empty when nothing was. */
    @ColumnInfo(name = "data", typeAffinity = ColumnInfo.BLOB) val data: Data,
)

/** One hearing of a [MeshPacketEntity]. A packet can have several, and one this app sent has none. */
@Entity(
    tableName = "packet_reception",
    foreignKeys =
    [
        ForeignKey(
            entity = MeshPacketEntity::class,
            parentColumns = ["id"],
            childColumns = ["mesh_packet_id"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = RxSessionEntity::class,
            parentColumns = ["id"],
            childColumns = ["session_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["mesh_packet_id"]), Index(value = ["session_id"]), Index(value = ["received_at"])],
)
data class PacketReceptionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "mesh_packet_id") val meshPacketId: Long,
    @ColumnInfo(name = "session_id") val sessionId: Long,
    /** The SDK's delivery sequence within the session, or null for a packet the SDK did not deliver. */
    @ColumnInfo(name = "sequence") val sequence: Long?,
    /** Phone time in milliseconds. Deletes find a hearing by it, so it must equal its `log` row's `received_date`. */
    @ColumnInfo(name = "received_at") val receivedAt: Long,
    /** The radio's own reception time in epoch seconds, or null when it had no clock. */
    @ColumnInfo(name = "rx_time") val rxTime: Int?,
    @ColumnInfo(name = "snr") val snr: Float?,
    @ColumnInfo(name = "rssi") val rssi: Int?,
    @ColumnInfo(name = "hop_limit") val hopLimit: Int,
    @ColumnInfo(name = "relay_node") val relayNode: Int,
    @ColumnInfo(name = "next_hop") val nextHop: Int,
    /** The `MeshPacket.TransportMechanism` value. */
    @ColumnInfo(name = "transport") val transport: Int,
    @ColumnInfo(name = "via_mqtt") val viaMqtt: Boolean,
    /** The radio replayed the packet from its node database instead of hearing it now. */
    @ColumnInfo(name = "is_replay") val isReplay: Boolean,
)
