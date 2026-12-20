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

import android.animation.ValueAnimator
import dev.romainguy.kotlin.math.Quaternion
import io.github.sceneview.math.Position
import io.github.sceneview.node.Node
import org.meshtastic.feature.map.terrain.spatial.CometSchedule
import kotlin.math.sqrt

/** One comet on the phone's table: [CometPath] says where its head is, the frame loop moves [node] there. */
internal class ArComet(val path: CometPath) {
    val colorKey: Rgb = path.color
    var node: Node? = null

    /** Draws the head [elapsed] seconds along its path, or hides it when null or landed. */
    fun show(elapsed: Double?) {
        val n = node ?: return
        val pose = elapsed?.let(path::at)
        if (pose == null) {
            n.isVisible = false
            return
        }
        n.position = Position(pose.position.x, pose.position.y, pose.position.z)
        n.quaternion = towards(pose.direction.x, pose.direction.y, pose.direction.z)
        n.isVisible = true
    }
}

/**
 * The comets of [TerrainComets], timed by ARCore's frames through a [CometSchedule]: one flies in along a node's link
 * each time the radio hears it, a trace route's pair take turns, and with [demo] each link sends one in turn.
 */
internal class CometFlight(parts: TableNodes, private val demo: Boolean) {
    private val enabled = ValueAnimator.areAnimatorsEnabled()
    private val links = parts.comets.links.mapValues { ArComet(it.value) }
    private val route = parts.comets.routes.map(::ArComet)
    val comets: List<ArComet> = if (enabled) links.values + route else emptyList()
    private val schedule =
        CometSchedule(
            if (enabled) links.map { (id, comet) -> id to comet.path.duration } else emptyList(),
            if (enabled) route.map { it.path.duration } else emptyList(),
        )
    private var last = 0L

    /** Whether any comet is in the air. */
    val isFlying: Boolean
        get() = schedule.isFlying

    /** Seconds the longest of the comets takes to land. */
    val longestFlight: Double
        get() = schedule.longestFlight

    fun heard(node: Long) = schedule.heard(node)

    fun step(timestampNanos: Long) {
        if (!enabled) return
        val dt = if (last == 0L) 0.0 else ((timestampNanos - last) / NANOS_PER_SECOND).coerceIn(0.0, MAX_STEP)
        last = timestampNanos
        schedule.step(dt, demo)
        comets.forEachIndexed { i, comet -> comet.show(schedule.shownAt(i)) }
    }

    private companion object {
        const val NANOS_PER_SECOND = 1_000_000_000.0
        const val MAX_STEP = 0.1
    }
}

/** The rotation that turns +z toward (x, y, z), which is the way a comet's mesh points. */
private fun towards(x: Float, y: Float, z: Float): Quaternion {
    val length = sqrt(x * x + y * y + z * z)
    if (length < EPSILON) return Quaternion()
    val bx = x / length
    val by = y / length
    val bz = z / length
    // Half-way between +z and b: axis +z × b, angle from their dot product.
    val w = 1f + bz
    return if (w < EPSILON) {
        Quaternion(0f, 1f, 0f, 0f)
    } else {
        val q = Quaternion(-by, bx, 0f, w)
        val n = sqrt(q.x * q.x + q.y * q.y + q.z * q.z + q.w * q.w)
        Quaternion(q.x / n, q.y / n, q.z / n, q.w / n)
    }
}

private const val EPSILON = 1e-6f
