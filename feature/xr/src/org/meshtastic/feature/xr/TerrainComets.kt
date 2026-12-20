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

import androidx.xr.runtime.math.Pose
import androidx.xr.runtime.math.Quaternion
import androidx.xr.runtime.math.Vector3
import androidx.xr.scenecore.Entity
import org.meshtastic.feature.map.terrain.spatial.CometSchedule
import org.meshtastic.feature.map.terrain.spatial.Vec3
import kotlin.math.sqrt

/** Where a comet's head is and which way it is flying. */
internal class CometPose(val position: Vec3, val direction: Vec3)

/** What a comet flies along: arcs end to end, each from one marker's top to the next, in one color. */
internal class CometPath(val legs: List<Pair<Vec3, Vec3>>, val color: Rgb) {
    /** Seconds on each leg: a steady speed, held so a short hop can be followed and a long one does not drag. */
    val durations: List<Double> = legs.map { (from, to) ->
        (distance(from, to) / SPEED).toDouble().coerceIn(SHORTEST_LEG, LONGEST_LEG)
    }

    val duration: Double = durations.sum()

    /** The head [elapsed] seconds after it set off, null once it has landed. */
    fun at(elapsed: Double): CometPose? {
        var start = 0.0
        for ((index, leg) in legs.withIndex()) {
            val length = durations[index]
            if (elapsed < start + length) {
                val t = ((elapsed - start) / length).toFloat().coerceIn(0f, 1f)
                val here = arcPoint(leg.first, leg.second, t)
                // Looking a little way along the arc, back from the far end so the last step still has a way to look.
                val ahead = arcPoint(leg.first, leg.second, t + LOOK)
                val behind = arcPoint(leg.first, leg.second, t - LOOK)
                return CometPose(here, Vec3(ahead.x - behind.x, ahead.y - behind.y, ahead.z - behind.z))
            }
            start += length
        }
        return null
    }

    private companion object {
        /** Model units a second: the table is most of a meter across. */
        const val SPEED = 0.6f
        const val SHORTEST_LEG = 0.4
        const val LONGEST_LEG = 1.6
        const val LOOK = 0.02f
    }
}

/**
 * A comet with its head at the origin and its tail back along -z: a bright head, then beads that shrink away from it.
 * Turned to face the way it flies, so the tail trails it.
 */
internal fun cometMeshData(color: Rgb): TerrainMeshData {
    val acc = MeshAccumulator()
    acc.sphere(0f, 0f, 0f, COMET_HEAD, color.mix(Rgb(1f, 1f, 1f), HEAD_LIGHTEN))
    for (bead in 1..COMET_BEADS) {
        val shrink = 1 - BEAD_SHRINK * bead / COMET_BEADS
        // Lighter than the line it flies along, or the tail would be lost against it; less so toward its end.
        val light = color.mix(Rgb(1f, 1f, 1f), TAIL_LIGHTEN * (COMET_BEADS - bead) / COMET_BEADS)
        acc.sphere(0f, 0f, -bead * BEAD_GAP, COMET_BEAD * shrink, light, rings = BEAD_RINGS, segments = BEAD_SEGMENTS)
    }
    return acc.build()
}

/** One comet in the scene: hidden until it is sent, then put where its path says a frame at a time. */
internal class Comet(val path: CometPath, private val entity: Entity) {
    private var visible = false

    /** Draws the head [elapsed] seconds along its path, or hides it when null or landed. */
    fun show(elapsed: Double?) {
        val pose = elapsed?.let(path::at)
        if (pose == null) {
            if (visible) entity.setEnabled(false)
            visible = false
            return
        }
        val position = Vector3(pose.position.x, pose.position.y, pose.position.z)
        val heading = Vector3(pose.direction.x, pose.direction.y, pose.direction.z)
        entity.setPose(Pose(position, Quaternion.fromRotation(Vector3(0f, 0f, 1f), heading)))
        if (!visible) entity.setEnabled(true)
        visible = true
    }
}

/** The comets on the table, flown by a [CometSchedule]: links keyed by node first, then the trace route's pair. */
internal class TerrainComets(links: Map<Long, Comet>, route: List<Comet>) {
    private val comets = links.values + route
    private val schedule =
        CometSchedule(links.map { (id, comet) -> id to comet.path.duration }, route.map { it.path.duration })
    private var retired = false

    /** Whether any comet is in the air. */
    val isFlying: Boolean
        get() = schedule.isFlying

    /** Seconds the longest of the comets takes to land. */
    val longestFlight: Double
        get() = schedule.longestFlight

    /**
     * Called before the comets' entities are taken out of the scene. The frame loop can still hold these comets for a
     * frame after that, and moving an entity that is gone is an error.
     */
    fun retire() {
        retired = true
    }

    /** The radio heard this node. */
    fun heard(node: Long) {
        if (!retired) schedule.heard(node)
    }

    /** [demo] sends a comet down each link in turn, for a map of made-up nodes that are never heard. */
    fun step(dt: Double, demo: Boolean) {
        if (retired) return
        schedule.step(dt, demo)
        comets.forEachIndexed { i, comet -> comet.show(schedule.shownAt(i)) }
    }
}

private fun distance(a: Vec3, b: Vec3): Float {
    val dx = b.x - a.x
    val dy = b.y - a.y
    val dz = b.z - a.z
    return sqrt(dx * dx + dy * dy + dz * dz)
}

private const val COMET_HEAD = 0.0065f
private const val BEAD_RINGS = 4
private const val BEAD_SEGMENTS = 6
private const val COMET_BEAD = 0.0045f
private const val COMET_BEADS = 6
private const val BEAD_GAP = 0.0075f
private const val BEAD_SHRINK = 0.55f
private const val HEAD_LIGHTEN = 0.5f
private const val TAIL_LIGHTEN = 0.35f
