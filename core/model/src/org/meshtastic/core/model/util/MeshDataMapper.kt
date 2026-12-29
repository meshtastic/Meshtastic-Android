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
@file:Suppress("MagicNumber")

package org.meshtastic.core.model.util

import okio.Buffer
import okio.ByteString
import okio.ByteString.Companion.toByteString
import org.meshtastic.core.model.DataPacket
import org.meshtastic.core.model.NodeAddress
import org.meshtastic.proto.Data
import org.meshtastic.proto.MeshPacket
import org.meshtastic.proto.PortNum

/** Field 1 of Data is the port. A port this build doesn't know decodes as UNKNOWN_APP with the number kept here. */
private const val PORT_FIELD = 1
private const val WIRE_VARINT = 0
private const val WIRE_FIXED64 = 1
private const val WIRE_LENGTH_DELIMITED = 2
private const val WIRE_FIXED32 = 5
private const val WIRE_TYPE_MASK = 7L
private const val FIELD_SHIFT = 3
private const val VARINT_PAYLOAD_BITS = 7
private const val VARINT_MAX_BYTES = 10
private const val VARINT_CONTINUATION = 0x80
private const val VARINT_PAYLOAD_MASK = 0x7F

/**
 * Utility class to map [MeshPacket] protobufs to [DataPacket] domain models.
 *
 * This class is platform-agnostic and can be used in shared logic.
 */
open class MeshDataMapper(private val nodeIdLookup: NodeIdLookup) {

    /** Maps a [MeshPacket] to a [DataPacket], or returns null if the packet has no decoded data. */
    open fun toDataPacket(packet: MeshPacket): DataPacket? {
        val decoded = packet.decoded ?: return null
        return DataPacket(
            from = nodeIdLookup.toNodeID(packet.from),
            to = nodeIdLookup.toNodeID(packet.to),
            time = (packet.rxTimeOrNull() ?: 0) * 1000L,
            id = packet.id,
            dataType = decoded.dataPortNumber(),
            bytes = decoded.payload.toByteArray().toByteString(),
            hopLimit = packet.hop_limit,
            channel = if (packet.pki_encrypted == true) NodeAddress.PKC_CHANNEL_INDEX else packet.channel,
            wantAck = packet.want_ack == true,
            hopStart = packet.hop_start,
            snr = packet.snrOrNull(),
            rssi = packet.rx_rssi,
            replyId = decoded.reply_id,
            relayNode = packet.relay_node,
            viaMqtt = packet.via_mqtt == true,
            emoji = decoded.emoji,
            transportMechanism = packet.transport_mechanism.value,
            xeddsaSigned = packet.xeddsa_signed,
        )
    }
}

/** The port to route by: the known [PortNum] value, or the number kept as an unknown field for UNKNOWN_APP. */
fun Data.dataPortNumber(): Int {
    if (portnum != PortNum.UNKNOWN_APP) return portnum.value
    return unknownFields.unknownPortNumber() ?: portnum.value
}

private fun ByteString.unknownPortNumber(): Int? = runCatching {
    val buffer = Buffer().write(this)
    var port: Long? = null
    while (!buffer.exhausted()) {
        val tag = buffer.readVarint()
        val wireType = (tag and WIRE_TYPE_MASK).toInt()
        if (wireType == WIRE_VARINT) {
            val value = buffer.readVarint()
            if ((tag ushr FIELD_SHIFT) == PORT_FIELD.toLong()) port = value
        } else {
            buffer.skipField(wireType)
        }
    }
    port
}
    .getOrNull()
    ?.takeIf { it in 0L..Int.MAX_VALUE.toLong() }
    ?.toInt()

private fun Buffer.readVarint(): Long {
    var result = 0L
    for (shift in 0 until VARINT_MAX_BYTES * VARINT_PAYLOAD_BITS step VARINT_PAYLOAD_BITS) {
        val byte = readByte().toInt()
        result = result or ((byte and VARINT_PAYLOAD_MASK).toLong() shl shift)
        if ((byte and VARINT_CONTINUATION) == 0) return result
    }
    error("varint longer than $VARINT_MAX_BYTES bytes")
}

private fun Buffer.skipField(wireType: Int) {
    when (wireType) {
        WIRE_FIXED64 -> skip(FIXED64_BYTES)
        WIRE_LENGTH_DELIMITED -> skip(readVarint())
        WIRE_FIXED32 -> skip(FIXED32_BYTES)
        else -> error("unsupported wire type $wireType")
    }
}

private const val FIXED64_BYTES = 8L
private const val FIXED32_BYTES = 4L
