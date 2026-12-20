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

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * A unit rotation in right-handed axes (+y up, meters), with the components in the order of SceneCore's `Quaternion(x,
 * y, z, w)`.
 */
data class Quat(val x: Float, val y: Float, val z: Float, val w: Float) {
    /** This turn applied after [other]. */
    operator fun times(other: Quat): Quat = Quat(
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
    fun inverse(): Quat = Quat(-x, -y, -z, w)

    companion object {
        val IDENTITY = Quat(0f, 0f, 0f, 1f)

        private const val QUARTER = 4f
        private const val AXES = 3
        private const val W = 3
        private const val MIN_LENGTH = 1e-6f
        private const val NEAR_AXIS = 0.9f
        private val X_AXIS = Vec3(1f, 0f, 0f)
        private val Y_AXIS = Vec3(0f, 1f, 0f)
        private val Z_AXIS = Vec3(0f, 0f, 1f)

        /** A turn of [radians] about +y, counterclockwise seen from above: +z swings toward +x. */
        fun aroundY(radians: Float): Quat = axisAngle(Y_AXIS, radians)

        /** The rotation taking +x, +y and +z to the orthonormal [right], [up] and [front]. */
        fun fromBasis(right: Vec3, up: Vec3, front: Vec3): Quat =
            between(listOf(X_AXIS, Y_AXIS, Z_AXIS), listOf(right, up, front))

        /** A turn of [radians] about the unit [axis], counterclockwise seen from the axis's tip. */
        fun axisAngle(axis: Vec3, radians: Float): Quat {
            val s = sin(radians / 2)
            return Quat(axis.x * s, axis.y * s, axis.z * s, cos(radians / 2))
        }

        /**
         * The shortest turn taking the direction [from] onto [to]; neither needs to be unit length. A half turn picks
         * an axis square to [from]; identity when either is zero.
         */
        fun fromTo(from: Vec3, to: Vec3): Quat {
            val a = from.normalizedOrNull()
            val b = to.normalizedOrNull()
            return when {
                a == null || b == null -> IDENTITY

                1f + a.dot(b) < MIN_LENGTH -> halfTurnFrom(a)

                else -> {
                    val c = a.cross(b)
                    val w = 1f + a.dot(b)
                    val n = sqrt(c.dot(c) + w * w)
                    Quat(c.x / n, c.y / n, c.z / n, w / n)
                }
            }
        }

        private fun halfTurnFrom(a: Vec3): Quat {
            val axis = a.cross(if (abs(a.x) < NEAR_AXIS) X_AXIS else Y_AXIS).normalized()
            return Quat(axis.x, axis.y, axis.z, 0f)
        }

        /** The turn taking +z to [forward] with +y as near [up] as it can be; identity when [forward] is zero. */
        fun lookRotation(forward: Vec3, up: Vec3 = Y_AXIS): Quat {
            val front = forward.normalizedOrNull() ?: return IDENTITY
            val right = up.cross(front).normalizedOrNull()
            return if (right == null) fromTo(Z_AXIS, front) else fromBasis(right, front.cross(right), front)
        }

        /** The turn that takes the orthonormal right-handed axes [from] onto [to], each as x, y and z. */
        fun between(from: List<Vec3>, to: List<Vec3>): Quat {
            fun m(row: Int, column: Int) =
                (0 until AXES).sumOf { (to[it][row] * from[it][column]).toDouble() }.toFloat()
            return fromMatrix(::m)
        }

        /** The rotation of the orthonormal 3x3 matrix whose entry at row and column [m] gives. */
        fun fromMatrix(m: (row: Int, column: Int) -> Float): Quat {
            // Divides by the largest of the four components, so the square root is never of a near-zero number.
            val diagonal = listOf(m(0, 0), m(1, 1), m(2, 2))
            val trace = diagonal.sum()
            val i = diagonal.indexOf(diagonal.max())
            val j = (i + 1) % AXES
            val k = (i + 2) % AXES
            val parts = FloatArray(AXES + 1)
            if (trace > 0) {
                val s = sqrt(trace + 1) * 2
                parts[W] = s / QUARTER
                for (a in 0 until AXES) {
                    parts[a] = (m((a + 2) % AXES, (a + 1) % AXES) - m((a + 1) % AXES, (a + 2) % AXES)) / s
                }
            } else {
                val s = sqrt(1 + m(i, i) - m(j, j) - m(k, k)) * 2
                parts[i] = s / QUARTER
                parts[j] = (m(i, j) + m(j, i)) / s
                parts[k] = (m(i, k) + m(k, i)) / s
                parts[W] = (m(k, j) - m(j, k)) / s
            }
            return Quat(parts[0], parts[1], parts[2], parts[W])
        }
    }
}
