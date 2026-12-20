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

import android.graphics.Color
import org.meshtastic.feature.map.terrain.spatial.SpatialCircle
import org.meshtastic.feature.map.terrain.spatial.SpatialNodeSnapshot
import org.meshtastic.feature.map.terrain.spatial.SpatialSignal
import org.meshtastic.feature.map.terrain.spatial.SpatialTerrainGeometry
import org.meshtastic.feature.map.terrain.spatial.Vec3
import kotlin.math.sqrt

/** Where a node stands on the table: its foot on the ground and the top of its pin or tower. */
internal class NodeMarker(val node: SpatialNodeSnapshot, val foot: Vec3) {
    val height: Float
        get() = if (node.isInfrastructure) TOWER_HEIGHT else PIN_HEIGHT

    val top: Vec3
        get() = Vec3(foot.x, foot.y + height, foot.z)

    val color: Rgb
        get() {
            val own = if (node.color == 0) PIN else node.color.toRgb()
            return if (node.isOnline) own else own.scaled(OFFLINE_DIM)
        }
}

/**
 * What the mesh's nodes put on the table, apart from the ground they stand on: a pin for each, its chip, the way a
 * comet flies in from each one the radio hears and along each way of the trace route.
 */
internal class NodeLayers(
    val markers: List<NodeMarker>,
    val mesh: TerrainMeshData?,
    val chips: List<TerrainChip>,
    val links: Map<Long, CometPath>,
    val routes: List<CometPath>,
)

/**
 * The node layers for the nodes inside [circle], standing on [geometry]'s ground, with [route] over them. The nodes in
 * [keep] have a chip even when they are past the cut.
 */
internal fun nodeLayers(
    geometry: SpatialTerrainGeometry,
    nodes: List<SpatialNodeSnapshot>,
    circle: SpatialCircle,
    route: TerrainRoute?,
    keep: Set<Long> = emptySet(),
    meshLinks: List<TerrainLink> = emptyList(),
): NodeLayers {
    val markers = nodeMarkers(geometry, nodes, circle)
    return NodeLayers(
        markers = markers,
        mesh = markerMeshData(markers, route, meshLinks),
        chips = terrainChips(markers, keep),
        links = linkPaths(markers),
        routes = routePaths(markers, route),
    )
}

/** The nodes inside [circle], standing on [geometry]'s ground. */
internal fun nodeMarkers(
    geometry: SpatialTerrainGeometry,
    nodes: List<SpatialNodeSnapshot>,
    circle: SpatialCircle,
): List<NodeMarker> =
    nodes.filter { circle.contains(it.coordinate) }.map { NodeMarker(it, geometry.surfacePosition(it.coordinate)) }

/**
 * A trace route to draw: the nodes a request passed on its way out, the radio first, and the ones the answer passed on
 * its way back.
 */
data class TerrainRoute(val forward: List<Long>, val back: List<Long>)

/** The way a comet flies in from each node the radio hears directly, in the link's color, by node. */
internal fun linkPaths(markers: List<NodeMarker>): Map<Long, CometPath> {
    val radio = markers.firstOrNull { it.node.isConnectedRadio } ?: return emptyMap()
    return markers
        .filter { it.node.isDirect }
        .associate { it.node.id to CometPath(listOf(it.top to radio.top), signalColor(it.node.signal)) }
}

/**
 * The way out and the way back of [route], in the 2D map's colors for them. A hop with no marker is passed over, so the
 * line carries on to the next one that has. Each way keeps to the right of its own direction, so the two run side by
 * side instead of one hiding the other.
 */
internal fun routePaths(markers: List<NodeMarker>, route: TerrainRoute?): List<CometPath> {
    route ?: return emptyList()
    val tops = markers.associate { it.node.id to it.top }
    fun legs(hops: List<Long>) = hops
        .mapNotNull { tops[it] }
        .zipWithNext()
        .filter { (a, b) -> a != b }
        .map { (a, b) ->
            val dx = b.x - a.x
            val dz = b.z - a.z
            val length = sqrt(dx * dx + dz * dz).coerceAtLeast(MIN_LENGTH)
            val sx = -dz / length * ROUTE_SHIFT
            val sz = dx / length * ROUTE_SHIFT
            Vec3(a.x + sx, a.y, a.z + sz) to Vec3(b.x + sx, b.y, b.z + sz)
        }
    return listOf(CometPath(legs(route.forward), ROUTE_OUT), CometPath(legs(route.back), ROUTE_BACK)).filter {
        it.legs.isNotEmpty()
    }
}

/**
 * A pin for each node in its own color, a tower for a router, repeater or client base, an arc from the connected radio
 * to each node it hears directly, colored by how well, a thin straight line for each of [meshLinks], and [route] over
 * them, its way out drawn the heavier. Null with no nodes in view.
 */
