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
import org.meshtastic.feature.map.terrain.spatial.LinkEnd
import org.meshtastic.feature.map.terrain.spatial.LinkProfile
import org.meshtastic.feature.map.terrain.spatial.LinkSpan
import org.meshtastic.feature.map.terrain.spatial.LinkVerdict
import org.meshtastic.feature.map.terrain.spatial.SpatialTerrainGeometry
import org.meshtastic.feature.map.terrain.spatial.Vec3
import org.meshtastic.feature.map.terrain.spatial.linkProfile
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.sqrt

/** A link over the table's ground: its profile, and its antennas in the same vertical transform as the ground. */
internal class PlacedLink(val profile: LinkProfile, val from: Vec3, val to: Vec3)

/**
 * The link between [from] and [to] over [geometry]'s ground, as [linkProfile] checks it at [frequencyMHz].
 *
 * Elevation is sampled once per terrain grid cell (about 50 m on a 10 km table). A ridge narrower than one cell can be
 * missed, so a link may be reported as [LinkVerdict.Clear] even when that ridge obstructs it.
 */
internal fun placedLink(
    geometry: SpatialTerrainGeometry,
    from: LinkEnd,
    to: LinkEnd,
    frequencyMHz: Double,
    count: Int = PROFILE_SAMPLES,
): PlacedLink {
    val (a, mastA) = from
    val (b, mastB) = to
    require(count >= 2)
    val transform = geometry.transform
    val frame = transform.frame
    val pa = frame.localPosition(a, 0.0)
    val pb = frame.localPosition(b, 0.0)
    val dx = (pb.x - pa.x).toDouble()
    val dz = (pb.z - pa.z).toDouble()
    // At least two samples per crossed height-field cell: a fixed count can skip a narrow ridge entirely.
    val crossedCells =
        maxOf(
            abs(dx) / frame.widthMeters.coerceAtLeast(1.0) * (geometry.columns - 1),
            abs(dz) / frame.depthMeters.coerceAtLeast(1.0) * (geometry.rows - 1),
        )
    val steps = maxOf(count, 2 * ceil(crossedCells).toInt())
    var hasTerrain = true
    val ground =
        (0..steps).map { i ->
            val t = i.toDouble() / steps
            val here = frame.coordinate((pa.x + dx * t).toFloat(), (pa.z + dz * t).toFloat())
            if (!geometry.covers(here)) hasTerrain = false
            transform.altitude(geometry.groundHeight(here))
        }
    val profile = linkProfile(LinkSpan(sqrt(dx * dx + dz * dz), mastA, mastB, frequencyMHz), ground, hasTerrain)
    return PlacedLink(
        profile,
        transform.position(a, ground.first() + mastA),
        transform.position(b, ground.last() + mastB),
    )
}

/** The analyzed antennas, in the same vertical transform as the ground; coincident endpoints need no model. */
internal fun linkMeshData(link: PlacedLink): TerrainMeshData? {
    val acc = MeshAccumulator()
    acc.link(link)
    return acc.build().takeIf { it.vertexCount > 0 }
}

internal fun MeshAccumulator.link(link: PlacedLink) {
    val profile = link.profile
    val from = link.from
    val to = link.to
    val acc = this
    val samples = profile.samples
    fun at(t: Float) = Vec3(from.x + (to.x - from.x) * t, from.y + (to.y - from.y) * t, from.z + (to.z - from.z) * t)
    fun colorOf(i: Int): Rgb {
        val worse = if (samples[i].fraction < samples[i + 1].fraction) samples[i] else samples[i + 1]
        return verdictColor(if (profile.hasTerrain) worse.verdict else LinkVerdict.Unknown)
    }
    // The line is straight, so consecutive intervals of one color are drawn as one rod.
    var start = 0
    for (i in 0 until samples.size - 1) {
        val color = colorOf(i)
        if (i + 1 < samples.size - 1 && colorOf(i + 1) == color) continue
        acc.rod(at(samples[start].t.toFloat()), at(samples[i + 1].t.toFloat()), LINK_HALF, color)
        start = i + 1
    }
}

