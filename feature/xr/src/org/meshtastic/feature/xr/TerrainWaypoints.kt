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

package org.meshtastic.feature.xr

import org.meshtastic.feature.map.terrain.spatial.SpatialCircle
import org.meshtastic.feature.map.terrain.spatial.SpatialTerrainGeometry
import org.meshtastic.feature.map.terrain.spatial.SpatialWaypointSnapshot
import org.meshtastic.feature.map.terrain.spatial.Vec3

/** Where a waypoint stands on the table: its foot on the ground and the top of its pin. */
internal class WaypointMarker(val waypoint: SpatialWaypointSnapshot, val foot: Vec3) {
    val top: Vec3
        get() = Vec3(foot.x, foot.y + WAYPOINT_HEIGHT, foot.z)
}

/** The waypoints inside [circle], standing on [geometry]'s ground. */
internal fun waypointMarkers(
    geometry: SpatialTerrainGeometry,
    waypoints: List<SpatialWaypointSnapshot>,
    circle: SpatialCircle,
): List<WaypointMarker> = waypoints
    .filter { circle.contains(it.coordinate) }
    .map { WaypointMarker(it, geometry.surfacePosition(it.coordinate)) }

/** A waypoint's chip: its icon and name, and where the middle of the chip stands above its pin. */
internal class WaypointChip(val id: Int, val label: String, val at: Vec3)

/**
 * What the waypoints put on the table, apart from the nodes: a short pin for each in the waypoint color and a chip with
 * its icon and name. Waypoints are only shown, so they are never among [NodeLayers]' markers, which links, relays and
 * taps choose from.
 */
internal class WaypointLayer(
    val markers: List<WaypointMarker>,
    val mesh: TerrainMeshData?,
    val chips: List<WaypointChip>,
    /** The waypoints' geofence outlines, draped on the ground. */
    val fences: TerrainMeshData?,
)

/** The waypoint layer for the waypoints inside [circle], standing on [geometry]'s ground. */
internal fun waypointLayer(
    geometry: SpatialTerrainGeometry,
    waypoints: List<SpatialWaypointSnapshot>,
    circle: SpatialCircle,
): WaypointLayer {
    val markers = waypointMarkers(geometry, waypoints, circle)
    return WaypointLayer(
        markers,
        waypointMeshData(markers),
        waypointChips(markers),
        fenceMeshData(geometry, waypoints, circle),
    )
}

/** A stalk and a ball for each pin, shorter than a node's. Null with no waypoints in view. */
internal fun waypointMeshData(markers: List<WaypointMarker>): TerrainMeshData? {
    val acc = MeshAccumulator()
    for (marker in markers) {
        val foot = marker.foot
        acc.box(foot.x, foot.y + WAYPOINT_HEIGHT / 2, foot.z, PIN_STALK, WAYPOINT_HEIGHT / 2, PIN_STALK, WAYPOINT_STALK)
        acc.sphere(foot.x, marker.top.y, foot.z, PIN_RADIUS, WAYPOINT_COLOR)
    }
    return acc.build().takeIf { it.vertexCount > 0 }
}

/** The chip for each of the first [MAX_WAYPOINT_CHIPS] waypoints by id, just above its pin. */
internal fun waypointChips(markers: List<WaypointMarker>): List<WaypointChip> = markers
    .sortedBy { it.waypoint.id }
    .take(MAX_WAYPOINT_CHIPS)
    .map {
        WaypointChip(
            it.waypoint.id,
            waypointLabel(it.waypoint),
            Vec3(it.top.x, it.top.y + CHIP_LIFT + CHIP_HALF_HEIGHT, it.top.z),
        )
    }

/** The icon and the name, which is cut short to fit the chip's plate. */
internal fun waypointLabel(waypoint: SpatialWaypointSnapshot): String {
    val name = waypoint.name.trim()
    val cut = name.offsetByCodePoints(0, minOf(MAX_WAYPOINT_NAME, name.codePointCount(0, name.length)))
    val shown = if (cut < name.length) name.substring(0, cut) + "…" else name
    return if (shown.isEmpty()) waypoint.icon else "${waypoint.icon} $shown"
}

/** The one color of every waypoint's pin and chip, apart from the nodes' own. */
internal val WAYPOINT_COLOR = Rgb(0.98f, 0.72f, 0.16f)
private val WAYPOINT_STALK = Rgb(0.92f, 0.92f, 0.94f)

/** Shorter than a node's pin, so a waypoint reads as marked ground and not as a node. */
internal const val WAYPOINT_HEIGHT = 0.02f

/** The most waypoint chips on the table: each is an entity and an image of its own, besides the nodes'. */
internal const val MAX_WAYPOINT_CHIPS = 12
private const val MAX_WAYPOINT_NAME = 8
