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

import kotlin.math.sqrt

operator fun Vec3.plus(other: Vec3) = Vec3(x + other.x, y + other.y, z + other.z)

operator fun Vec3.minus(other: Vec3) = Vec3(x - other.x, y - other.y, z - other.z)

operator fun Vec3.times(scale: Float) = Vec3(x * scale, y * scale, z * scale)

operator fun Vec3.unaryMinus() = Vec3(-x, -y, -z)

/** x, y or z by index 0, 1 or 2. */
operator fun Vec3.get(index: Int): Float = when (index) {
    0 -> x
    1 -> y
    else -> z
}

fun Vec3.dot(other: Vec3): Float = x * other.x + y * other.y + z * other.z

fun Vec3.cross(other: Vec3) = Vec3(y * other.z - z * other.y, z * other.x - x * other.z, x * other.y - y * other.x)

fun Vec3.length(): Float = sqrt(dot(this))

fun Vec3.normalized(): Vec3 = this * (1f / length())

/** This at unit length, or null when it is too short to have a direction. */
fun Vec3.normalizedOrNull(): Vec3? = length().let { if (it < MIN_DIRECTION) null else this * (1f / it) }

private const val MIN_DIRECTION = 1e-6f
