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
package org.meshtastic.feature.xr.showcase

import org.meshtastic.feature.map.terrain.spatial.SpatialNodeSnapshot
import org.meshtastic.feature.node.showcase.ShowcaseRackNode

/** The rack's order: the connected radio, then favorites, then the most recently heard, at most [LIMIT] nodes. */
object ShowcaseNodeOrder {
    const val LIMIT = 500

    /** [nodes] in showcase order; a node never heard goes after every heard one, and ties go by node number. */
    fun order(nodes: List<SpatialNodeSnapshot>, limit: Int = LIMIT): List<SpatialNodeSnapshot> = nodes
        .sortedWith(
            compareByDescending<SpatialNodeSnapshot> { it.isConnectedRadio }
                .thenByDescending { it.isFavorite }
                .thenByDescending { it.lastHeard > 0 }
                .thenByDescending { it.lastHeard }
                .thenBy { it.id },
        )
        .take(limit)

    /** What [ShowcaseLayout] needs from each node. */
    fun rackNodes(ordered: List<SpatialNodeSnapshot>): List<ShowcaseRackNode> = ordered.map {
        ShowcaseRackNode(it.id.toInt(), it.isOnline, it.isConnectedRadio)
    }
}

/** A rack cell's color, from the node's ARGB [color]: online lit, offline mostly gray and dim with a hint of it. */
object ShowcaseRackColors {
    private const val ONLINE_LEVEL = 0.9f
    private const val OFFLINE_LEVEL = 0.3f
    private const val OFFLINE_MIX = 0.3f
    private const val GRAY = 0.5f
    private const val BYTE = 255f
    private const val BYTE_MASK = 0xFF
    private const val RED_SHIFT = 16
    private const val GREEN_SHIFT = 8

    /** Red, green and blue, each 0 to 1. */
    fun cell(color: Int, isOnline: Boolean): FloatArray {
        val mix = if (isOnline) 1f else OFFLINE_MIX
        val level = if (isOnline) ONLINE_LEVEL else OFFLINE_LEVEL
        return intArrayOf(color shr RED_SHIFT, color shr GREEN_SHIFT, color)
            .map { ((it and BYTE_MASK) / BYTE * mix + GRAY * (1 - mix)) * level }
            .toFloatArray()
    }
}
