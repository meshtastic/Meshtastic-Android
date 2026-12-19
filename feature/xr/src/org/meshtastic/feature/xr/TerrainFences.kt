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

import org.meshtastic.core.common.util.Geodesy
import org.meshtastic.feature.map.terrain.GeoBounds
import org.meshtastic.feature.map.terrain.spatial.LatLon
import org.meshtastic.feature.map.terrain.spatial.SpatialCircle
import org.meshtastic.feature.map.terrain.spatial.SpatialFrame
import org.meshtastic.feature.map.terrain.spatial.SpatialTerrainGeometry
import org.meshtastic.feature.map.terrain.spatial.SpatialWaypointSnapshot
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The geofences of [waypoints] as outlines draped on [geometry]'s ground, in the waypoint color, with no fill: a ring
 * for a radius and a rectangle for a box, each drawn on its own. A step is about one grid cell. Only the part of an
 * outline inside [circle] is drawn, each segment clipped to it, so one that runs off the table is cut at its rim. A
 * ring too small to show is left out. Null when nothing is left to draw.
 */
internal fun fenceMeshData(
    geometry: SpatialTerrainGeometry,
    waypoints: List<SpatialWaypointSnapshot>,
    circle: SpatialCircle,
): TerrainMeshData? {
    val frame = geometry.transform.frame
    val cell = cellMeters(geometry)
    val acc = MeshAccumulator()
    var segments = 0
    fun draw(loop: List<LatLon>) {
        for ((from, to) in loop.zipWithNext()) {
            if (segments >= MAX_FENCE_SEGMENTS) return
            val (start, end) = clipToCircle(from, to, circle) ?: continue
            acc.rod(
                geometry.surfacePosition(start, FENCE_LIFT),
                geometry.surfacePosition(end, FENCE_LIFT),
                FENCE_HALF,
                WAYPOINT_COLOR,
            )
            segments++
        }
    }
    for (waypoint in waypoints) {
        val radius = waypoint.fenceRadiusMeters
        if (radius != null && radius * geometry.transform.scale >= 2 * FENCE_HALF) {
            draw(ringLoop(frame, waypoint.coordinate, radius.toDouble(), cell))
        }
        waypoint.fenceBox?.let { draw(boxLoop(frame, it, cell)) }
    }
    return acc.build().takeIf { it.vertexCount > 0 }
}

/**
 * The part of the straight segment [from]-[to] inside [circle], in the flat-earth meters [SpatialCircle.contains]
 * measures in, or null when none of it is. An end already inside is returned as it is.
 */
internal fun clipToCircle(from: LatLon, to: LatLon, circle: SpatialCircle): Pair<LatLon, LatLon>? {
    val east = circle.metersPerDegreeLongitude
    val north = Geodesy.METERS_PER_DEGREE_LATITUDE
    val x = (from.longitude - circle.longitude) * east
    val z = (from.latitude - circle.latitude) * north
    val dx = (to.longitude - from.longitude) * east
    val dz = (to.latitude - from.latitude) * north
    // |(x, z) + t (dx, dz)| = r, as a t² + 2 halfB t + c = 0.
    val a = dx * dx + dz * dz
    val halfB = x * dx + z * dz
    val c = x * x + z * z - circle.radiusMeters * circle.radiusMeters
    val discriminant = halfB * halfB - a * c
    if (a == 0.0 || discriminant < 0) return null
    val root = sqrt(discriminant)
    val enter = max(0.0, (-halfB - root) / a)
    val leave = min(1.0, (-halfB + root) / a)
    fun at(t: Double) = LatLon(
        from.latitude + (to.latitude - from.latitude) * t,
        from.longitude + (to.longitude - from.longitude) * t,
    )
    return if (enter < leave) (if (enter == 0.0) from else at(enter)) to (if (leave == 1.0) to else at(leave)) else null
}

/** A closed loop of points round [center] at [radius] meters, a step of about [cell] apart. */
private fun ringLoop(frame: SpatialFrame, center: LatLon, radius: Double, cell: Double): List<LatLon> {
    val count = ceil(2 * PI * radius / cell).toInt().coerceIn(MIN_RING_STEPS, MAX_RING_STEPS)
    val ring =
        (0 until count).map {
            val angle = 2 * PI * it / count
            LatLon(
                center.latitude + radius * cos(angle) / Geodesy.METERS_PER_DEGREE_LATITUDE,
                center.longitude + radius * sin(angle) / frame.metersPerDegreeLongitude,
            )
        }
    return ring + ring.first()
}

/** A closed loop round [box] along its edges, which are lines of constant latitude and longitude. */
private fun boxLoop(frame: SpatialFrame, box: GeoBounds, cell: Double): List<LatLon> {
    val southWest = LatLon(box.south, box.west)
    val southEast = LatLon(box.south, box.east)
    val northEast = LatLon(box.north, box.east)
    val northWest = LatLon(box.north, box.west)
    fun edge(from: LatLon, to: LatLon): List<LatLon> {
        val east = (to.longitude - from.longitude) * frame.metersPerDegreeLongitude
        val north = (to.latitude - from.latitude) * Geodesy.METERS_PER_DEGREE_LATITUDE
        val steps = ceil(hypot(east, north) / cell).toInt().coerceIn(1, MAX_EDGE_STEPS)
        return (0 until steps).map {
            val t = it.toDouble() / steps
            val latitude = from.latitude + (to.latitude - from.latitude) * t
            val longitude = from.longitude + (to.longitude - from.longitude) * t
            LatLon(latitude, longitude)
        }
    }
    return edge(southWest, southEast) +
        edge(southEast, northEast) +
        edge(northEast, northWest) +
        edge(northWest, southWest) +
        southWest
}

/** The outline's rod, half its width and how far it rides above the ground, in model units. */
internal const val FENCE_HALF = 0.0007f
internal const val FENCE_LIFT = 0.002f
private const val MIN_RING_STEPS = 24
private const val MAX_RING_STEPS = 256
private const val MAX_EDGE_STEPS = 128

/** The most rods in all the fences on the table. */
internal const val MAX_FENCE_SEGMENTS = 4096
