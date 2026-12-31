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
package org.meshtastic.core.domain.usecase.settings

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.datetime.TimeZone
import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.toLocalDateTime
import okio.BufferedSink
import org.meshtastic.core.common.util.csvCell
import org.meshtastic.core.common.util.csvTextCell
import org.meshtastic.core.model.Position
import org.meshtastic.core.model.util.RANGE_TEST_PORT
import org.meshtastic.core.model.util.isNodeDbReplay
import org.meshtastic.core.model.util.positionToMeter
import org.meshtastic.core.model.util.snrOrNull
import org.meshtastic.core.repository.MeshLogRepository
import org.meshtastic.core.repository.NodeRepository
import org.meshtastic.proto.PortNum
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant
import org.meshtastic.proto.Position as ProtoPosition

/** Use case for exporting persisted packet data to a CSV format. */
@SingleIn(AppScope::class)
@Inject
open class ExportDataUseCase(
    private val nodeRepository: NodeRepository,
    private val meshLogRepository: MeshLogRepository,
) {
    /**
     * Writes all persisted packet data to the provided [BufferedSink].
     *
     * @param sink The sink to output the CSV data to.
     * @param myNodeNum The node number of the current device.
     * @param filterPortnum If provided, only packets with this port number will be exported.
     */
    @Suppress("detekt:CyclomaticComplexMethod", "detekt:LongMethod", "detekt:NestedBlockDepth")
    suspend operator fun invoke(sink: BufferedSink, myNodeNum: Int, filterPortnum: Int? = null) {
        val nodes = nodeRepository.nodeDBbyNum.value
        val positionToPos: (ProtoPosition?) -> Position? = { meshPosition ->
            meshPosition?.let { Position(it) }?.takeIf { it.isValid() }
        }

        val nodePositions = mutableMapOf<Int, ProtoPosition?>()
        // Until the log has a position for a node, its stored one stands in, but not on rows older than that position.
        val positionAt: (Int, Long) -> ProtoPosition? = { nodeNum, receivedDate ->
            nodePositions[nodeNum]
                ?: nodes[nodeNum]?.position?.takeIf { it.time <= receivedDate.milliseconds.inWholeSeconds }
        }

        @Suppress("MaxLineLength")
        sink.writeUtf8(
            "\"date\",\"time\",\"from\",\"sender name\",\"sender lat\",\"sender long\",\"rx lat\",\"rx long\",\"rx elevation\",\"rx snr\",\"distance(m)\",\"hop limit\",\"hop start\",\"relay node\",\"payload\",\"link\",\"connected\",\"replay\"\n",
        )

        meshLogRepository.readAllLogsInReceiveOrder().collect { packet ->
            // Logged on every connect by earlier versions.
            packet.nodeInfo?.let { nodeInfo ->
                positionToPos.invoke(nodeInfo.position)?.let { nodePositions[nodeInfo.num] = nodeInfo.position }
            }

            packet.meshPacket?.let { proto ->
                packet.position?.let { position ->
                    positionToPos.invoke(position)?.let {
                        nodePositions[proto.from.takeIf { it != 0 } ?: myNodeNum] = position
                    }
                }

                // Rows are limited to receptions that carried an SNR measurement. Gating on `snrOrNull()` rather than
                // `rx_snr != 0f` keeps a genuine 0 dB reading in the export.
                val rxSnrOrNull = proto.snrOrNull()
                if (
                    (filterPortnum == null || (proto.decoded?.portnum?.value ?: 0) == filterPortnum) &&
                    rxSnrOrNull != null
                ) {
                    val timeZone = TimeZoneContext.System.currentTimeZone()
                    val rxDateTime =
                        localDateTime(packet.received_date, timeZone).split(' ').joinToString(",") { csvCell(it) }
                    val rxFrom = proto.from.toUInt()
                    val senderName = nodes[proto.from]?.user?.long_name ?: ""

                    val senderPosition = positionAt(proto.from, packet.received_date)
                    val senderPos = positionToPos.invoke(senderPosition)
                    val senderLat = senderPos?.latitude ?: ""
                    val senderLong = senderPos?.longitude ?: ""

                    val rxPosition = positionAt(myNodeNum, packet.received_date)
                    val rxPos = positionToPos.invoke(rxPosition)
                    val rxLat = rxPos?.latitude ?: ""
                    val rxLong = rxPos?.longitude ?: ""
                    val rxAlt = rxPos?.altitude ?: ""
                    val rxSnr = rxSnrOrNull

                    val dist =
                        if (senderPosition == null || rxPosition == null || senderPos == null || rxPos == null) {
                            ""
                        } else {
                            positionToMeter(Position(rxPosition), Position(senderPosition)).roundToInt().toString()
                        }

                    val hopLimit = proto.hop_limit
                    // hop_start lets a reader derive hops-away (hop_start - hop_limit) alongside hop_limit.
                    val hopStart = proto.hop_start
                    // relay_node carries only the last byte of the relaying node's NodeNum (0 means unset).
                    // Emit it as a hex byte so it can be matched against the tail of a node id (e.g. !a1b2c3d4 ->
                    // "d4").
                    val relayNode = proto.relay_node.takeIf { it != 0 }?.let { it.toByte().toHexString() } ?: ""
                    val decoded = proto.decoded
                    val encrypted = proto.encrypted
                    val payload =
                        when {
                            (decoded?.portnum?.value ?: 0) !in TEXT_PAYLOAD_PORTS -> "<${decoded?.portnum}>"
                            decoded != null -> decoded.payload.utf8()
                            encrypted != null -> "${encrypted.size} encrypted bytes"
                            else -> ""
                        }

                    // Numeric and app-formatted columns use csvCell; remote-supplied text (name, payload) uses
                    // csvTextCell so a leading formula character is neutralized.
                    val cells =
                        listOf(
                            rxDateTime,
                            csvCell(rxFrom),
                            csvTextCell(senderName),
                            csvCell(senderLat),
                            csvCell(senderLong),
                            csvCell(rxLat),
                            csvCell(rxLong),
                            csvCell(rxAlt),
                            csvCell(rxSnr),
                            csvCell(dist),
                            csvCell(hopLimit),
                            csvCell(hopStart),
                            csvCell(relayNode),
                            csvTextCell(payload),
                            // Blank on rows from before 2.8.7, which do not say how they arrived.
                            csvCell(packet.session?.link?.name.orEmpty()),
                            csvCell(packet.session?.let { localDateTime(it.startedAt, timeZone) }.orEmpty()),
                            csvCell(packet.sequence?.let { proto.isNodeDbReplay() }?.toString().orEmpty()),
                        )
                    sink.writeUtf8(cells.joinToString(",", postfix = "\n"))
                }
            }
        }
        sink.flush()
    }
}

/** The date and the time to the second, separated by a space. */
private fun localDateTime(epochMillis: Long, timeZone: TimeZone): String {
    val dateTime = Instant.fromEpochMilliseconds(epochMillis).toLocalDateTime(timeZone)
    return "${dateTime.date} ${dateTime.time.toString().substringBefore('.')}"
}

private val TEXT_PAYLOAD_PORTS = setOf(PortNum.TEXT_MESSAGE_APP.value, RANGE_TEST_PORT.value)
