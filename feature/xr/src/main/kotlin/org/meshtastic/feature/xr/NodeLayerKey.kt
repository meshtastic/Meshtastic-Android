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

import org.meshtastic.feature.map.terrain.spatial.LatLon
import org.meshtastic.feature.map.terrain.spatial.SpatialCircle
import org.meshtastic.feature.map.terrain.spatial.SpatialFrame
import org.meshtastic.feature.map.terrain.spatial.SpatialNodeSnapshot
import org.meshtastic.feature.map.terrain.spatial.SpatialTerrainGeometry
import org.meshtastic.feature.map.terrain.spatial.SpatialWaypointSnapshot
import kotlin.math.cos
import kotlin.math.sqrt

/**
 * What the node layers are drawn from: the nodes inside [circle] by id, without when each was last heard, which drives
 * comets and not what is drawn.
 */
internal fun nodeLayerKey(nodes: List<SpatialNodeSnapshot>, circle: SpatialCircle): List<SpatialNodeSnapshot> =
    nodes.filter { circle.contains(it.coordinate) }.map { it.copy(lastHeard = 0) }.sortedBy { it.id }

/**
 * The waypoints by id that the waypoint layer is drawn from: those inside [circle], whose pins and chips are drawn, and
 * those outside it whose geofence reaches it, of which only the fence is.
 */
internal fun waypointKey(
    waypoints: List<SpatialWaypointSnapshot>,
    circle: SpatialCircle,
): List<SpatialWaypointSnapshot> =
    waypoints.filter { circle.contains(it.coordinate) || fenceReaches(it, circle) }.sortedBy { it.id }

/** Whether [waypoint]'s ring comes within [circle], or its box overlaps the square round it. */
internal fun fenceReaches(waypoint: SpatialWaypointSnapshot, circle: SpatialCircle): Boolean {
    val gap = circle.distanceMeters(waypoint.coordinate) - circle.radiusMeters
    val ring = waypoint.fenceRadiusMeters?.let { gap <= it }
    val box =
        waypoint.fenceBox?.let {
            val square = circle.bounds
            it.south <= square.north && it.north >= square.south && it.west <= square.east && it.east >= square.west
        }
    return ring == true || box == true
}

/** One cell of the ground grid in meters: the finest move the table can show. */
internal fun cellMeters(geometry: SpatialTerrainGeometry): Double =
    geometry.transform.frame.widthMeters / geometry.columns

/** Whether [now] is more than [cellMeters] from [drawn], the position a node was last drawn at. */
internal fun movedBeyond(drawn: LatLon, now: LatLon, cellMeters: Double): Boolean {
    val east =
        (now.longitude - drawn.longitude) *
            SpatialFrame.METERS_PER_DEGREE_LATITUDE *
            cos(Math.toRadians(drawn.latitude))
    val north = (now.latitude - drawn.latitude) * SpatialFrame.METERS_PER_DEGREE_LATITUDE
    return sqrt(east * east + north * north) > cellMeters
}

/**
 * Whether the node layers drawn from the [drawn] key are out of date with the [now] key (both from [nodeLayerKey]): a
 * node that came or went, any change but a position, or a node more than a cell from where it was drawn. A smaller move
 * waits, so a node on a cell's edge does not redraw with every fix.
 */
internal fun layersStale(
    drawn: List<SpatialNodeSnapshot>,
    now: List<SpatialNodeSnapshot>,
    cellMeters: Double,
): Boolean = drawn.size != now.size ||
    drawn.zip(now).any { (was, current) ->
        was.id != current.id ||
            was.copy(coordinate = current.coordinate) != current ||
            movedBeyond(was.coordinate, current.coordinate, cellMeters)
    }

/**
 * Suspends until [flying] is false, or [boundSeconds] have gone by in [frame] steps, so a swap lands between comets and
 * never cuts one short. [frame] suspends for a frame and returns the seconds it took.
 */
internal suspend fun awaitNoFlight(flying: () -> Boolean, boundSeconds: Double, frame: suspend () -> Double) {
    var waited = 0.0
    while (flying() && waited < boundSeconds) waited += frame()
}
