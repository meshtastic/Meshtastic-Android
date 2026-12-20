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

import org.meshtastic.feature.map.terrain.spatial.SpatialUnits.DEG
import org.meshtastic.sdk.PositionUtils
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

/** The user's own fix, which on the headset is Wi-Fi fused only; [accuracyMeters] is the provider's radius. */
data class BearingOwnFix(
    val coordinate: LatLon,
    val altitudeMeters: Double?,
    val accuracyMeters: Double,
    val age: Duration,
)

/** A node with a position; [uncertaintyMeters] is the radius its position precision allows, 0 at full precision. */
data class BearingNode(
    val num: Int,
    val coordinate: LatLon,
    val altitudeMeters: Double?,
    val uncertaintyMeters: Double,
    val lastHeardEpochSeconds: Long,
)

/**
 * A node's marker: [direction] is a unit vector in the room frame (y up, -z forward at yaw 0), and [labelStack] is how
 * many label rows to lift its label so it clears nearby markers' labels.
 */
data class BearingMarker(
    val num: Int,
    val bearingDegrees: Double,
    val distanceMeters: Double,
    val elevationDegrees: Double?,
    val direction: Vec3,
    val labelStack: Int,
) {
    /** The marker's place at [radius] meters from [center]. */
    fun position(center: Vec3, radius: Float): Vec3 =
        Vec3(center.x + direction.x * radius, center.y + direction.y * radius, center.z + direction.z * radius)
}

/**
 * Thresholds for which nodes get markers. A node nearer than [minDistanceMeters], or nearer than the distance at which
 * the own fix's and the node's position error could swing its bearing by [maxBearingErrorDegrees], is hidden.
 */
data class BearingMarkerGate(
    val maxOwnAccuracyMeters: Double = MAX_OWN_ACCURACY_METERS,
    val maxOwnFixAge: Duration = MAX_OWN_FIX_AGE_MINUTES.minutes,
    val minDistanceMeters: Double = MIN_DISTANCE_METERS,
    val maxBearingErrorDegrees: Double = MAX_BEARING_ERROR_DEGREES,
    val maxMarkers: Int = MAX_MARKERS,
    val declutterDegrees: Double = DECLUTTER_DEGREES,
) {
    /** True when the own fix is fresh and accurate enough to place any marker; written to reject NaN. */
    fun accepts(own: BearingOwnFix): Boolean = own.accuracyMeters <= maxOwnAccuracyMeters && own.age <= maxOwnFixAge

    /** The distance below which a node's bearing is too unreliable to show. */
    fun minimumDistance(own: BearingOwnFix, node: BearingNode): Double =
        max(minDistanceMeters, (own.accuracyMeters + node.uncertaintyMeters) / tan(maxBearingErrorDegrees * DEG))
}

/** Places mesh nodes at their real bearing around the room, for passthrough markers and the comets that fly to them. */
object SpatialBearingMarkers {

    /** Initial great-circle bearing from [from] to [to], degrees clockwise from true north in 0..360. */
    fun bearingDegrees(from: LatLon, to: LatLon): Double =
        PositionUtils.bearing(from.latitude, from.longitude, to.latitude, to.longitude)

    /** Great-circle distance in meters. */
    fun distanceMeters(from: LatLon, to: LatLon): Double =
        PositionUtils.distance(from.latitude, from.longitude, to.latitude, to.longitude)

    /** Angle above the horizon from a height to another at a ground distance; null when either height is unknown. */
    fun elevationDegrees(distanceMeters: Double, fromAltitude: Double?, toAltitude: Double?): Double? {
        if (fromAltitude == null || toAltitude == null) return null
        return atan2(toAltitude - fromAltitude, distanceMeters) / DEG
    }

    /** Unit room-frame direction of a compass bearing and elevation, with true north at room yaw [northYaw]. */
    fun roomDirection(northYaw: Float, bearingDegrees: Double, elevationDegrees: Double = 0.0): Vec3 {
        val yaw = northYaw - bearingDegrees * DEG
        val up = elevationDegrees * DEG
        return Vec3((-sin(yaw) * cos(up)).toFloat(), sin(up).toFloat(), (-cos(yaw) * cos(up)).toFloat())
    }

