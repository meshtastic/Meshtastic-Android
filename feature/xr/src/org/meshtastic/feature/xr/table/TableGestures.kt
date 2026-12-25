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

import org.meshtastic.feature.map.terrain.spatial.SpatialZoom
import org.meshtastic.feature.map.terrain.spatial.Vec3
import org.meshtastic.feature.xr.CHIP_HALF_HEIGHT
import org.meshtastic.feature.xr.CHIP_HALF_WIDTH
import org.meshtastic.feature.xr.NodeMarker
import org.meshtastic.feature.xr.TablePointer
import org.meshtastic.feature.xr.grownChip
import org.meshtastic.feature.xr.terrainChips
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The node whose pin or label, drawn [grow] times its own size, [ray] passes nearest, if within [reach] of it; of two
 * it passes through, the one in front. The plate lies under the ground, so where the ray meets it is behind the pin it
 * was aimed at.
 */
internal fun nodeOnRay(markers: List<NodeMarker>, ray: TableRay, grow: Float, reach: Float): Long? {
    val labels = terrainChips(markers).associate { it.id to grownChip(it.at, grow) }
    return markers
        .flatMap { marker ->
            val label = labels[marker.node.id]?.let { ray.passLabel(it, grow) }
            listOfNotNull(ray.passPin(marker.foot, marker.top), label).map { marker to it }
        }
        .filter { (_, pass) -> pass.distance <= reach }
        .minWithOrNull(compareBy({ (_, pass) -> pass.distance }, { (_, pass) -> pass.along }))
        ?.first
        ?.node
        ?.id
}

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

/** How near a ray passes to something, and how far [along] the ray that is: 0 where it starts, 1 where it ends. */
internal data class RayPass(val distance: Float, val along: Float)

/** A hand's ray, [from] where it starts [to] where it met the plate; labels run left to right along [across]. */
internal data class TableRay(val from: Vec3, val to: Vec3, val across: Vec3 = Vec3(1f, 0f, 0f)) {
    /** This ray, given in the plate's frame, in that of the wheel the ground sits on, turned [yaw] radians. */
    fun onWheel(yaw: Float): TableRay {
        // The wheel's yaw about +y carries a ground point to the plate; turning back by -yaw undoes it.
        val c = cos(yaw)
        val s = sin(yaw)
        fun back(v: Vec3) = Vec3(v.x * c - v.z * s, v.y, v.x * s + v.z * c)
        return TableRay(back(from), back(to), back(across))
    }

    /** Whether it met the plate within [radius] of the middle. */
    fun landsWithin(radius: Float): Boolean = hypot(to.x, to.z) <= radius

    /**
     * How far off a label [grow] times its own size about [middle] it crosses the label's plane, null if it does not.
     */
    fun passLabel(middle: Vec3, grow: Float): RayPass? {
        // The label stands upright, so the way it faces is level and square to [across].
        val along = (to.z - from.z) * across.x - (to.x - from.x) * across.z
        val away = (middle.z - from.z) * across.x - (middle.x - from.x) * across.z
        val t = away / along
        // Edge on, or behind where it starts.
        if (t !in 0f..1f) return null
        val x = from.x + t * (to.x - from.x) - middle.x
        val y = from.y + t * (to.y - from.y) - middle.y
        val z = from.z + t * (to.z - from.z) - middle.z
        val aside = abs(x * across.x + z * across.z) - CHIP_HALF_WIDTH * grow
        return RayPass(hypot(max(aside, 0f), max(abs(y) - CHIP_HALF_HEIGHT * grow, 0f)), t)
    }

    /** How near it passes to the upright from [foot] to [top]. */
    fun passPin(foot: Vec3, top: Vec3): RayPass {
        val height = top.y - foot.y
        val along = Vec3(to.x - from.x, to.y - from.y, to.z - from.z)
        val start = Vec3(from.x - foot.x, from.y - foot.y, from.z - foot.z)

        // How far along the ray it is nearest to a point [up] the upright.
        fun nearestTo(up: Float): Float {
            val toward = (start.x * along.x + (start.y - up) * along.y + start.z * along.z)
            val length = along.x * along.x + along.y * along.y + along.z * along.z
            return (-toward / length).coerceIn(0f, 1f)
        }
        // How far up the ray is where it passes the upright's line, held to the upright's own length.
        val level = along.x * along.x + along.z * along.z
        val passing = if (level > 0f) -(start.x * along.x + start.z * along.z) / level else 1f
        val up = (start.y + passing.coerceIn(0f, 1f) * along.y).coerceIn(0f, height)
        val t = nearestTo(up)
        val x = start.x + t * along.x
        val y = start.y + t * along.y - up
        val z = start.z + t * along.z
        return RayPass(sqrt(x * x + y * y + z * z), t)
    }
}

/** Tells taps from drags on the plate: a tap is a pinch let go within [slop] of where it went down. */
internal class TableTaps(private val slop: Float) {
    private val downs = mutableMapOf<Int, Pair<Float, Float>>()

    /** Takes one hand's [pointer] and says whether it ended a tap. */
    fun on(pointer: TablePointer): Boolean = when (pointer.action) {
        TablePointer.Action.Down -> {
            downs[pointer.hand] = pointer.x to pointer.z
            false
        }

        TablePointer.Action.Move -> {
            // A hand that strays past the slop is turning the wheel, so letting go there is no tap.
            if (downs[pointer.hand]?.let { !within(it, pointer) } == true) downs.remove(pointer.hand)
            false
        }

        TablePointer.Action.Up -> downs.remove(pointer.hand)?.let { within(it, pointer) } == true

        TablePointer.Action.Cancel -> {
            downs.remove(pointer.hand)
            false
        }
    }

    private fun within(down: Pair<Float, Float>, pointer: TablePointer) =
        hypot(down.first - pointer.x, down.second - pointer.z) <= slop
}
