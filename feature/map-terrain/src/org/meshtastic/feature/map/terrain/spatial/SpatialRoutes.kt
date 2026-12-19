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

/**
 * One stored trace route answer. [forward] runs from the node that traced to its target and [back] from the target to
 * the tracer, ends included; [back] is empty when the answer carried no return path. [positions] is where each node was
 * when the route was traced.
 */
data class SpatialRouteRecord(
    val id: String,
    val timeMillis: Long,
    val originName: String,
    val targetName: String,
    val forward: List<Long>,
    val back: List<Long>,
    val positions: Map<Long, LatLon>,
)

/** A node on a trace route, where it was when the route was traced. */
data class SpatialRoutePoint(val num: Long, val coordinate: LatLon)

/**
 * A trace route in the spatial map's picker. [forward] and [back] hold only the hops that had a position; [hopsTowards]
 * and [hopsBack] count every relay, and [hopsBack] is null when the answer carried no return path.
 */
data class SpatialRouteEntry(
    val id: String,
    val timeMillis: Long,
    val originName: String,
    val targetName: String,
    val hopsTowards: Int,
    val hopsBack: Int?,
    val forward: List<SpatialRoutePoint>,
    val back: List<SpatialRoutePoint>,
) {
    /** How the picker words the hops: one count when both ways agree or there is no way back. */
    val hops: SpatialRouteHops
        get() =
            when {
                hopsBack != null && hopsBack != hopsTowards -> SpatialRouteHops.OutAndBack(hopsTowards, hopsBack)
                hopsTowards == 0 -> SpatialRouteHops.Direct
                else -> SpatialRouteHops.Each(hopsTowards)
            }

    /** When the picker says the route came back: an answer stamped ahead of this clock reads as now. */
    fun shownTimeMillis(nowMillis: Long): Long = minOf(timeMillis, nowMillis)
}

/** The hop count a picker row shows. */
sealed interface SpatialRouteHops {
    /** No relay either way. */
    data object Direct : SpatialRouteHops

    /** The same count both ways, or the only count there is. */
    data class Each(val hops: Int) : SpatialRouteHops

    /** A different count each way. */
    data class OutAndBack(val out: Int, val back: Int) : SpatialRouteHops
}

/** How many routes the spatial map's trace route picker lists. */
const val SPATIAL_ROUTE_LIMIT = 20

private const val DRAWABLE_POINTS = 2

/**
 * The picker's list: the newest [limit] of [records] the map can draw, newest first, a tie going to the greater id. A
 * route can be drawn when two nodes on its way out have a position; a hop without one is passed over.
 */
fun spatialRouteEntries(records: List<SpatialRouteRecord>, limit: Int = SPATIAL_ROUTE_LIMIT): List<SpatialRouteEntry> =
    records
        .mapNotNull(::entryOf)
        .sortedWith(compareByDescending<SpatialRouteEntry> { it.timeMillis }.thenByDescending { it.id })
        .take(limit)

private fun entryOf(record: SpatialRouteRecord): SpatialRouteEntry? {
    fun points(hops: List<Long>) = hops.mapNotNull { num ->
        record.positions[num]?.let { SpatialRoutePoint(num, it) }
    }
    val forward = points(record.forward)
    return if (forward.size < DRAWABLE_POINTS) {
        null
    } else {
        SpatialRouteEntry(
            id = record.id,
            timeMillis = record.timeMillis,
            originName = record.originName,
            targetName = record.targetName,
            hopsTowards = relays(record.forward),
            hopsBack = record.back.takeIf { it.isNotEmpty() }?.let(::relays),
            forward = forward,
            back = points(record.back),
        )
    }
}

private fun relays(path: List<Long>): Int = (path.size - 2).coerceAtLeast(0)
