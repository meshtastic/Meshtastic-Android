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

import org.meshtastic.feature.map.terrain.spatial.Vec3
import kotlin.math.PI
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** A point [t] of the way along the arc from [from] to [to], which rises in the middle to clear the ground. */
internal fun arcPoint(from: Vec3, to: Vec3, t: Float): Vec3 {
    val dx = to.x - from.x
    val dy = to.y - from.y
    val dz = to.z - from.z
    val lift = min(ARC_MAX_LIFT, ARC_LIFT_SHARE * sqrt(dx * dx + dz * dz))
    return Vec3(from.x + dx * t, from.y + dy * t + lift * sin(PI.toFloat() * t), from.z + dz * t)
}

/** A thin four-sided rod along the arc from [from] to [to]. */
internal fun MeshAccumulator.arc(from: Vec3, to: Vec3, half: Float, color: Rgb) {
    var last = from
    for (step in 1..ARC_STEPS) {
        val next = arcPoint(from, to, step.toFloat() / ARC_STEPS)
        rod(last, next, half, color)
        last = next
    }
}

/** A square rod between two points, each side drawn from both faces so it shows whichever way it is wound. */
internal fun MeshAccumulator.rod(a: Vec3, b: Vec3, half: Float, color: Rgb) {
    val d = floatArrayOf(b.x - a.x, b.y - a.y, b.z - a.z)
    val length = sqrt(d[0] * d[0] + d[1] * d[1] + d[2] * d[2])
    if (length < MIN_ROD_LENGTH) return
    for (k in 0..2) d[k] /= length
    // Any axis not along the rod gives a perpendicular.
    val axis = if (kotlin.math.abs(d[1]) < NEAR_VERTICAL) floatArrayOf(0f, 1f, 0f) else floatArrayOf(1f, 0f, 0f)
    val u = cross(d, axis).normalized()
    val v = cross(u, d)
    val corners =
        listOf(1f to 1f, -1f to 1f, -1f to -1f, 1f to -1f).map { (s, t) ->
            FloatArray(AXES) { (u[it] * s + v[it] * t) * half }
        }
    for (k in 0 until SIDES) {
        val c0 = corners[k]
        val c1 = corners[(k + 1) % SIDES]
        val normal = FloatArray(AXES) { c0[it] + c1[it] }.normalized()
        val quad =
            listOf(
                floatArrayOf(a.x + c0[0], a.y + c0[1], a.z + c0[2]),
                floatArrayOf(a.x + c1[0], a.y + c1[1], a.z + c1[2]),
                floatArrayOf(b.x + c1[0], b.y + c1[1], b.z + c1[2]),
                floatArrayOf(b.x + c0[0], b.y + c0[1], b.z + c0[2]),
            )
        quad(quad, normal[0], normal[1], normal[2], color)
        quad(quad.reversed(), normal[0], normal[1], normal[2], color)
    }
}

private fun cross(a: FloatArray, b: FloatArray) =
    floatArrayOf(a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0])

private fun FloatArray.normalized(): FloatArray {
    val length = sqrt(this[0] * this[0] + this[1] * this[1] + this[2] * this[2]).coerceAtLeast(MIN_NORMAL_LENGTH)
    return FloatArray(AXES) { this[it] / length }
}

private const val ARC_STEPS = 14
private const val ARC_MAX_LIFT = 0.06f
private const val ARC_LIFT_SHARE = 0.18f
private const val MIN_ROD_LENGTH = 1e-7f
private const val MIN_NORMAL_LENGTH = 1e-9f

/** Past this share of the rod along y, x serves as the perpendicular instead. */
private const val NEAR_VERTICAL = 0.9f
private const val AXES = 3
private const val SIDES = 4
