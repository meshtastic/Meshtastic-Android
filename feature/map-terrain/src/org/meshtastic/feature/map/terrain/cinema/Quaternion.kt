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

/** A rotation as a unit quaternion, in SceneCore's (and RealityKit's) axes: x right, y up, -z forward. */
data class Quaternion(val x: Float, val y: Float, val z: Float, val w: Float) {
    /** [v] turned by this rotation. */
    fun rotate(v: Vec3): Vec3 {
        val axis = Vec3(x, y, z)
        val t = cross(axis, v) * 2f
        return v + t * w + cross(axis, t)
    }

    companion object {
        private const val QUARTER = 0.25f

        val IDENTITY = Quaternion(0f, 0f, 0f, 1f)

        /** A turn of [radians] about +y, counterclockwise seen from above: +z swings toward +x. */
        fun aroundY(radians: Float): Quaternion = Quaternion(0f, sin(radians / 2), 0f, cos(radians / 2))

        /** The rotation taking +x, +y and +z to the orthonormal [right], [up] and [front]. */
        fun fromBasis(right: Vec3, up: Vec3, front: Vec3): Quaternion {
            val trace = right.x + up.y + front.z
            return when {
                trace > 0f -> {
                    val s = sqrt(trace + 1f) * 2f
                    Quaternion((up.z - front.y) / s, (front.x - right.z) / s, (right.y - up.x) / s, QUARTER * s)
                }

                right.x > up.y && right.x > front.z -> {
                    val s = sqrt(1f + right.x - up.y - front.z) * 2f
                    Quaternion(QUARTER * s, (up.x + right.y) / s, (front.x + right.z) / s, (up.z - front.y) / s)
                }

                up.y > front.z -> {
                    val s = sqrt(1f + up.y - right.x - front.z) * 2f
                    Quaternion((up.x + right.y) / s, QUARTER * s, (front.y + up.z) / s, (front.x - right.z) / s)
                }

                else -> {
                    val s = sqrt(1f + front.z - right.x - up.y) * 2f
                    Quaternion((front.x + right.z) / s, (front.y + up.z) / s, QUARTER * s, (right.y - up.x) / s)
                }
            }
        }
    }
}

internal operator fun Vec3.plus(o: Vec3) = Vec3(x + o.x, y + o.y, z + o.z)

internal operator fun Vec3.times(s: Float) = Vec3(x * s, y * s, z * s)

internal fun cross(a: Vec3, b: Vec3) = Vec3(a.y * b.z - a.z * b.y, a.z * b.x - a.x * b.z, a.x * b.y - a.y * b.x)

internal fun Vec3.length(): Float = sqrt(x * x + y * y + z * z)
