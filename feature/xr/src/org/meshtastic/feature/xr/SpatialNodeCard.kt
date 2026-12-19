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
package org.meshtastic.feature.xr

import org.meshtastic.core.model.Node
import org.meshtastic.core.model.effectiveLongName
import org.meshtastic.core.model.util.precisionRadiusMetersOrNull
import org.meshtastic.proto.Config

/** How far a node is from the connected radio, as its card words it. */
sealed interface SpatialNodeHops {
    /** Heard over MQTT, whatever hop count came with it. */
    data object Mqtt : SpatialNodeHops

    /** Heard by the connected radio itself. */
    data object Direct : SpatialNodeHops

    /** Heard through [hops] relays. */
    data class Relayed(val hops: Int) : SpatialNodeHops
}

/**
 * What the card of a node picked on the table shows. [hops] and [snr] are null for the connected radio, which is not
 * heard over the air, and when the node has no reading; [altitudeMeters] is null when its position reports none.
 */
data class SpatialNodeCard(
    val num: Int,
    val shortName: String,
    val longName: String,
    /** The node's text and badge colors, as its chip has them everywhere else. */
    val colors: Pair<Int, Int>,
    val isConnectedRadio: Boolean,
    val role: Config.DeviceConfig.Role,
    val lastHeard: Int,
    val isOnline: Boolean,
    val hops: SpatialNodeHops?,
    val snr: Float?,
    val altitudeMeters: Int?,
    val coordinates: String,
    val isPrecise: Boolean,
)

/** The card for [node], or null when it has no position to pin a card to. */
fun spatialNodeCard(node: Node, ourNodeNum: Int?): SpatialNodeCard? {
    val position = node.validPosition ?: return null
    val isConnectedRadio = node.num == ourNodeNum
    val hops =
        when {
            isConnectedRadio -> null
            node.viaMqtt -> SpatialNodeHops.Mqtt
            node.hopsAway < 0 -> null
            node.hopsAway == 0 -> SpatialNodeHops.Direct
            else -> SpatialNodeHops.Relayed(node.hopsAway)
        }
    return SpatialNodeCard(
        num = node.num,
        shortName = node.user.short_name,
        longName = node.effectiveLongName,
        colors = node.colors,
        isConnectedRadio = isConnectedRadio,
        role = node.user.role,
        lastHeard = node.lastHeard,
        isOnline = node.isOnline,
        hops = hops,
        snr = node.snrOrNull.takeUnless { isConnectedRadio },
        altitudeMeters = position.altitude?.takeIf { it != 0 },
        coordinates = node.gpsString(),
        isPrecise = precisionRadiusMetersOrNull(position.precision_bits) == null,
    )
}
