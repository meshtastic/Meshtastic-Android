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

import org.meshtastic.feature.map.terrain.spatial.BearingNode
import org.meshtastic.feature.map.terrain.spatial.BearingOwnFix
import org.meshtastic.feature.map.terrain.spatial.SpatialNodeSnapshot
import kotlin.time.Duration

/** Where the user stands for bearing markers, and the nodes to place around them. */
internal class BearingInputs(val own: BearingOwnFix?, val nodes: List<BearingNode>)

/**
 * The bearing markers' inputs from the table's [nodes]: the user stands at the connected radio, the only position the
 * table holds for them, and every other node is a marker candidate. With no connected radio there is no own fix.
 */
internal fun bearingInputs(nodes: List<SpatialNodeSnapshot>): BearingInputs {
    val radio = nodes.firstOrNull { it.isConnectedRadio }
    val own = radio?.let { BearingOwnFix(it.coordinate, null, RADIO_FIX_ACCURACY_METERS, Duration.ZERO) }
    val others =
        nodes
            .filterNot { it.isConnectedRadio }
            .map { BearingNode(it.id.toInt(), it.coordinate, null, 0.0, it.lastHeard.toLong()) }
    return BearingInputs(own, others)
}

/** The own fix's assumed radius: the user is taken to be near the radio they are connected to. */
internal const val RADIO_FIX_ACCURACY_METERS = 30.0