/** A relay that is only being considered: where it would stand, and what each node would make of it. */
internal class RelayPlan(val foot: Vec3, val top: Vec3, val links: List<Pair<NodeMarker, PlacedLink>>) {
    val seen: Int
        get() = links.count { it.second.profile.verdict in SEEN }
}

/**
 * A relay [mastMeters] up at [at], checked against every marker on the table: the question a planner asks before
 * carrying one up a hill.
 */
internal fun relayPlan(
    geometry: SpatialTerrainGeometry,
    markers: Collection<NodeMarker>,
    at: LatLon,
    mastMeters: Double,
    frequencyMHz: Double,
    mastOf: (NodeMarker) -> Double,
): RelayPlan {
    val foot = geometry.surfacePosition(at)
    val top = geometry.transform.position(at, geometry.transform.altitude(foot.y) + mastMeters)
    val links = markers.map {
        it to placedLink(geometry, LinkEnd(at, mastMeters), LinkEnd(it.node.coordinate, mastOf(it)), frequencyMHz)
    }
    return RelayPlan(foot, top, links)
}

/** The relay's mast in white, then a link to each node in its verdict's colors. */
internal fun relayMeshData(plan: RelayPlan): TerrainMeshData {
    val acc = MeshAccumulator()
    val white = Rgb(RELAY_RED, RELAY_GREEN, 1f)
    acc.rod(plan.foot, plan.top, RELAY_HALF, white)
    acc.sphere(plan.top.x, plan.top.y, plan.top.z, RELAY_HALF * RELAY_TOP_SCALE, white)
    for ((_, link) in plan.links) acc.link(link)
    return acc.build()
}

internal fun verdictColor(verdict: LinkVerdict): Rgb = when (verdict) {
    LinkVerdict.Clear -> Rgb(CLEAR_RED, CLEAR_GREEN, CLEAR_BLUE)
    LinkVerdict.Marginal -> Rgb(MARGINAL_RED, MARGINAL_GREEN, MARGINAL_BLUE)
    LinkVerdict.Blocked -> Rgb(BLOCKED_RED, BLOCKED_GREEN, BLOCKED_BLUE)
    LinkVerdict.Unknown -> Rgb(UNKNOWN_RED, UNKNOWN_GREEN, UNKNOWN_BLUE)
}

/** Every corner contributing to the interpolated ground must have measured elevation, including at the ends. */
private fun SpatialTerrainGeometry.covers(at: LatLon): Boolean {
    val bounds = transform.frame.bounds
    val u = (at.longitude - bounds.west) / (bounds.east - bounds.west)
    val v = (bounds.north - at.latitude) / (bounds.north - bounds.south)
    if (u !in 0.0..1.0 || v !in 0.0..1.0) return false
    val x = u * (columns - 1)
    val y = v * (rows - 1)
    val left = x.toInt()
    val top = y.toInt()
    val right = kotlin.math.ceil(x).toInt().coerceAtMost(columns - 1)
    val bottom = kotlin.math.ceil(y).toInt().coerceAtMost(rows - 1)
    return covered[top * columns + left] &&
        covered[top * columns + right] &&
        covered[bottom * columns + left] &&
        covered[bottom * columns + right]
}

/** A relay reaches a node it can see, with the Fresnel zone free or not. */
private val SEEN = setOf(LinkVerdict.Clear, LinkVerdict.Marginal)

private const val PROFILE_SAMPLES = 96
private const val LINK_HALF = 0.0022f
private const val RELAY_HALF = 0.003f
private const val RELAY_RED = 0.96f
private const val RELAY_GREEN = 0.97f
private const val RELAY_TOP_SCALE = 2.4f
private const val CLEAR_RED = 0.30f
private const val CLEAR_GREEN = 0.85f
private const val CLEAR_BLUE = 0.45f
private const val MARGINAL_RED = 0.98f
private const val MARGINAL_GREEN = 0.75f
private const val MARGINAL_BLUE = 0.20f
private const val BLOCKED_RED = 0.95f
private const val BLOCKED_GREEN = 0.30f
private const val BLOCKED_BLUE = 0.28f
private const val UNKNOWN_RED = 0.65f
private const val UNKNOWN_GREEN = 0.68f
private const val UNKNOWN_BLUE = 0.72f
