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

import org.meshtastic.core.common.util.Geodesy
import kotlin.math.sqrt

/** How much of the first Fresnel zone a link keeps free: the 60% rule of thumb, then any at all. */
enum class LinkVerdict {
    Clear,
    Marginal,
    Blocked,
    Unknown,
}

/**
 * One step along a link: the ground under it raised by the Earth's bulge, the straight line between the antennas, and
 * the first Fresnel zone's radius there, all in meters. [t] is the share of the way from the first end.
 */
class ProfileSample(val t: Double, val ground: Double, val line: Double, val radius: Double) {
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

/** The ground between two antennas as a radio link sees it. [hasTerrain] is false where any of it was not measured. */
class LinkProfile(
    val distanceMeters: Double,
    val frequencyMHz: Double,
    val samples: List<ProfileSample>,
    val hasTerrain: Boolean,
) {
    /** The tightest point between the ends: the antennas themselves always stand clear. */
    val worst: ProfileSample = samples.drop(1).dropLast(1).minByOrNull { it.fraction } ?: samples.first()

    val verdict: LinkVerdict
        get() = if (hasTerrain) worst.verdict else LinkVerdict.Unknown
}

/** One end of a link: where it is and how high its antenna stands above the ground, in meters. */
data class LinkEnd(val coordinate: LatLon, val mastMeters: Double) {
    companion object {
        /** A radio carried or on a windowsill. */
        const val NODE_MAST_METERS = 2.0

        /** Towers and routers stand higher; a node carries no antenna height of its own. */
        const val TOWER_MAST_METERS = 10.0

        /** The mast a node is taken to stand on. */
        fun mastMeters(isInfrastructure: Boolean): Double =
            if (isInfrastructure) TOWER_MAST_METERS else NODE_MAST_METERS
    }
}

/** A link to check: the distance between its ends, each antenna's height above its own ground, and the frequency. */
class LinkSpan(val distanceMeters: Double, val mastA: Double, val mastB: Double, val frequencyMHz: Double)

/**
 * The link [span] over [ground], the heights in meters of evenly spaced points from its first end to its last: the line
 * between the antennas, each its mast above its end, checked against the ground plus the Earth's bulge (k = 4/3, the
 * usual allowance for radio bending) and the first Fresnel zone at the span's frequency.
 *
 * A ridge narrower than the spacing of [ground] can be missed, so the caller samples at least as finely as its
 * elevation data.
 */
fun linkProfile(span: LinkSpan, ground: List<Double>, hasTerrain: Boolean = true): LinkProfile {
    val distance = span.distanceMeters
    require(span.frequencyMHz.isFinite() && span.frequencyMHz > 0)
    require(distance.isFinite() && distance >= 0)
    require(span.mastA.isFinite() && span.mastA >= 0 && span.mastB.isFinite() && span.mastB >= 0)
    require(ground.size >= 2)
    val steps = ground.size - 1
    val start = ground.first() + span.mastA
    val end = ground.last() + span.mastB
    val wavelength = SPEED_OF_LIGHT / (span.frequencyMHz * HZ_PER_MHZ)
    val samples = ground.mapIndexed { i, height ->
        val t = i.toDouble() / steps
        val d1 = distance * t
        val d2 = distance - d1
        val bulge = d1 * d2 / (2 * Geodesy.EFFECTIVE_EARTH_RADIUS_M)
        val radius = if (distance > 0) sqrt(wavelength * d1 * d2 / distance) else 0.0
        ProfileSample(t, height + bulge, start + (end - start) * t, radius)
    }
    return LinkProfile(distance, span.frequencyMHz, samples, hasTerrain)
}

/** The share of the first zone a link should keep free. */
private const val CLEAR_FRACTION = 0.6
private const val SPEED_OF_LIGHT = 299_792_458.0
private const val HZ_PER_MHZ = 1e6
