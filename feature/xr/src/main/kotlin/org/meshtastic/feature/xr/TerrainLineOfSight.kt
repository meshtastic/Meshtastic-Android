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

import org.meshtastic.feature.map.terrain.spatial.LatLon
import org.meshtastic.feature.map.terrain.spatial.SpatialTerrainGeometry
import org.meshtastic.feature.map.terrain.spatial.Vec3
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.sqrt

/** How much of the first Fresnel zone a link keeps free: the 60% rule of thumb, then any at all. */
internal enum class LinkVerdict {
    Clear,
    Marginal,
    Blocked,
}

/**
 * One step along a link: the ground under it raised by the Earth's bulge, the straight line between the antennas, and
 * the first Fresnel zone's radius there, all in meters.
 */
internal class ProfileSample(val t: Double, val ground: Double, val line: Double, val radius: Double) {
    val clearance: Double
        get() = line - ground

    /** The clearance in zone radii: 1 is the whole zone free, 0 the line grazing the ground, below 0 the line in it. */
    val fraction: Double
        get() =
            if (radius > 0) {
                clearance / radius
            } else if (clearance < 0) {
                Double.NEGATIVE_INFINITY
            } else {
                1.0
            }

    val verdict: LinkVerdict
        get() =
            when {
                fraction >= CLEAR_FRACTION -> LinkVerdict.Clear
                fraction >= 0 -> LinkVerdict.Marginal
                else -> LinkVerdict.Blocked
            }
}

/** The ground between two antennas as a radio link sees it. */
internal class LinkProfile(val distanceMeters: Double, val frequencyMHz: Double, val samples: List<ProfileSample>) {
    /** The tightest point between the ends: the antennas themselves always stand clear. */
    val worst: ProfileSample = samples.drop(1).dropLast(1).minByOrNull { it.fraction } ?: samples.first()

    val verdict: LinkVerdict
        get() = worst.verdict
}

/**
 * The link from [a] to [b] over [geometry]'s ground: the line between antennas [mastA] and [mastB] meters above it,
 * checked against the ground plus the Earth's bulge (k = 4/3, the usual allowance for radio bending) and the first
 * Fresnel zone at [frequencyMHz].
 */
@Suppress("LongParameterList")
internal fun linkProfile(
    geometry: SpatialTerrainGeometry,
    a: LatLon,
    b: LatLon,
    mastA: Double,
    mastB: Double,
    frequencyMHz: Double,
    count: Int = PROFILE_SAMPLES,
): LinkProfile {
    require(frequencyMHz.isFinite() && frequencyMHz > 0)
    require(count >= 2)
    require(mastA.isFinite() && mastA >= 0 && mastB.isFinite() && mastB >= 0)
    val transform = geometry.transform
    val frame = transform.frame
    val pa = frame.localPosition(a, 0.0)
    val pb = frame.localPosition(b, 0.0)
    val dx = (pb.x - pa.x).toDouble()
    val dz = (pb.z - pa.z).toDouble()
    val distance = sqrt(dx * dx + dz * dz)
    // At least two samples per crossed height-field cell: a fixed count can skip a narrow ridge entirely.
    val crossedCells =
        maxOf(
            abs(dx) / frame.widthMeters.coerceAtLeast(1.0) * (geometry.columns - 1),
            abs(dz) / frame.depthMeters.coerceAtLeast(1.0) * (geometry.rows - 1),
        )
    val steps = maxOf(count, 2 * ceil(crossedCells).toInt())
    fun groundAt(t: Double): Double {
        val here = frame.coordinate((pa.x + dx * t).toFloat(), (pa.z + dz * t).toFloat())
        return transform.altitude(geometry.groundHeight(here))
    }
    val start = groundAt(0.0) + mastA
    val end = groundAt(1.0) + mastB
    val wavelength = SPEED_OF_LIGHT / (frequencyMHz * 1e6)
    val samples =
        (0..steps).map { i ->
            val t = i.toDouble() / steps
            val d1 = distance * t
            val d2 = distance - d1
            val bulge = d1 * d2 / (2 * EFFECTIVE_EARTH_RADIUS)
            val radius = if (distance > 0) sqrt(wavelength * d1 * d2 / distance) else 0.0
            ProfileSample(t, groundAt(t) + bulge, start + (end - start) * t, radius)
        }
    return LinkProfile(distance, frequencyMHz, samples)
}

/**
 * The link on the table: a rod from one marker's top to the other's, each stretch in its verdict's color, so where the
 * ground gets in the way shows on the ground itself.
 */
internal fun linkMeshData(from: Vec3, to: Vec3, profile: LinkProfile): TerrainMeshData {
    val acc = MeshAccumulator()
    acc.link(from, to, profile)
    return acc.build()
}

internal fun MeshAccumulator.link(from: Vec3, to: Vec3, profile: LinkProfile) {
    val acc = this
    val samples = profile.samples
    for (i in 0 until samples.size - 1) {
        val t0 = samples[i].t.toFloat()
        val t1 = samples[i + 1].t.toFloat()
        val p0 = Vec3(from.x + (to.x - from.x) * t0, from.y + (to.y - from.y) * t0, from.z + (to.z - from.z) * t0)
        val p1 = Vec3(from.x + (to.x - from.x) * t1, from.y + (to.y - from.y) * t1, from.z + (to.z - from.z) * t1)
        val worse = if (samples[i].fraction < samples[i + 1].fraction) samples[i] else samples[i + 1]
        acc.rod(p0, p1, LINK_HALF, verdictColor(worse.verdict))
    }
}

/** A relay that is only being considered: where it would stand, and what each node would make of it. */
internal class RelayPlan(val foot: Vec3, val top: Vec3, val links: List<Pair<NodeMarker, LinkProfile>>) {
    val seen: Int
        get() = links.count { it.second.verdict != LinkVerdict.Blocked }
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
    val top = Vec3(foot.x, foot.y + RELAY_HEIGHT, foot.z)
    val links = markers.map {
        it to linkProfile(geometry, at, it.node.coordinate, mastMeters, mastOf(it), frequencyMHz)
    }
    return RelayPlan(foot, top, links)
}

/** The relay's mast in white, then a link to each node in its verdict's colors. */
internal fun relayMeshData(plan: RelayPlan): TerrainMeshData {
    val acc = MeshAccumulator()
    val white = Rgb(0.96f, 0.97f, 1f)
    acc.rod(plan.foot, plan.top, RELAY_HALF, white)
    acc.sphere(plan.top.x, plan.top.y, plan.top.z, RELAY_HALF * 2.4f, white)
    for ((marker, profile) in plan.links) acc.link(plan.top, marker.top, profile)
    return acc.build()
}

internal fun verdictColor(verdict: LinkVerdict): Rgb = when (verdict) {
    LinkVerdict.Clear -> Rgb(0.30f, 0.85f, 0.45f)
    LinkVerdict.Marginal -> Rgb(0.98f, 0.75f, 0.20f)
    LinkVerdict.Blocked -> Rgb(0.95f, 0.30f, 0.28f)
}

/** The share of the first zone a link should keep free. */
private const val CLEAR_FRACTION = 0.6
private const val SPEED_OF_LIGHT = 299_792_458.0

/** The Earth's radius with radio bending allowed for: 4/3 of 6,371 km. */
private const val EFFECTIVE_EARTH_RADIUS = 6_371_000.0 * 4 / 3
private const val PROFILE_SAMPLES = 96
private const val LINK_HALF = 0.0022f
private const val RELAY_HALF = 0.003f

/** As tall as a marker's tower, in model units: a relay is a tower that is not there yet. */
private const val RELAY_HEIGHT = 0.05f