    /**
     * Markers for [nodes] seen from [own], or none without an acceptable own fix. Past the gate's cap the most recently
     * heard nodes win, nearer first on a tie: a comet flies to the node that just sent, so that node needs a marker,
     * and a fresh node's position is the most likely to still be true.
     */
    fun markers(
        own: BearingOwnFix?,
        nodes: List<BearingNode>,
        northYaw: Float,
        gate: BearingMarkerGate = BearingMarkerGate(),
    ): List<BearingMarker> {
        if (own == null || !gate.accepts(own)) return emptyList()
        val placed =
            nodes
                .map { it to distanceMeters(own.coordinate, it.coordinate) }
                .filter { (node, distance) -> distance >= gate.minimumDistance(own, node) }
                .sortedWith(
                    compareByDescending<Pair<BearingNode, Double>> { it.first.lastHeardEpochSeconds }
                        .thenBy { it.second },
                )
                .take(max(gate.maxMarkers, 0))
                .map { (node, distance) -> marker(own, node, distance, northYaw) }
        return declutter(placed, gate.declutterDegrees)
    }

    /**
     * Gives each marker the lowest label row no earlier marker within [thresholdDegrees] of it already holds, so labels
     * of markers that sit together stack instead of overlapping. Earlier markers keep the lower rows.
     */
    fun declutter(markers: List<BearingMarker>, thresholdDegrees: Double): List<BearingMarker> {
        val done = mutableListOf<BearingMarker>()
        for (marker in markers) {
            val taken =
                done
                    .filter { angleDegrees(it.direction, marker.direction) < thresholdDegrees }
                    .map { it.labelStack }
                    .toSet()
            done += marker.copy(labelStack = generateSequence(0) { it + 1 }.first { it !in taken })
        }
        return done
    }

    /**
     * A comet's place at [progress] (clamped to 0..1) on its flight from [start] on the table to [end] at a marker: a
     * quadratic arc whose control point rises above the midpoint by [ARC_LIFT] of the straight distance.
     */
    fun cometPoint(start: Vec3, end: Vec3, progress: Float): Vec3 {
        val t = progress.coerceIn(0f, 1f)
        val dx = end.x - start.x
        val dy = end.y - start.y
        val dz = end.z - start.z
        val lift = sqrt(dx * dx + dy * dy + dz * dz) * ARC_LIFT
        val a = (1 - t) * (1 - t)
        val b = 2 * (1 - t) * t
        val c = t * t
        return Vec3(
            a * start.x + b * (start.x + dx / 2) + c * end.x,
            a * start.y + b * (start.y + dy / 2 + lift) + c * end.y,
            a * start.z + b * (start.z + dz / 2) + c * end.z,
        )
    }

    /** How far a comet's arc control point rises above the midpoint, as a fraction of the straight distance. */
    const val ARC_LIFT = 0.25f

    private fun marker(own: BearingOwnFix, node: BearingNode, distance: Double, northYaw: Float): BearingMarker {
        val bearing = bearingDegrees(own.coordinate, node.coordinate)
        val elevation = elevationDegrees(distance, own.altitudeMeters, node.altitudeMeters)
        return BearingMarker(
            num = node.num,
            bearingDegrees = bearing,
            distanceMeters = distance,
            elevationDegrees = elevation,
            direction = roomDirection(northYaw, bearing, elevation ?: 0.0),
            labelStack = 0,
        )
    }

    private fun angleDegrees(a: Vec3, b: Vec3): Double {
        val dot = (a.x * b.x + a.y * b.y + a.z * b.z).toDouble().coerceIn(-1.0, 1.0)
        return acos(dot) / DEG
    }
}

private const val MAX_OWN_ACCURACY_METERS = 150.0
private const val MAX_OWN_FIX_AGE_MINUTES = 10
private const val MIN_DISTANCE_METERS = 250.0
private const val MAX_BEARING_ERROR_DEGREES = 10.0
private const val MAX_MARKERS = 20
private const val DECLUTTER_DEGREES = 4.0
