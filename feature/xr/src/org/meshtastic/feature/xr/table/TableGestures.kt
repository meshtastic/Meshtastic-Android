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
package org.meshtastic.feature.xr.table

import org.meshtastic.feature.map.terrain.spatial.LatLon
import org.meshtastic.feature.map.terrain.spatial.SpatialBearingMarkers
import org.meshtastic.feature.map.terrain.spatial.SpatialModelTransform
import org.meshtastic.feature.map.terrain.spatial.SpatialNodeSnapshot
import org.meshtastic.feature.map.terrain.spatial.SpatialZoom
import org.meshtastic.feature.xr.TablePointer
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** The node nearest a tap at [at], if one lies within [reachMeters] of it; a tap on open ground picks nothing. */
internal fun nodeAtTap(nodes: List<SpatialNodeSnapshot>, at: LatLon, reachMeters: Double): SpatialNodeSnapshot? = nodes
    .map { it to SpatialBearingMarkers.distanceMeters(at, it.coordinate) }
    .filter { (_, meters) -> meters <= reachMeters }
    .minByOrNull { (_, meters) -> meters }
    ?.first

/** The ends of a line of sight check after [id] is picked: a second node completes it, any other pick starts over. */
internal fun nextLinkPicks(picks: List<Long>, id: Long): List<Long> =
    if (picks.size == 1 && picks[0] != id) picks + id else listOf(id)

/** The zoom a pinch reached: the zoom it started from times its [magnification], within what the full circle allows. */
internal fun pinchedZoom(start: Double, magnification: Double, fullRadiusMeters: Double): Double =
    SpatialZoom.clamp(start * magnification, fullRadiusMeters)

/** A step of a two-hand pinch on the table. */
internal sealed interface PinchStep {
    /** Not a pinch: fewer than two hands hold the table. */
    data object None : PinchStep

    /** The hands' span over the span they started at. */
    data class Scale(val magnification: Double) : PinchStep

    /** A hand let go, so the pinch reached its end. */
    data object End : PinchStep
}

/**
 * Turns each hand's pointer on the plate into a pinch: two hands spreading apart zoom in, closing together zoom out.
 */
internal class TablePinch {
    private val held = mutableMapOf<Int, Pair<Float, Float>>()
    private var startSpan: Float? = null

    /** Takes one hand's [pointer] and says what the pinch did. */
    fun on(pointer: TablePointer): PinchStep = when {
        pointer.action == TablePointer.Action.Up || pointer.action == TablePointer.Action.Cancel ->
            lift(pointer.hand)

        pointer.hand !in held && held.size >= 2 -> PinchStep.None

        else -> {
            held[pointer.hand] = pointer.x to pointer.z
            scale()
        }
    }

    private fun lift(hand: Int): PinchStep {
        val ended = held.remove(hand) != null && startSpan != null
        if (ended) startSpan = null
        return if (ended) PinchStep.End else PinchStep.None
    }

    private fun scale(): PinchStep {
        val span = span() ?: return PinchStep.None
        val start = startSpan ?: span.takeIf { it > 0f }?.also { startSpan = it }
        return if (start != null) PinchStep.Scale((span / start).toDouble()) else PinchStep.None
    }

    private fun span(): Float? {
        if (held.size != 2) return null
        val (a, b) = held.values.toList()
        return hypot(a.first - b.first, a.second - b.second)
    }
}

/**
 * The place under a point at [x], [z] on the plate, which does not turn, with the wheel the ground sits on turned [yaw]
 * radians; null off the ground's round map.
 */
internal fun groundAt(transform: SpatialModelTransform, x: Float, z: Float, yaw: Float): LatLon? {
    // The wheel's yaw about +y carries a ground point to the plate; turning back by -yaw undoes it.
    val c = cos(yaw)
    val s = sin(yaw)
    val groundX = x * c - z * s
    val groundZ = x * s + z * c
    val radius = transform.diskRadius
    if (groundX * groundX + groundZ * groundZ > radius * radius) return null
    return transform.coordinate(groundX, groundZ)
}

/** Turns each hand's pointer on the plate into taps: a pinch let go within [slop] of where it went down. */
internal class TableTaps(private val slop: Float) {
    private val downs = mutableMapOf<Int, Pair<Float, Float>>()

    /** Takes one hand's [pointer] and gives the plate point it tapped, if it ended a tap. */
    fun on(pointer: TablePointer): Pair<Float, Float>? = when (pointer.action) {
        TablePointer.Action.Down -> {
            downs[pointer.hand] = pointer.x to pointer.z
            null
        }

        TablePointer.Action.Move -> {
            // A hand that strays past the slop is turning the wheel, so letting go there is no tap.
            if (downs[pointer.hand]?.let { !within(it, pointer) } == true) downs.remove(pointer.hand)
            null
        }

        TablePointer.Action.Up -> downs.remove(pointer.hand)?.takeIf { within(it, pointer) }

        TablePointer.Action.Cancel -> {
            downs.remove(pointer.hand)
            null
        }
    }

    private fun within(down: Pair<Float, Float>, pointer: TablePointer) =
        hypot(down.first - pointer.x, down.second - pointer.z) <= slop
}
