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
package org.meshtastic.feature.map.terrain.spatial

/** Which nodes the radio has heard again since the last look, by their last-heard time. */
class HeardTracker {
    private val lastHeard = HashMap<Long, Int>()

    /** The ids in [nodes] whose last-heard time changed since the last call; a node seen for the first time is not. */
    fun heardAgain(nodes: List<SpatialNodeSnapshot>): List<Long> = nodes.mapNotNull { node ->
        val before = lastHeard.put(node.id, node.lastHeard)
        node.id.takeIf { before != null && before != node.lastHeard }
    }
}
