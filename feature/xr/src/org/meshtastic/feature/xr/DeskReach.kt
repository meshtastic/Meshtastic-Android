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

import kotlin.math.max
import kotlin.math.sqrt

/** Where on a plane, in its frame, a table sent to it lands, and how far that is from where the table was. */
data class DeskReach(val spot: DeskSpot, val distance: Float)

/**
 * Where a table at ([x], [y], [z]) in a plane's frame lands when sent to the plane: the nearest point of the plane's
 * surface that keeps a table of [radius] on it, or its middle when the plane is smaller than the table. Null when that
 * point is farther than [reach].
 */
fun deskReach(x: Float, y: Float, z: Float, plane: DeskExtents, radius: Float, reach: Float): DeskReach? {
    val halfWidth = max(0f, plane.width / 2f - radius)
    val halfDepth = max(0f, plane.depth / 2f - radius)
    val spot = DeskSpot(x.coerceIn(-halfWidth, halfWidth), z.coerceIn(-halfDepth, halfDepth))
    val dx = x - spot.x
    val dz = z - spot.z
    val distance = sqrt(dx * dx + y * y + dz * dz)
    return if (distance <= reach) DeskReach(spot, distance) else null
}

/** A plane's size: [width] along its x and [depth] along its z, centered on its origin. */
data class DeskExtents(val width: Float, val depth: Float)

/** The index of the nearest of [reaches], skipping planes out of reach, or null when none is in reach. */
fun nearestDesk(reaches: List<DeskReach?>): Int? =
    reaches.indices.filter { reaches[it] != null }.minByOrNull { reaches[it]?.distance ?: Float.MAX_VALUE }

/**
 * Whether the table's desk chip is offered: always while the table is on a desk so it can be let go, otherwise once the
 * session has started and a press can snap or may still ask for scene understanding.
 */
fun deskChipShown(started: Boolean, anchored: Boolean, canSnap: Boolean, mayPrompt: Boolean): Boolean =
    anchored || (started && (canSnap || mayPrompt))

/** How far away a desk may be for the chip to send the table to it. */
const val DESK_REACH_METERS = 3f
