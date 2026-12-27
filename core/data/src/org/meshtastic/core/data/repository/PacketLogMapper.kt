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

import org.meshtastic.core.database.dao.PacketLogDao
import org.meshtastic.core.database.entity.MeshPacketEntity
import org.meshtastic.core.database.entity.PacketReceptionEntity
import org.meshtastic.core.database.entity.RxSessionEntity
import org.meshtastic.core.model.MeshLog
import org.meshtastic.core.model.util.isNodeDbReplay
import org.meshtastic.core.model.util.snrOrNull
import org.meshtastic.core.repository.PacketCapture
import org.meshtastic.core.repository.ReceiveSession
import org.meshtastic.proto.Data
import org.meshtastic.proto.MeshPacket

/** Stores the packet [log] holds, which is already redacted, with its reception when it was received. */
internal suspend fun PacketLogDao.insert(log: MeshLog, capture: PacketCapture) {
    val packet = log.fromRadio.packet ?: return
    when (capture) {
        is PacketCapture.Sent -> {
            val fromNum = capture.session?.myNodeNum ?: packet.from
            insertPacket(packet.asEntity(log, fromNum, true, capture.session?.let { sessionId(it) }))
        }

        is PacketCapture.Received -> {
            val packetId = findHeard(packet) ?: insertPacket(packet.asEntity(log, packet.from, false, null))
            insertReception(packet.asReception(packetId, sessionId(capture.session), capture, log.received_date))
        }
    }
}

/**
 * The stored packet that [packet] is another hearing of. Matched by payload and not by age: the radio sends the last
 * position and telemetry of every node again on each connect, and Store & Forward sends old messages, all with a stable
 * id however long ago the first hearing was. A node with no clock keeps one id for changing values, which the payload
 * tells apart, as it does a traceroute that grew on the way.
 */
private suspend fun PacketLogDao.findHeard(packet: MeshPacket): Long? {
    val data = packet.decoded
    if (packet.id == 0 || data == null) return null
    return getReceivedPackets(packet.from, packet.id)
        .firstOrNull { it.data.portnum == data.portnum && it.data.payload == data.payload }
        ?.id
}

private suspend fun PacketLogDao.sessionId(session: ReceiveSession): Long =
    findSession(session.startedAt, session.myNodeNum, session.link?.name)
        ?: insertSession(
            RxSessionEntity(
                startedAt = session.startedAt,
                link = session.link?.name,
                myNodeNum = session.myNodeNum,
                firmwareVersion = session.firmwareVersion,
                appVersion = session.appVersion,
            ),
        )

private fun MeshPacket.asEntity(log: MeshLog, fromNum: Int, outgoing: Boolean, sessionId: Long?) = MeshPacketEntity(
    loggedAt = log.received_date,
    sessionId = sessionId,
    outgoing = outgoing,
    fromNum = fromNum,
    toNum = to,
    packetId = id,
    portNum = decoded?.portnum?.value,
    channel = channel,
    hopStart = hop_start,
    wantAck = want_ack,
    wantResponse = decoded?.want_response == true,
    pkiEncrypted = pki_encrypted,
    priority = priority.value,
    requestId = decoded?.request_id ?: 0,
    data = decoded ?: Data.Builder().build(),
)

private fun MeshPacket.asReception(
    packetId: Long,
    sessionId: Long,
    capture: PacketCapture.Received,
    receivedAt: Long,
) = PacketReceptionEntity(
    meshPacketId = packetId,
    sessionId = sessionId,
    sequence = capture.sequence,
    receivedAt = receivedAt,
    rxTime = capture.rxTime,
    snr = snrOrNull(),
    rssi = rx_rssi,
    hopLimit = hop_limit,
    relayNode = relay_node,
    nextHop = next_hop,
    transport = transport_mechanism.value,
    viaMqtt = via_mqtt,
    isReplay = isNodeDbReplay(),
)