internal fun markerMeshData(
    markers: List<NodeMarker>,
    route: TerrainRoute? = null,
    meshLinks: List<TerrainLink> = emptyList(),
): TerrainMeshData? {
    val acc = MeshAccumulator()
    for (marker in markers) {
        val foot = marker.foot
        val node = marker.node
        if (node.isInfrastructure) {
            val split = marker.height * TOWER_BASE_SHARE
            acc.box(foot.x, foot.y + split / 2, foot.z, TOWER_BASE, split / 2, TOWER_BASE, TOWER)
            val mast = marker.height - split
            acc.box(foot.x, foot.y + split + mast / 2, foot.z, PIN_STALK, mast / 2, PIN_STALK, TOWER)
            acc.sphere(foot.x, foot.y + split, foot.z, PIN_RADIUS * TOWER_BALL, marker.color)
            acc.sphere(foot.x, marker.top.y, foot.z, BEACON_RADIUS, BEACON)
        } else {
            acc.box(foot.x, foot.y + marker.height / 2, foot.z, PIN_STALK, marker.height / 2, PIN_STALK, STALK)
            val radius = if (node.isConnectedRadio) PIN_RADIUS * RADIO_BALL else PIN_RADIUS
            acc.sphere(foot.x, marker.top.y, foot.z, radius, if (node.isConnectedRadio) RADIO else marker.color)
        }
    }
    val radio = markers.firstOrNull { it.node.isConnectedRadio }
    if (radio != null) {
        for (marker in markers) {
            if (marker.node.isDirect) acc.arc(radio.top, marker.top, ARC_HALF_WIDTH, signalColor(marker.node.signal))
        }
    }
    linkLines(markers, meshLinks).forEach { acc.link(it) }
    for ((index, path) in routePaths(markers, route).withIndex()) {
        val half = if (index == 0) ROUTE_OUT_HALF_WIDTH else ROUTE_BACK_HALF_WIDTH
        path.legs.forEach { (from, to) -> acc.arc(from, to, half, path.color) }
    }
    return acc.build().takeIf { it.vertexCount > 0 }
}

/** A rod thinner than the radio's arcs and straight where they rise, so the two kinds of link tell apart. */
private fun MeshAccumulator.link(line: LinkLine) {
    val length = distance(line.from, line.to)
    if (length < MIN_LINK_LENGTH) return
    val drawn = if (line.isDashed) dashes(length, LINK_DASH, LINK_DASH_GAP) else listOf(0f..length)
    fun at(along: Float) = Vec3(
        line.from.x + (line.to.x - line.from.x) * along / length,
        line.from.y + (line.to.y - line.from.y) * along / length,
        line.from.z + (line.to.z - line.from.z) * along / length,
    )
    for (part in drawn) rod(at(part.start), at(part.endInclusive), LINK_HALF_WIDTH, line.color)
}

private fun distance(a: Vec3, b: Vec3): Float {
    val dx = b.x - a.x
    val dy = b.y - a.y
    val dz = b.z - a.z
    return sqrt(dx * dx + dy * dy + dz * dz)
}

/** The app's signal colors, as the node list's signal bars show them; gray when the radio gave no reading. */
internal fun signalColor(signal: SpatialSignal?): Rgb = when (signal) {
    SpatialSignal.GOOD -> SIGNAL_GOOD
    SpatialSignal.FAIR -> SIGNAL_FAIR
    SpatialSignal.BAD -> SIGNAL_BAD
    SpatialSignal.NONE -> SIGNAL_NONE
    null -> SIGNAL_UNKNOWN
}

private fun rgb(hex: Int) = Rgb(
    (hex shr RED_SHIFT and CHANNEL_MASK) / CHANNEL_MAX,
    (hex shr GREEN_SHIFT and CHANNEL_MASK) / CHANNEL_MAX,
    (hex and CHANNEL_MASK) / CHANNEL_MAX,
)

private fun Int.toRgb() =
    Rgb(Color.red(this) / CHANNEL_MAX, Color.green(this) / CHANNEL_MAX, Color.blue(this) / CHANNEL_MAX)

private const val PIN_HEIGHT = 0.03f
private const val MIN_LENGTH = 1e-6f
private const val MIN_LINK_LENGTH = 1e-7f
private const val CHANNEL_MAX = 255f
private const val CHANNEL_MASK = 0xFF
private const val RED_SHIFT = 16
private const val GREEN_SHIFT = 8
internal const val PIN_STALK = 0.0012f
internal const val PIN_RADIUS = 0.007f
private const val RADIO_BALL = 1.35f
private const val TOWER_HEIGHT = 0.05f
private const val TOWER_BASE = 0.0026f
private const val TOWER_BASE_SHARE = 0.6f
private const val TOWER_BALL = 0.8f
private const val BEACON_RADIUS = 0.0035f
private const val OFFLINE_DIM = 0.45f
private const val ARC_HALF_WIDTH = 0.0009f
private const val LINK_HALF_WIDTH = 0.0006f
private const val LINK_DASH = 0.004f
private const val LINK_DASH_GAP = 0.003f
private const val ROUTE_OUT_HALF_WIDTH = 0.0016f
private const val ROUTE_BACK_HALF_WIDTH = 0.0013f
private const val ROUTE_SHIFT = 0.003f

/** The 2D map's trace route colors: orange out, blue back. */
private val ROUTE_OUT = rgb(0xE86A00)
private val ROUTE_BACK = rgb(0x0081C7)
private val PIN = Rgb(0.4f, 0.92f, 0.56f)
private val STALK = Rgb(0.92f, 0.92f, 0.94f)
private val RADIO = Rgb(0.95f, 0.45f, 0.2f)
private val TOWER = Rgb(0.78f, 0.8f, 0.84f)
private val BEACON = Rgb(0.95f, 0.2f, 0.2f)
private val SIGNAL_GOOD = rgb(0x3FB86D)
private val SIGNAL_FAIR = rgb(0xE8A33E)
private val SIGNAL_BAD = rgb(0xE07000)
private val SIGNAL_NONE = rgb(0xE05252)
private val SIGNAL_UNKNOWN = Rgb(0.5f, 0.52f, 0.56f)
