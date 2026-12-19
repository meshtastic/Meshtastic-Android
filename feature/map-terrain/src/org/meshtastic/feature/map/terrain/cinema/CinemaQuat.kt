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
package org.meshtastic.feature.map.terrain.cinema

import org.meshtastic.feature.map.terrain.spatial.Vec3
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * A unit rotation in the cinema stage's right-handed axes (+x right, +y up, -z the front, meters), with the components
 * in the order of SceneCore's `Quaternion(x, y, z, w)`.
 */
data class CinemaQuat(val x: Float, val y: Float, val z: Float, val w: Float) {
    /** This turn applied after [other]. */
    operator fun times(other: CinemaQuat): CinemaQuat = CinemaQuat(
        w * other.x + x * other.w + y * other.z - z * other.y,
        w * other.y - x * other.z + y * other.w + z * other.x,
        w * other.z + x * other.y - y * other.x + z * other.w,
        w * other.w - x * other.x - y * other.y - z * other.z,
    )

    /** [v] turned by this rotation. */
    fun rotate(v: Vec3): Vec3 {
        val q = Vec3(x, y, z)
        val t = q.cross(v) * 2f
        return v + t * w + q.cross(t)
    }

    /** The opposite turn. */
    fun inverse(): CinemaQuat = CinemaQuat(-x, -y, -z, w)

    companion object {
        val IDENTITY = CinemaQuat(0f, 0f, 0f, 1f)

        /** A turn of [radians] about +y, counterclockwise seen from above: +z swings toward +x. */
        fun aroundY(radians: Float): CinemaQuat = axisAngle(Vec3(0f, 1f, 0f), radians)

        /** The rotation taking +x, +y and +z to the orthonormal [right], [up] and [front]. */
        fun fromBasis(right: Vec3, up: Vec3, front: Vec3): CinemaQuat =
            between(listOf(Vec3(1f, 0f, 0f), Vec3(0f, 1f, 0f), Vec3(0f, 0f, 1f)), listOf(right, up, front))

        /** A turn of [radians] about the unit [axis], counterclockwise seen from the axis's tip. */
        fun axisAngle(axis: Vec3, radians: Float): CinemaQuat {
            val s = sin(radians / 2)
            return CinemaQuat(axis.x * s, axis.y * s, axis.z * s, cos(radians / 2))
        }

        /** The turn that takes the orthonormal right-handed axes [from] onto [to], each as x, y and z. */
        @Suppress("MagicNumber") // The 2s and 4s are the matrix-to-quaternion formula's own.
        fun between(from: List<Vec3>, to: List<Vec3>): CinemaQuat {
            fun m(row: Int, column: Int) = (0..2).sumOf { (to[it][row] * from[it][column]).toDouble() }.toFloat()
            // Divides by the largest of the four components, so the square root is never of a near-zero number.
            val diagonal = listOf(m(0, 0), m(1, 1), m(2, 2))
            val trace = diagonal.sum()
            val i = diagonal.indexOf(diagonal.max())
            val j = (i + 1) % 3
            val k = (i + 2) % 3
            val parts = FloatArray(4)
            if (trace > 0) {
                val s = sqrt(trace + 1) * 2
                parts[3] = s / 4
                for (a in 0..2) parts[a] = (m((a + 2) % 3, (a + 1) % 3) - m((a + 1) % 3, (a + 2) % 3)) / s
            } else {
                val s = sqrt(1 + m(i, i) - m(j, j) - m(k, k)) * 2
                parts[i] = s / 4
                parts[j] = (m(i, j) + m(j, i)) / s
                parts[k] = (m(i, k) + m(k, i)) / s
                parts[3] = (m(k, j) - m(j, k)) / s
            }
            return CinemaQuat(parts[0], parts[1], parts[2], parts[3])
        }
    }
}

internal operator fun Vec3.plus(other: Vec3) = Vec3(x + other.x, y + other.y, z + other.z)

internal operator fun Vec3.minus(other: Vec3) = Vec3(x - other.x, y - other.y, z - other.z)

internal operator fun Vec3.times(scale: Float) = Vec3(x * scale, y * scale, z * scale)

internal operator fun Vec3.unaryMinus() = Vec3(-x, -y, -z)

internal operator fun Vec3.get(index: Int): Float = when (index) {
    0 -> x
    1 -> y
    else -> z
}

internal fun Vec3.dot(other: Vec3): Float = x * other.x + y * other.y + z * other.z

internal fun Vec3.cross(other: Vec3) =
    Vec3(y * other.z - z * other.y, z * other.x - x * other.z, x * other.y - y * other.x)

internal fun Vec3.normalized(): Vec3 = this * (1f / sqrt(dot(this)))

internal fun Vec3.length(): Float = sqrt(dot(this))
